package org.yusaki.villagertradeedit;

import com.destroystokyo.paper.event.entity.EntityPathfindEvent;
import com.tcoded.folialib.FoliaLib;
import com.tcoded.folialib.wrapper.task.WrappedTask;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import io.papermc.paper.event.player.AsyncChatEvent;
import io.papermc.paper.event.player.PlayerPurchaseEvent;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityKnockbackEvent;
import org.bukkit.event.entity.VillagerCareerChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.*;

/**
 * A class representing a listener for villager trading events in the VillagerTradeEdit plugin.
 * Inherits from the Object and Listener classes.
 */
public class VillagerEditListener implements Listener {

    // GUI Slot Layout Constants
    // Rows 0-2: trade columns (ingredient 1, ingredient 2, result); advanced mode adds a limit button row.
    // Last row: [Prev][Page][Next] [Prof][Type][Level][Name][Perm] [Del]
    // SLOT_* below are offsets within that last row; at(inv, slot) gives the real index.
    private static final int SLOT_LIMIT_ROW = 27;
    private static final int SLOT_PREV = 0;
    private static final int SLOT_PAGE = 1;
    private static final int SLOT_NEXT = 2;
    private static final int SLOT_PROFESSION = 3;
    private static final int SLOT_TYPE = 4;
    private static final int SLOT_LEVEL = 5;
    private static final int SLOT_NAME = 6;
    private static final int SLOT_PERMISSION = 7;
    private static final int SLOT_DELETE = 8;

    private static int at(Inventory inv, int controlSlot) {
        return inv.getSize() - 9 + controlSlot;
    }

    private static boolean hasLimitRow(Inventory inv) {
        return inv.getSize() == 9 * 5;
    }

    private boolean advancedMode() {
        return plugin.getConfig().getBoolean("advanced-mode", false);
    }

    private VillagerTradeEdit plugin;
    YskLibWrapper wrapper;
    private final Map<Inventory, Villager> inventoryMap = new HashMap<>();
    private final Map<Inventory, Boolean> tradeAlteredMap = new HashMap<>();
    private final Map<Inventory, Integer> pageMap = new HashMap<>();
    private final Map<Villager, List<RecipeRow>> editBuffer = new HashMap<>();
    private final Map<UUID, Boolean> staticMap = new HashMap<>();
    private final Map<UUID, String> permissionMap = new HashMap<>();
    private final Map<Villager, Villager.Profession> pendingProfessionMap = new HashMap<>();
    // Allows profession change events initiated by the plugin to pass
    private final Set<UUID> allowCareerChange = new HashSet<>();
    // Inventories whose close is internal (chat prompt round-trip): preserve buffer + state, skip save
    private final Set<Inventory> suspendedInventories = new HashSet<>();
    // Tracks temporarily removed Hero of the Village effects per player during trading
    private final Map<UUID, PotionEffect> removedHotv = new HashMap<>();
    private final Map<UUID, Consumer<String>> pendingChatPrompts = new ConcurrentHashMap<>();
    // Open per-player merchants that carry limited trades; Paper hands back the same Merchant instance
    private final Map<Merchant, MerchantSession> merchantSessions = new ConcurrentHashMap<>();

    // restockTimers: pending restock refresh per trade index, cancelled when the window really closes
    // base: the villager's own recipes when the window opened, so a limited copy can be rebuilt with fresh stock text
    private record MerchantSession(UUID villager, List<TradeLimit> limits, List<MerchantRecipe> base, Player player,
                                   Map<Integer, WrappedTask> restockTimers, Map<Integer, String> shownCountdowns,
                                   AtomicReference<WrappedTask> countdown) { }
    // Merchants being reopened by the plugin; their close must keep the session and its timers
    private final Set<Merchant> reopeningMerchants = ConcurrentHashMap.newKeySet();
    // Windows with a post-purchase refresh already queued for the next tick
    private final Set<Merchant> refreshingAfterPurchase = ConcurrentHashMap.newKeySet();
    private final OfferRefresher offerRefresher = new OfferRefresher();

    // Limit menu opened from the editor's limit row; edits one trade's limit in the editor buffer
    private static final int LIMIT_MENU_PREVIEW = 4;
    private static final int LIMIT_MENU_USES = 11;
    private static final int LIMIT_MENU_RESTOCK = 13;
    private static final int LIMIT_MENU_WHO = 15;
    private static final int LIMIT_MENU_DONE = 22;
    private final Map<Inventory, LimitMenu> limitMenus = new HashMap<>();
    // Limit menus closed for a chat prompt; their close must not return to the editor
    private final Set<Inventory> suspendedLimitMenus = new HashSet<>();

    private static final class LimitMenu {
        final Villager villager;
        final Inventory editor;
        final int idx;
        int uses;
        long interval;
        boolean global;

        LimitMenu(Villager villager, Inventory editor, int idx, TradeLimit limit) {
            this.villager = villager;
            this.editor = editor;
            this.idx = idx;
            if (limit != null) {
                uses = limit.limit();
                interval = limit.intervalMillis();
                global = limit.global();
            }
        }
    }

    private final NamespacedKey STATIC_KEY;
    private final NamespacedKey PROFESSION_KEY;
    private final NamespacedKey TRADES_KEY;
    private final NamespacedKey TRADES_BYTES_KEY;
    private final NamespacedKey PERMISSION_KEY;
    private final NamespacedKey TYPE_KEY;
    private final NamespacedKey LEVEL_KEY;
    private final NamespacedKey FORCE_SPAWN_KEY;
    private final org.bukkit.NamespacedKey VTE_ID_KEY;
    private final NamespacedKey LIMITS_KEY;
    // On a trade window's result item: how many stock lines were appended to its lore, so a bought copy can drop them
    private final NamespacedKey DISPLAY_LINES_KEY;
    // Mirror of each villager's limits so placeholders, which run on any thread, never touch the entity
    private final Map<UUID, List<TradeLimit>> limitCache = new ConcurrentHashMap<>();
    private final VillagerRegistry registry;
    private final TradeStock tradeStock;
    FoliaLib foliaLib;


    public VillagerEditListener() {
        this.plugin = VillagerTradeEdit.getInstance();
        this.foliaLib = plugin.getFoliaLib();
        this.wrapper = VillagerTradeEdit.getInstance().wrapper;
        STATIC_KEY = new NamespacedKey(plugin, "static");
        PROFESSION_KEY = new NamespacedKey(plugin, "profession");
        TRADES_KEY = new NamespacedKey(plugin, "trades");
        TRADES_BYTES_KEY = new NamespacedKey(plugin, "trades_bytes");
        PERMISSION_KEY = new NamespacedKey(plugin, "permission");
        TYPE_KEY = new NamespacedKey(plugin, "type");
        LEVEL_KEY = new NamespacedKey(plugin, "level");
        FORCE_SPAWN_KEY = plugin.getForceSpawnKey();
        VTE_ID_KEY = plugin.getVteIdKey();
        registry = plugin.getVillagerRegistry();
        LIMITS_KEY = new NamespacedKey(plugin, "trade_limits");
        DISPLAY_LINES_KEY = new NamespacedKey(plugin, "display_lines");
        tradeStock = plugin.getTradeStock();
    }


    /**
     * The onChunkLoad method is an event handler method that is called when a chunk is loaded in the world.
     * It iterates through all entities in the loaded chunk and checks if they are instances of Villager.
     * If a Villager entity has persistent data stored with a specific key, it attempts to retrieve
     * the stored data and reapply it to ensure state consistency after chunk reloads.
     *
     * @param event The ChunkLoadEvent object representing the event that occurred.
     */
    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        if (!wrapper.canExecuteInWorld(event.getWorld())) {
            return;
        }
        for (Entity entity : event.getChunk().getEntities()) {
            if (entity instanceof Villager) {
                Villager villager = (Villager) entity;
                PersistentDataContainer dataContainer = villager.getPersistentDataContainer();

                // Check if the villager has data stored
                NamespacedKey staticKey = new NamespacedKey(plugin, "static");

                if (dataContainer.has(staticKey, PersistentDataType.STRING)) {
                    wrapper.logDebug("Found villager with data in loaded chunk, attempting to retrieve data");
                    retrieveVillagerData(villager);
                }
            }
        }
    }

    /**
     * The onEntitiesLoad method is an event handler that fires when entities are loaded.
     * This handles cases where chunks remain loaded (e.g., after server sleep/wake cycles)
     * but individual villager entities need their data restored.
     * This is critical for PebbleHost-style sleep mode servers where ChunkLoadEvent
     * may not fire for already-loaded chunks.
     *
     * @param event The EntitiesLoadEvent object representing the event that occurred.
     */
    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        if (!wrapper.canExecuteInWorld(event.getWorld())) {
            return;
        }
        for (Entity entity : event.getEntities()) {
            if (entity instanceof Villager) {
                Villager villager = (Villager) entity;
                PersistentDataContainer dataContainer = villager.getPersistentDataContainer();

                if (dataContainer.has(STATIC_KEY, PersistentDataType.STRING)) {
                    wrapper.logDebug("Found villager entity loading with data, attempting to retrieve data (UUID: " + villager.getUniqueId() + ")");
                    retrieveVillagerData(villager);
                }
            }
        }
    }

    @EventHandler
    public void onEntityRemoveFromWorld(com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent event) {
        if (!(event.getEntity() instanceof Villager villager)) return;
        if (registry == null) return;
        PersistentDataContainer pdc = villager.getPersistentDataContainer();
        if (!pdc.has(STATIC_KEY, PersistentDataType.STRING)) return;
        String name = villager.getCustomName() != null ? villager.getCustomName() : "";
        registry.updateLocation(villager.getUniqueId(), villager.getLocation(), name);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
    public void onVillagerSpawn(CreatureSpawnEvent event) {
        if (!(event.getEntity() instanceof Villager villager)) {
            return;
        }

        PersistentDataContainer container = villager.getPersistentDataContainer();
        if (!container.has(FORCE_SPAWN_KEY, PersistentDataType.BYTE)) {
            return;
        }

        event.setCancelled(false);
        container.remove(FORCE_SPAWN_KEY);
    }


    /**
     * The storeVillagerData method stores the data of a Villager entity in its persistent data container.
     * It stores the static status of the villager, its profession, and its trades in the data container.
     *
     * @param villager The Villager entity whose data is to be stored.
     */
    public void storeVillagerData(Villager villager) {
        foliaLib.getScheduler().runAtEntity(villager, task -> {
            storeVillagerDataSync(villager);
        });
    }

    /**
     * Synchronously stores villager data to persistent data container.
     * Used during plugin disable to ensure data is saved before shutdown.
     *
     * @param villager The Villager entity whose data is to be stored.
     */
    public void storeVillagerDataSync(Villager villager) {
        UUID villagerId = villager.getUniqueId();
        int tradeCount = villager.getRecipes().size();

        wrapper.logDebug("Storing data for villager " + villagerId + " (trades: " + tradeCount + ")");

        PersistentDataContainer dataContainer = villager.getPersistentDataContainer();

        boolean managed = isVillagerManaged(villager);
        staticMap.put(villagerId, managed);

        dataContainer.set(STATIC_KEY, PersistentDataType.STRING, Boolean.toString(managed));
        dataContainer.set(PROFESSION_KEY, PersistentDataType.STRING, villager.getProfession().getKey().getKey());
        dataContainer.set(TYPE_KEY, PersistentDataType.STRING, villager.getVillagerType().getKey().getKey());
        dataContainer.set(LEVEL_KEY, PersistentDataType.INTEGER, villager.getVillagerLevel());
        byte[] tradesBytes = serializeMerchantRecipesBytes(villager.getRecipes());
        dataContainer.set(TRADES_BYTES_KEY, PersistentDataType.BYTE_ARRAY, tradesBytes);
        // Keep legacy TRADES_KEY as fallback — guards against decode regressions cementing empty trades.
        // Persist per-villager trade permission only when explicitly set (non-empty and not "none")
        String perm = permissionMap.get(villagerId);
        if (perm == null) {
            perm = dataContainer.get(PERMISSION_KEY, PersistentDataType.STRING);
        }
        if (perm != null && !perm.isBlank() && !perm.equalsIgnoreCase("none")) {
            dataContainer.set(PERMISSION_KEY, PersistentDataType.STRING, perm);
            permissionMap.put(villagerId, perm);
        } else {
            dataContainer.remove(PERMISSION_KEY);
            permissionMap.remove(villagerId);
        }

        wrapper.logDebug("Successfully stored data for villager " + villagerId + " (profession: " + villager.getProfession().getKey().getKey() + ", trades: " + tradeCount + ")");

        ensureRegistryEntry(villager);
    }

    private void ensureRegistryEntry(Villager villager) {
        if (registry == null) return;
        PersistentDataContainer pdc = villager.getPersistentDataContainer();
        Integer storedId = pdc.get(VTE_ID_KEY, PersistentDataType.INTEGER);
        if (storedId == null) {
            int newId = registry.assignId(villager);
            pdc.set(VTE_ID_KEY, PersistentDataType.INTEGER, newId);
        } else {
            String name = villager.getCustomName() != null ? villager.getCustomName() : "";
            registry.updateLocation(villager.getUniqueId(), villager.getLocation(), name);
        }
    }

    /**
     * The retrieveVillagerData method retrieves the data of a Villager entity from its persistent data container.
     * It retrieves the static status of the villager, its profession, and its trades from the data container.
     *
     * @param villager The Villager entity whose data is to be retrieved.
     */
    public void retrieveVillagerData(Villager villager) {
        foliaLib.getScheduler().runAtEntity(villager, task -> {
            PersistentDataContainer dataContainer = villager.getPersistentDataContainer();
            byte[] tradesBytes = dataContainer.get(TRADES_BYTES_KEY, PersistentDataType.BYTE_ARRAY);
            String tradesData = tradesBytes == null ? dataContainer.get(TRADES_KEY, PersistentDataType.STRING) : null;
            List<MerchantRecipe> loadedRecipes;
            if (tradesBytes != null) {
                loadedRecipes = deserializeMerchantRecipesBytes(tradesBytes);
            } else if (tradesData != null) {
                loadedRecipes = deserializeMerchantRecipes(tradesData);
            } else {
                loadedRecipes = new ArrayList<>();
            }
            int tradeCount = loadedRecipes.size();

            wrapper.logDebug("Retrieving data for villager " + villager.getUniqueId() + " (trades: " + tradeCount + ")");

            String staticValue = dataContainer.get(STATIC_KEY, PersistentDataType.STRING);
            UUID villagerId = villager.getUniqueId();
            boolean managed = staticValue != null && Boolean.parseBoolean(staticValue);
            staticMap.put(villagerId, managed);
            villager.setCollidable(!managed);
            if (managed) {
                villager.setGravity(false);
                villager.setAware(false);
                villager.setInvulnerable(true);
                villager.setSilent(plugin.getConfig().getBoolean("mute-villager-sound", false));
            }

            String professionName = dataContainer.get(PROFESSION_KEY, PersistentDataType.STRING);
            allowCareerChange.add(villager.getUniqueId());
            try {
                villager.setProfession(resolveProfession(professionName));
            } finally {
                allowCareerChange.remove(villager.getUniqueId());
            }

            // Restore villager type (biome appearance)
            String typeName = dataContainer.get(TYPE_KEY, PersistentDataType.STRING);
            if (typeName != null) {
                Villager.Type type = resolveVillagerType(typeName);
                if (type != null) {
                    villager.setVillagerType(type);
                } else {
                    wrapper.logDebug("Invalid villager type: " + typeName);
                }
            }

            // Restore villager level
            Integer level = dataContainer.get(LEVEL_KEY, PersistentDataType.INTEGER);
            if (level != null) {
                villager.setVillagerLevel(level);
            }

            String permission = dataContainer.get(PERMISSION_KEY, PersistentDataType.STRING);
            if (permission == null || permission.isBlank()) {
                permissionMap.remove(villagerId);
            } else {
                permissionMap.put(villagerId, permission);
            }

            villager.setRecipes(loadedRecipes);

            wrapper.logDebug("Successfully retrieved data for villager " + villager.getUniqueId() + " (profession: " + professionName + ", trades: " + tradeCount + ")");

            if (dataContainer.has(STATIC_KEY, PersistentDataType.STRING)) {
                ensureRegistryEntry(villager);
                readLimits(villager); // fills the limit cache placeholders read
            }
        });
    }

    /**
     * The serializeMerchantRecipes method serializes a list of MerchantRecipe objects into a Base64-encoded string.
     *
     * @param recipes The list of MerchantRecipe objects to be serialized.
     * @return A Base64-encoded string representing the serialized list of MerchantRecipe objects.
     */
    private String serializeMerchantRecipes(List<MerchantRecipe> recipes) {
        return Base64.getEncoder().encodeToString(serializeMerchantRecipesBytes(recipes));
    }

    // BYTE_ARRAY variant — bypasses 65535-byte writeUTF cap that PDC STRING hits via NBT StringTag.
    private byte[] serializeMerchantRecipesBytes(List<MerchantRecipe> recipes) {
        try {
            ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
            BukkitObjectOutputStream dataOutput = new BukkitObjectOutputStream(outputStream);
            dataOutput.writeInt(recipes.size());
            for (MerchantRecipe recipe : recipes) {
                dataOutput.writeObject(new SerializableMerchantRecipe(recipe));
            }
            dataOutput.close();
            return outputStream.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Unable to save trades.", e);
        }
    }

    /**
     * The deserializeMerchantRecipes method deserializes a Base64-encoded string into a list of MerchantRecipe objects.
     *
     * @param data The Base64-encoded string representing the serialized list of MerchantRecipe objects.
     * @return A list of MerchantRecipe objects deserialized from the Base64-encoded string.
     */
    private List<MerchantRecipe> deserializeMerchantRecipes(String data) {
        if (data == null || data.isBlank()) {
            return new ArrayList<>();
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(data);
        } catch (IllegalArgumentException e) {
            wrapper.logDebug("Corrupt trade data (bad base64), returning empty list: " + e.getMessage());
            return new ArrayList<>();
        }
        return deserializeMerchantRecipesBytes(bytes);
    }

    private List<MerchantRecipe> deserializeMerchantRecipesBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return new ArrayList<>();
        }

        try (ByteArrayInputStream inputStream = new ByteArrayInputStream(bytes);
             BukkitObjectInputStream dataInput = new BukkitObjectInputStream(inputStream)) {
            int size = dataInput.readInt();
            List<MerchantRecipe> recipes = new ArrayList<>(Math.max(size, 0));

            for (int i = 0; i < size; i++) {
                try {
                    SerializableMerchantRecipe serializableRecipe = (SerializableMerchantRecipe) dataInput.readObject();
                    MerchantRecipe recipe = serializableRecipe.toMerchantRecipe();
                    neutralizeRecipeDiscounts(recipe);
                    recipes.add(recipe);
                } catch (EOFException e) {
                    wrapper.logDebug("Truncated trade data at recipe " + i + " of " + size + ", returning " + recipes.size() + " loaded");
                    return recipes;
                } catch (java.io.StreamCorruptedException e) {
                    wrapper.logDebug("Stream corrupted at recipe " + i + " of " + size + ", returning " + recipes.size() + " loaded: " + e.getMessage());
                    return recipes;
                } catch (ClassNotFoundException | java.io.InvalidClassException | java.io.InvalidObjectException e) {
                    // Material/enum drift or class signature mismatch — skip this recipe, continue with next
                    wrapper.logDebug("Skipping incompatible recipe " + i + " of " + size + " (likely material rename across MC versions): " + e.getMessage());
                } catch (IOException e) {
                    // Unknown IO failure mid-stream — stream position uncertain, stop
                    wrapper.logDebug("IO failure at recipe " + i + " of " + size + ", returning " + recipes.size() + " loaded: " + e.getMessage());
                    return recipes;
                }
            }

            return recipes;
        } catch (EOFException e) {
            wrapper.logDebug("Truncated trade data (likely legacy wipe), returning empty list");
            return new ArrayList<>();
        } catch (IOException e) {
            throw new IllegalStateException("Unable to load trades.", e);
        }
    }

    public Inventory getInventoryFromVillager(Villager villager) {
        for (Map.Entry<Inventory, Villager> entry : inventoryMap.entrySet()) {
            if (entry.getValue().equals(villager)) {
                return entry.getKey();
            }
        }
        return null; // Return null if no inventory is associated with the villager
    }

    private void renderPage(Villager villager, Inventory inv, int page) {
        List<RecipeRow> rows = ensureBuffer(villager);
        for (int s = 0; s < 27; s++) inv.setItem(s, new ItemStack(Material.AIR));

        int start = page * 9;
        for (int col = 0; col < 9; col++) {
            int idx = start + col;
            if (idx >= rows.size()) break;
            RecipeRow row = rows.get(idx);
            inv.setItem(col, cloneOrAir(row.ingredient1));
            inv.setItem(col + 9, cloneOrAir(row.ingredient2));
            inv.setItem(col + 18, cloneOrAir(row.result));
        }
        if (hasLimitRow(inv)) {
            for (int col = 0; col < 9; col++) {
                int idx = start + col;
                inv.setItem(SLOT_LIMIT_ROW + col, limitButton(idx < rows.size() ? rows.get(idx).limit : null));
            }
        }

        setupControls(inv, villager);
        updatePageIndicator(inv, page, computeTotalPages(villager));
    }

    private ItemStack limitButton(TradeLimit limit) {
        ItemStack item = new ItemStack(limit == null ? Material.GRAY_DYE : Material.CLOCK);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(styledLabel("Limit", limit == null ? "(none)" : limit.describe()));
        meta.lore(List.of(Component.text("Click to limit the trade above", NamedTextColor.GRAY)));
        item.setItemMeta(meta);
        return item;
    }

    private void syncVisiblePageToBuffer(Villager villager, Inventory inv) {
        List<RecipeRow> rows = ensureBuffer(villager);
        int page = pageMap.getOrDefault(inv, 0);
        int start = page * 9;
        for (int col = 0; col < 9; col++) {
            int idx = start + col;
            ItemStack i1 = inv.getItem(col);
            ItemStack i2 = inv.getItem(col + 9);
            ItemStack res = inv.getItem(col + 18);
            RecipeRow row = new RecipeRow(i1, i2, res);
            if (idx < rows.size()) row.limit = rows.get(idx).limit;
            if (idx >= rows.size()) {
                if (!row.isEmpty()) {
                    while (rows.size() <= idx)
                        rows.add(new RecipeRow(new ItemStack(Material.AIR), new ItemStack(Material.AIR), new ItemStack(Material.AIR)));
                    rows.set(idx, row);
                }
            } else {
                rows.set(idx, row);
            }
        }
    }

    private List<RecipeRow> ensureBuffer(Villager villager) {
        return editBuffer.computeIfAbsent(villager, v -> new ArrayList<>());
    }

    // Must run on villager's region thread
    private List<RecipeRow> bufferFromVillager(Villager villager) {
        List<TradeLimit> limits = readLimits(villager);
        List<MerchantRecipe> recipes = villager.getRecipes();
        List<RecipeRow> list = new ArrayList<>(recipes.size());
        for (int i = 0; i < recipes.size(); i++) {
            MerchantRecipe mr = recipes.get(i);
            ItemStack i1 = mr.getIngredients().size() > 0 ? mr.getIngredients().get(0) : null;
            ItemStack i2 = mr.getIngredients().size() > 1 ? mr.getIngredients().get(1) : null;
            RecipeRow row = new RecipeRow(i1, i2, mr.getResult());
            row.limit = i < limits.size() ? limits.get(i) : null;
            list.add(row);
        }
        return list;
    }

    private List<TradeLimit> readLimits(Villager villager) {
        List<TradeLimit> limits = TradeLimit.decode(villager.getPersistentDataContainer().get(LIMITS_KEY, PersistentDataType.STRING));
        cacheLimits(villager.getUniqueId(), limits);
        return limits;
    }

    private void cacheLimits(UUID villager, List<TradeLimit> limits) {
        if (limits.isEmpty()) {
            limitCache.remove(villager);
        } else {
            limitCache.put(villager, Collections.unmodifiableList(new ArrayList<>(limits)));
        }
    }

    /** A villager's trade limits as last read or saved; empty until it has loaded since startup. */
    public List<TradeLimit> cachedLimits(UUID villager) {
        return limitCache.getOrDefault(villager, List.of());
    }

    private ItemStack cloneOrAir(ItemStack stack) {
        if (stack == null || stack.getType() == Material.AIR) return new ItemStack(Material.AIR);
        return stack.clone();
    }

    private void setupControls(Inventory inv, Villager villager) {
        for (int i = at(inv, 0); i < inv.getSize(); i++) {
            inv.setItem(i, new ItemStack(Material.BLACK_STAINED_GLASS_PANE));
        }

        // Navigation (left side)
        // Previous page button
        ItemStack prev = new ItemStack(Material.ARROW);
        ItemMeta pm = prev.getItemMeta();
        pm.displayName(Component.text("Prev", NamedTextColor.GOLD));
        pm.lore(List.of(Component.text("Previous page", NamedTextColor.GRAY)));
        prev.setItemMeta(pm);
        inv.setItem(at(inv, SLOT_PREV), prev);

        // Page indicator - set via updatePageIndicator()

        // Next page button
        ItemStack next = new ItemStack(Material.ARROW);
        ItemMeta nm = next.getItemMeta();
        nm.displayName(Component.text("Next", NamedTextColor.GOLD));
        nm.lore(List.of(Component.text("Next page", NamedTextColor.GRAY)));
        next.setItemMeta(nm);
        inv.setItem(at(inv, SLOT_NEXT), next);

        // Villager properties (center)
        inv.setItem(at(inv, SLOT_PROFESSION), new ItemStack(Material.LEATHER_CHESTPLATE));

        foliaLib.getScheduler().runAtEntity(villager, task -> {
            // Profession
            Villager.Profession displayProfession = pendingProfessionMap.getOrDefault(villager, villager.getProfession());
            updateProfessionDisplayItem(inv, displayProfession);

            // Type
            updateTypeDisplayItem(inv, villager.getVillagerType());

            // Level
            updateLevelDisplayItem(inv, villager.getVillagerLevel());

            // Name
            updateNameDisplayItem(inv, villager.customName());

            // Permission
            String currentPerm = villager.getPersistentDataContainer().get(PERMISSION_KEY, PersistentDataType.STRING);
            updatePermissionDisplayItem(inv, currentPerm);
        });

        // Delete (right side: 35)
        ItemStack delete = new ItemStack(Material.BARRIER);
        ItemMeta dm = delete.getItemMeta();
        dm.displayName(Component.text("Delete Villager", NamedTextColor.RED));
        dm.lore(List.of(Component.text("Click to remove this villager", NamedTextColor.GRAY)));
        delete.setItemMeta(dm);
        inv.setItem(at(inv, SLOT_DELETE), delete);
    }

    private void updatePageIndicator(Inventory inv, int page, int totalPages) {
        ItemStack indicator = new ItemStack(Material.PAPER);
        ItemMeta meta = indicator.getItemMeta();
        meta.displayName(styledLabel("Page", (page + 1) + "/" + totalPages));
        indicator.setItemMeta(meta);
        inv.setItem(at(inv, SLOT_PAGE), indicator);
    }

    private int countNonEmptyRows(List<RecipeRow> rows) {
        int count = 0;
        for (RecipeRow r : rows) if (!r.isEmpty()) count++;
        return count;
    }

    private int computeTotalPages(Villager villager) {
        List<RecipeRow> rows = ensureBuffer(villager);
        int nonEmpty = countNonEmptyRows(rows);
        int base = (int) Math.ceil(nonEmpty / 9.0);
        return Math.max(1, base + 1); // allow one extra blank page for adding
    }

    private static class RecipeRow {
        final ItemStack ingredient1;
        final ItemStack ingredient2;
        final ItemStack result;
        TradeLimit limit;

        RecipeRow(ItemStack i1, ItemStack i2, ItemStack res) {
            this.ingredient1 = i1 == null ? new ItemStack(Material.AIR) : i1.clone();
            this.ingredient2 = i2 == null ? new ItemStack(Material.AIR) : i2.clone();
            this.result = res == null ? new ItemStack(Material.AIR) : res.clone();
        }

        boolean isEmpty() {
            boolean ing1 = ingredient1 == null || ingredient1.getType() == Material.AIR;
            boolean ing2 = ingredient2 == null || ingredient2.getType() == Material.AIR;
            boolean res = result == null || result.getType() == Material.AIR;
            return res || (ing1 && ing2);
        }
    }

    /**
     * The onPlayerInteractEntity method is an event handler method that is called when a player interacts with an entity.
     * It checks if the entity is a Villager and if the player is sneaking. If both conditions are met, it opens an inventory
     * for the player to edit the trades of the Villager. The inventory displays the input items and output items of the trades.
     *
     * @param event The PlayerInteractEntityEvent object representing the event that occurred.
     */
    @EventHandler
    public void onPlayerInteractEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (!(event.getRightClicked() instanceof Villager villager)) {
            return;
        }

        if (!wrapper.canExecuteInWorld(villager.getWorld())) {
            return;
        }

        PersistentDataContainer pdc = villager.getPersistentDataContainer();

        // Shift-right-click = open editor for managed villagers
        if (player.isSneaking()) {
            if (pdc.has(STATIC_KEY, PersistentDataType.STRING)) {
                event.setCancelled(true);
                openEditor(villager, player);
            }
            return;
        }

        // Normal right-click on a managed villager: open our own Merchant per player
        // This enables multiple players to trade simultaneously without vanilla's single-user lock
        if (pdc.has(STATIC_KEY, PersistentDataType.STRING)) {
            String perm = pdc.get(PERMISSION_KEY, PersistentDataType.STRING);
            if (perm != null && !perm.isBlank() && !perm.equalsIgnoreCase("none") && !player.hasPermission(perm)) {
                event.setCancelled(true);
                wrapper.sendMessage(player, "noTradePermission");
                return;
            }

            event.setCancelled(true);
            openPerPlayerMerchant(villager, player);
            return;
        }
    }

    private void openPerPlayerMerchant(Villager villager, Player player) {
        // A villager entity holds a single trading player; Paper's openMerchant(villager, force)
        // closes the previous trader's UI to hand it over. A detached Merchant per player avoids that.
        foliaLib.getScheduler().runAtEntity(villager, task -> {
            List<TradeLimit> limits = advancedMode() ? readLimits(villager) : List.of();
            List<MerchantRecipe> villagerRecipes = villager.getRecipes();
            List<MerchantRecipe> recipes = new ArrayList<>();
            List<Integer> soldOut = new ArrayList<>();
            for (int i = 0; i < villagerRecipes.size(); i++) {
                MerchantRecipe r = villagerRecipes.get(i);
                TradeLimit limit = i < limits.size() ? limits.get(i) : null;
                int used = limit == null ? 0 : tradeStock.used(villager.getUniqueId(), i, player.getUniqueId(), limit);
                if (limit != null && used >= limit.limit()) soldOut.add(i);
                if (limit != null) {
                    recipes.add(limitedCopy(r, limit, used, tradeStock.restockAt(villager.getUniqueId(), i, player.getUniqueId(), limit)));
                    continue;
                }
                MerchantRecipe copy = new MerchantRecipe(cloneOrAir(r.getResult()), r.getMaxUses());
                for (ItemStack ing : r.getIngredients()) {
                    if (ing != null && ing.getType() != Material.AIR) {
                        copy.addIngredient(cloneOrAir(ing));
                    }
                }
                copy.setExperienceReward(false);
                neutralizeRecipeDiscounts(copy);
                recipes.add(copy);
            }
            Component name = villager.customName();
            Merchant merchant = name != null ? Bukkit.createMerchant(name) : Bukkit.createMerchant();
            merchant.setRecipes(recipes);
            MerchantSession session = limits.stream().anyMatch(Objects::nonNull)
                    ? new MerchantSession(villager.getUniqueId(), limits, villagerRecipes, player,
                            new ConcurrentHashMap<>(), new ConcurrentHashMap<>(), new AtomicReference<>())
                    : null;
            if (session != null) {
                merchantSessions.put(merchant, session);
                for (int i : soldOut) scheduleRestockRefresh(merchant, session, i);
            }

            foliaLib.getScheduler().runAtEntity(player, ptask -> {
                player.openMerchant(merchant, true);
                if (session != null && limits.stream().anyMatch(l -> l != null && l.intervalMillis() > 0)) {
                    session.countdown().set(foliaLib.getScheduler().runAtEntityTimer(player,
                            () -> tickCountdowns(merchant, session), 20, 20));
                }
            });
        });
    }

    public void openEditor(Villager villager, Player player) {
        if (!wrapper.canExecuteInWorld(villager.getWorld())) {
            wrapper.sendMessage(player, "disabledWorld");
            return;
        }
        // Only allow editing for plugin-managed villagers
        if (!villager.getPersistentDataContainer().has(STATIC_KEY, PersistentDataType.STRING)) {
            wrapper.sendMessage(player, "notManagedVillager");
            return;
        }
        if (!player.hasPermission("villagertradeedit.open")) {
            wrapper.sendMessage(player, "noPermission");
            return;
        }
        Inventory inv = getInventoryFromVillager(villager);
        if (inv == null) {
            inv = Bukkit.createInventory(null, 9 * (advancedMode() ? 5 : 4), Component.text("Villager Trade Edit"));
            pageMap.put(inv, 0);
            // A buffer only lives while an editor is open; a leftover one may be stale, so always reload here
            final Inventory finalInv = inv;
            foliaLib.getScheduler().runAtEntity(villager, task -> {
                editBuffer.put(villager, bufferFromVillager(villager));

                // Now render the page with the loaded trades — open must run on player's region thread (Folia/Canvas 26.1 enforces)
                foliaLib.getScheduler().runAtEntity(player, (task2) -> {
                    renderPage(villager, finalInv, pageMap.getOrDefault(finalInv, 0));
                    inventoryMap.put(finalInv, villager);
                    player.openInventory(finalInv);
                });
            });
            return;
        }
        final Inventory finalInv2 = inv;
        foliaLib.getScheduler().runAtEntity(player, ptask -> {
            renderPage(villager, finalInv2, pageMap.getOrDefault(finalInv2, 0));
            inventoryMap.put(finalInv2, villager);
            player.openInventory(finalInv2);
        });
    }

    // Attempt to disable all dynamic discounts on a recipe
    private void neutralizeRecipeDiscounts(MerchantRecipe recipe) {
        try {
            recipe.setSpecialPrice(0);
        } catch (Throwable ignored) {
        }
        try {
            recipe.setDemand(0);
        } catch (Throwable ignored) {
        }
        try {
            recipe.setPriceMultiplier(0.0f);
        } catch (Throwable ignored) {
        }
        try {
            Method m = MerchantRecipe.class.getMethod("setIgnoreDiscounts", boolean.class);
            m.invoke(recipe, true);
        } catch (Throwable ignored) {
        }
    }

    // When a merchant UI opens, ensure discounts are neutralized only for managed villagers
    @EventHandler
    public void onInventoryOpen(InventoryOpenEvent event) {
        if (!(event.getInventory() instanceof MerchantInventory inv)) {
            return;
        }
        Merchant merchant = inv.getMerchant();
        if (merchant == null) {
            return;
        }
        // Only apply global neutralization if the merchant is a villager managed by this plugin
        if (merchant instanceof Villager villager) {
            PersistentDataContainer pdc = villager.getPersistentDataContainer();
            if (!pdc.has(STATIC_KEY, PersistentDataType.STRING)) {
                return; // normal villagers keep their vanilla discounts
            }

            List<MerchantRecipe> recipes = new ArrayList<>(merchant.getRecipes());
            for (MerchantRecipe r : recipes) {
                neutralizeRecipeDiscounts(r);
            }
            merchant.setRecipes(recipes);

            // Temporarily remove Hero of the Village only for managed villagers to prevent recalculation
            if (event.getPlayer() instanceof Player player) {
                PotionEffect effect = player.getPotionEffect(PotionEffectType.HERO_OF_THE_VILLAGE);
                if (effect != null) {
                    removedHotv.put(player.getUniqueId(), effect);
                    player.removePotionEffect(PotionEffectType.HERO_OF_THE_VILLAGE);
                }
            }
        }
    }

    private void updatePermissionDisplayItem(Inventory inv, String permission) {
        if (inv == null) {
            wrapper.logWarn("Permission display update skipped: no inventory.");
            return;
        }

        ItemStack setPermissionItem = inv.getItem(at(inv, SLOT_PERMISSION));
        if (setPermissionItem == null || setPermissionItem.getType() == Material.BLACK_STAINED_GLASS_PANE) {
            setPermissionItem = new ItemStack(Material.WRITABLE_BOOK);
        }
        ItemMeta setPermissionMeta = setPermissionItem.getItemMeta();
        String value = (permission == null || permission.isBlank() || permission.equalsIgnoreCase("none")) ? "(none)" : permission;
        setPermissionMeta.displayName(styledLabel("Permission", value));
        setPermissionMeta.lore(List.of(Component.text("Click to set required permission", NamedTextColor.GRAY)));
        setPermissionItem.setItemMeta(setPermissionMeta);
        inv.setItem(at(inv, SLOT_PERMISSION), setPermissionItem);
    }


    /**
     * The onInventoryClick method is an event handler method that is called when a player clicks an item in an inventory.
     * It checks if the clicked inventory is associated with a Villager and handles the actions based on the clicked item.
     * If the player clicks on the static mode toggle item, it toggles the static mode of the Villager.
     * If the player clicks on the profession change item, it changes the profession of the Villager.
     *
     * @param event The InventoryClickEvent object representing the event that occurred.
     */
    @EventHandler
    public void onInventoryClick(InventoryClickEvent event) {
        LimitMenu limitMenu = limitMenus.get(event.getView().getTopInventory());
        if (limitMenu != null) {
            event.setCancelled(true);
            handleLimitMenuClick(event.getView().getTopInventory(), limitMenu, (Player) event.getWhoClicked(), event.getRawSlot());
            return;
        }

        Inventory inv = event.getView().getTopInventory();
        if (!inventoryMap.containsKey(inv)) {
            return;
        }

        Villager villager = inventoryMap.get(inv);
        Player player = (Player) event.getWhoClicked();
        ItemStack clickedItem = event.getCurrentItem();
        int raw = event.getRawSlot();
        int topSize = inv.getSize();

        // Editing clicks in top trade area (rows 0-2)
        if (raw < topSize && raw < SLOT_LIMIT_ROW) {
            tradeAlteredMap.put(inv, true);
            int currentPage = pageMap.getOrDefault(inv, 0);
            foliaLib.getScheduler().runNextTick((task) -> {
                if (!inventoryMap.containsKey(inv)) return; // closed before this tick
                syncVisiblePageToBuffer(villager, inv);
                updatePageIndicator(inv, currentPage, computeTotalPages(villager));
            });
            return; // allow vanilla placement behavior; no cancel
        }

        // Limit row and control bar
        if (raw < topSize && raw >= SLOT_LIMIT_ROW) {
            event.setCancelled(true);
        }

        if (hasLimitRow(inv) && raw >= SLOT_LIMIT_ROW && raw < SLOT_LIMIT_ROW + 9) {
            handleSetLimit(villager, player, inv, pageMap.getOrDefault(inv, 0) * 9 + raw - SLOT_LIMIT_ROW);
            return;
        }
        int control = raw - at(inv, 0);

        // Navigation
        if (control == SLOT_PREV && clickedItem != null) {
            // Prev page
            syncVisiblePageToBuffer(villager, inv);
            int page = Math.max(0, pageMap.getOrDefault(inv, 0) - 1);
            pageMap.put(inv, page);
            renderPage(villager, inv, page);
            event.setCancelled(true);
        }
        // SLOT_PAGE is page indicator (no click action)
        if (control == SLOT_NEXT && clickedItem != null) {
            // Next page
            syncVisiblePageToBuffer(villager, inv);
            int total = computeTotalPages(villager);
            int page = Math.min(total - 1, pageMap.getOrDefault(inv, 0) + 1);
            pageMap.put(inv, page);
            renderPage(villager, inv, page);
            event.setCancelled(true);
        }

        // Villager properties
        if (control == SLOT_PROFESSION && clickedItem != null) {
            handleProfessionChange(villager, player, inv);
            event.setCancelled(true);
        }
        if (control == SLOT_TYPE && clickedItem != null) {
            handleTypeChange(villager, player, inv);
            event.setCancelled(true);
        }
        if (control == SLOT_LEVEL && clickedItem != null) {
            handleLevelChange(villager, player, inv);
            event.setCancelled(true);
        }
        if (control == SLOT_NAME && clickedItem != null) {
            handleSetName(villager, player, inv);
            event.setCancelled(true);
        }
        if (control == SLOT_PERMISSION && clickedItem != null) {
            handleSetPermission(villager, player, inv);
            event.setCancelled(true);
        }

        // Delete
        if (control == SLOT_DELETE && clickedItem != null) {
            handleDeleteVillager(villager, player, inv);
            event.setCancelled(true);
        }
        // Removed Add Trade button; placing items on a new page auto-extends the buffer
        // Save button removed; saving occurs automatically on inventory close
        // If click originated in player inventory while our GUI is open, schedule a sync
        if (raw >= topSize) {
            int currentPage = pageMap.getOrDefault(inv, 0);
            foliaLib.getScheduler().runNextTick((task) -> {
                if (!inventoryMap.containsKey(inv)) return; // closed before this tick
                syncVisiblePageToBuffer(villager, inv);
                updatePageIndicator(inv, currentPage, computeTotalPages(villager));
            });
        }
    }

    // Save button removed; saving occurs automatically on inventory close

    private void handleSetPermission(Villager villager, Player player, Inventory inv) {
        suspendedInventories.add(inv);
        player.closeInventory();
        wrapper.sendMessage(player, "enterPermissionPrompt");
        pendingChatPrompts.put(player.getUniqueId(), input -> {
            String permission = input.trim();
            foliaLib.getScheduler().runAtEntity(villager, task -> {
                UUID villagerId = villager.getUniqueId();
                if (permission.equalsIgnoreCase("none") || permission.isBlank()) {
                    permissionMap.remove(villagerId);
                    villager.getPersistentDataContainer().remove(PERMISSION_KEY);
                    wrapper.sendMessage(player, "permissionCleared");
                } else {
                    permissionMap.put(villagerId, permission);
                    villager.getPersistentDataContainer().set(PERMISSION_KEY, PersistentDataType.STRING, permission);
                    wrapper.sendMessage(player, "permissionSet", "0", permission);
                }
                foliaLib.getScheduler().runAtEntity(player, task2 -> {
                    inventoryMap.put(inv, villager);
                    int currentPage = pageMap.getOrDefault(inv, 0);
                    renderPage(villager, inv, currentPage);
                    updatePermissionDisplayItem(inv, villager.getPersistentDataContainer().get(PERMISSION_KEY, PersistentDataType.STRING));
                    player.openInventory(inv);
                });
            });
        });
    }

    private void handleSetName(Villager villager, Player player, Inventory inv) {
        suspendedInventories.add(inv);
        player.closeInventory();
        wrapper.sendMessage(player, "enterNamePrompt");
        pendingChatPrompts.put(player.getUniqueId(), input -> {
            if (input.equalsIgnoreCase("cancel")) {
                wrapper.sendMessage(player, "nameCancelled");
            } else if (input.equalsIgnoreCase("none")) {
                foliaLib.getScheduler().runAtEntity(villager, task -> {
                    villager.customName(null);
                    villager.setCustomNameVisible(false);
                    wrapper.sendMessage(player, "nameCleared");
                    updateNameDisplayItem(inv, null);
                });
            } else {
                Component comp = parseNameComponent(input);
                foliaLib.getScheduler().runAtEntity(villager, task -> {
                    villager.customName(comp);
                    villager.setCustomNameVisible(true);
                    wrapper.sendMessage(player, "nameUpdated");
                    updateNameDisplayItem(inv, villager.customName());
                });
            }
            foliaLib.getScheduler().runAtEntity(player, task -> {
                inventoryMap.put(inv, villager);
                int currentPage = pageMap.getOrDefault(inv, 0);
                renderPage(villager, inv, currentPage);
                player.openInventory(inv);
            });
        });
    }

    /**
     * One handler for every chat prompt. AsyncChatEvent fires off the main thread, so the
     * map is concurrent and the prompt body reschedules onto the right region itself.
     */
    @SuppressWarnings("deprecation")
    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onPromptChat(org.bukkit.event.player.AsyncPlayerChatEvent event) {
        Consumer<String> prompt = pendingChatPrompts.remove(event.getPlayer().getUniqueId());
        if (prompt == null) {
            return;
        }
        // Paper fires this legacy event before AsyncChatEvent; cancelling here at LOWEST runs
        // ahead of chat plugins (CMI) that otherwise echo the cancelled message to the sender.
        event.setCancelled(true);
        prompt.accept(event.getMessage());
    }

    private void handleSetLimit(Villager villager, Player player, Inventory editor, int idx) {
        List<RecipeRow> rows = ensureBuffer(villager);
        RecipeRow row = idx < rows.size() ? rows.get(idx) : null;
        LimitMenu menu = new LimitMenu(villager, editor, idx, row == null ? null : row.limit);
        Inventory menuInv = Bukkit.createInventory(null, 27, Component.text("Trade limit"));
        limitMenus.put(menuInv, menu);
        renderLimitMenu(menuInv, menu);
        suspendedInventories.add(editor);
        foliaLib.getScheduler().runAtEntity(player, task -> player.openInventory(menuInv));
    }

    private void renderLimitMenu(Inventory inv, LimitMenu menu) {
        for (int i = 0; i < inv.getSize(); i++) inv.setItem(i, new ItemStack(Material.GRAY_STAINED_GLASS_PANE));
        List<RecipeRow> rows = ensureBuffer(menu.villager);
        ItemStack result = menu.idx < rows.size() ? rows.get(menu.idx).result : null;
        if (result != null && result.getType() != Material.AIR) inv.setItem(LIMIT_MENU_PREVIEW, result.clone());

        ItemStack uses = menuButton(Material.PAPER, "Uses", menu.uses == 0 ? "no limit" : String.valueOf(menu.uses),
                "Click, then type a number in chat", "0 removes the limit");
        uses.setAmount(Math.max(1, Math.min(64, menu.uses)));
        inv.setItem(LIMIT_MENU_USES, uses);
        inv.setItem(LIMIT_MENU_RESTOCK, menuButton(Material.CLOCK, "Restock", TradeLimit.describeInterval(menu.interval),
                "Click, then type 30m, 1h, 2d or never", "Starts at the first purchase after a restock"));
        inv.setItem(LIMIT_MENU_WHO, menu.global
                ? menuButton(Material.ENDER_CHEST, "Who", "everyone shares", "One stock for all players", "Click to switch")
                : menuButton(Material.PLAYER_HEAD, "Who", "each player", "Every player has their own uses", "Click to switch"));
        inv.setItem(LIMIT_MENU_DONE, menuButton(Material.LIME_DYE, "Done", "", "Back to the editor"));
    }

    private ItemStack menuButton(Material material, String label, String value, String... lore) {
        ItemStack item = new ItemStack(material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(value.isEmpty() ? Component.text(label, NamedTextColor.GOLD) : styledLabel(label, value));
        List<Component> lines = new ArrayList<>();
        for (String line : lore) lines.add(Component.text(line, NamedTextColor.GRAY));
        meta.lore(lines);
        item.setItemMeta(meta);
        return item;
    }

    private void handleLimitMenuClick(Inventory menuInv, LimitMenu menu, Player player, int raw) {
        switch (raw) {
            case LIMIT_MENU_USES -> {
                suspendedLimitMenus.add(menuInv);
                player.closeInventory();
                promptValue(player, "enterUsesPrompt", TradeLimit::parseUses,
                        uses -> reopenLimitMenu(player, menuInv, m -> m.uses = uses),
                        () -> reopenLimitMenu(player, menuInv, m -> { }));
            }
            case LIMIT_MENU_RESTOCK -> {
                suspendedLimitMenus.add(menuInv);
                player.closeInventory();
                promptValue(player, "enterRestockPrompt", TradeLimit::parseInterval,
                        interval -> reopenLimitMenu(player, menuInv, m -> m.interval = interval),
                        () -> reopenLimitMenu(player, menuInv, m -> { }));
            }
            case LIMIT_MENU_WHO -> {
                menu.global = !menu.global;
                applyLimit(menu);
                renderLimitMenu(menuInv, menu);
            }
            case LIMIT_MENU_DONE -> player.closeInventory();
            default -> { }
        }
    }

    private void reopenLimitMenu(Player player, Inventory menuInv, Consumer<LimitMenu> change) {
        foliaLib.getScheduler().runAtEntity(player, task -> {
            LimitMenu menu = limitMenus.get(menuInv);
            if (menu == null) return;
            change.accept(menu);
            applyLimit(menu);
            renderLimitMenu(menuInv, menu);
            player.openInventory(menuInv);
        });
    }

    private void applyLimit(LimitMenu menu) {
        List<RecipeRow> rows = ensureBuffer(menu.villager);
        while (rows.size() <= menu.idx) rows.add(new RecipeRow(null, null, null));
        rows.get(menu.idx).limit = menu.uses > 0 ? new TradeLimit(menu.uses, menu.interval, menu.global) : null;
    }

    /** Asks for one value in chat, asking again on bad input; {@code cancel} runs {@code onCancel}. */
    private <T> void promptValue(Player player, String promptKey, Function<String, T> parse, Consumer<T> onValue, Runnable onCancel) {
        wrapper.sendMessage(player, promptKey);
        pendingChatPrompts.put(player.getUniqueId(), input -> {
            if (input.trim().equalsIgnoreCase("cancel")) {
                onCancel.run();
                return;
            }
            T value;
            try {
                value = parse.apply(input);
            } catch (IllegalArgumentException e) {
                wrapper.sendMessage(player, "invalidInput", "0", e.getMessage());
                promptValue(player, promptKey, parse, onValue, onCancel);
                return;
            }
            onValue.accept(value);
        });
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPurchase(PlayerPurchaseEvent event) {
        MerchantSession session = merchantSessions.get(event.getMerchant());
        if (session == null) return;
        List<MerchantRecipe> recipes = event.getMerchant().getRecipes();
        int index = -1;
        for (int i = 0; i < recipes.size(); i++) {
            if (recipes.get(i) == event.getTrade()) {
                index = i;
                break;
            }
        }
        if (index < 0) {
            wrapper.logWarn("Purchased trade not found on its merchant; limit not applied");
            return;
        }
        TradeLimit limit = index < session.limits().size() ? session.limits().get(index) : null;
        if (limit == null) return;
        // Global stock may have been bought out by another player since this window opened
        UUID buyer = event.getPlayer().getUniqueId();
        if (!tradeStock.tryPurchase(session.villager(), index, buyer, limit)) {
            // Paper resends this merchant's offers on cancel; marking it used up makes that show the sold-out state
            event.getTrade().setUses(event.getTrade().getMaxUses());
            event.setCancelled(true);
            wrapper.sendMessage(event.getPlayer(), "tradeSoldOut");
            scheduleRestockRefresh(event.getMerchant(), session, index);
            return;
        }
        int used = tradeStock.used(session.villager(), index, buyer, limit);
        // Vanilla adds one use after the event; start from the stock's count in case it restocked while the window was open
        if (event.getTrade().getUses() != used - 1) event.getTrade().setUses(used - 1);
        if (used >= limit.limit()) {
            scheduleRestockRefresh(event.getMerchant(), session, index);
            if (limit.global()) refreshSoldOut(session.villager(), index, event.getMerchant());
        }
        refreshAfterPurchase(event.getMerchant(), session);
    }

    /**
     * Once the click that bought is done, shows the new stock on each limited trade in the buyer's window
     * (the client counts uses itself, so this also keeps it in step), then cleans the bought items.
     * A shift-click buys several times in one tick; this runs once for all of them.
     */
    private void refreshAfterPurchase(Merchant merchant, MerchantSession session) {
        if (!refreshingAfterPurchase.add(merchant)) return;
        Player player = session.player();
        foliaLib.getScheduler().runAtEntity(player, task -> {
            refreshingAfterPurchase.remove(merchant);
            List<Integer> limited = new ArrayList<>();
            for (int i = 0; i < session.limits().size(); i++) {
                if (session.limits().get(i) != null) limited.add(i);
            }
            updateWindow(merchant, session, limited, true);
            stripDisplayLore(player);
        });
    }

    /**
     * Moves the restock countdowns on in an open trade window, pushing only trades whose text changed.
     * Never reopens: if the window can't be updated in place, the countdowns stay frozen.
     */
    private void tickCountdowns(Merchant merchant, MerchantSession session) {
        Player viewer = session.player();
        UUID id = viewer.getUniqueId();
        long now = System.currentTimeMillis();
        List<Integer> changed = new ArrayList<>();
        for (int i = 0; i < session.limits().size(); i++) {
            TradeLimit limit = session.limits().get(i);
            if (limit == null || limit.intervalMillis() <= 0) continue;
            long restockAt = tradeStock.restockAt(session.villager(), i, id, limit);
            String shown = tradeStock.used(session.villager(), i, id, limit) + "|"
                    + (restockAt == 0 ? "" : TradeLimit.formatCountdown(restockAt - now));
            if (!shown.equals(session.shownCountdowns().put(i, shown))) changed.add(i);
        }
        if (!changed.isEmpty() && !updateWindow(merchant, session, changed, false)) {
            session.countdown().get().cancel();
        }
    }

    /**
     * Shows the current stock of {@code indexes} in a player's open trade window, in place when the server
     * allows it, otherwise by reopening if {@code reopenFallback}. Returns whether it updated in place.
     * Must run on the viewer's thread; does nothing once the window is closed.
     */
    private boolean updateWindow(Merchant merchant, MerchantSession session, List<Integer> indexes, boolean reopenFallback) {
        Player viewer = session.player();
        if (!(viewer.getOpenInventory().getTopInventory() instanceof MerchantInventory open)
                || open.getMerchant() != merchant) {
            return false;
        }
        Map<Integer, ItemStack> results = new HashMap<>();
        for (int i : indexes) {
            TradeLimit limit = session.limits().get(i);
            int used = tradeStock.used(session.villager(), i, viewer.getUniqueId(), limit);
            merchant.getRecipe(i).setUses(used);
            results.put(i, limitedCopy(session.base().get(i), limit, used,
                    tradeStock.restockAt(session.villager(), i, viewer.getUniqueId(), limit)).getResult());
        }
        if (offerRefresher.refresh(viewer, merchant, open, results)) return true;
        if (reopenFallback) reopenMerchant(merchant, session, () -> indexes.forEach(i -> refreshOffer(merchant, session, i)));
        return false;
    }

    /**
     * The per-player copy of a limited trade. Its result shows the stock in its lore; vanilla shows the
     * sold-out mark once uses reach maxUses.
     */
    private MerchantRecipe limitedCopy(MerchantRecipe base, TradeLimit limit, int used, long restockAt) {
        ItemStack result = cloneOrAir(base.getResult());
        ItemMeta meta = result.getItemMeta();
        if (meta != null) {
            List<Component> lore = meta.hasLore() ? new ArrayList<>(meta.lore()) : new ArrayList<>();
            List<Component> stock = stockLore(limit, used, restockAt);
            lore.addAll(stock);
            meta.lore(lore);
            meta.getPersistentDataContainer().set(DISPLAY_LINES_KEY, PersistentDataType.INTEGER, stock.size());
            result.setItemMeta(meta);
        }
        MerchantRecipe copy = new MerchantRecipe(result, used, limit.limit(), false);
        for (ItemStack ing : base.getIngredients()) {
            if (ing != null && ing.getType() != Material.AIR) {
                copy.addIngredient(cloneOrAir(ing));
            }
        }
        neutralizeRecipeDiscounts(copy);
        return copy;
    }

    private static List<Component> stockLore(TradeLimit limit, int used, long restockAt) {
        int left = limit.limit() - used;
        List<Component> lines = new ArrayList<>();
        lines.add(left > 0
                ? Component.text(left + " of " + limit.limit() + " left", NamedTextColor.YELLOW)
                : Component.text("Sold out", NamedTextColor.RED));
        String restock;
        if (limit.intervalMillis() == 0) {
            restock = "Doesn't restock";
        } else if (restockAt == 0) {
            restock = "Restocks " + TradeLimit.formatCountdown(limit.intervalMillis()) + " after the first buy";
        } else {
            restock = "Restocks in " + TradeLimit.formatCountdown(restockAt - System.currentTimeMillis());
        }
        lines.add(Component.text(restock, NamedTextColor.GRAY));
        if (limit.global()) lines.add(Component.text("Shared by all players", NamedTextColor.DARK_GRAY));
        lines.replaceAll(line -> line.decoration(TextDecoration.ITALIC, false));
        return lines;
    }

    /** Rebuilds a limited trade in an open window from the current stock; only safe right before a reopen. */
    private void refreshOffer(Merchant merchant, MerchantSession session, int index) {
        TradeLimit limit = session.limits().get(index);
        UUID viewer = session.player().getUniqueId();
        merchant.setRecipe(index, limitedCopy(session.base().get(index), limit,
                tradeStock.used(session.villager(), index, viewer, limit),
                tradeStock.restockAt(session.villager(), index, viewer, limit)));
    }

    /** Takes the stock lines off items a player bought, then re-adds each so it stacks with matching items. */
    private void stripDisplayLore(Player player) {
        ItemStack cursor = player.getItemOnCursor();
        if (hasDisplayLore(cursor)) player.setItemOnCursor(withoutDisplayLore(cursor));
        PlayerInventory inv = player.getInventory();
        if (hasDisplayLore(inv.getItemInOffHand())) inv.setItemInOffHand(withoutDisplayLore(inv.getItemInOffHand()));
        ItemStack[] storage = inv.getStorageContents();
        for (int slot = 0; slot < storage.length; slot++) {
            if (!hasDisplayLore(storage[slot])) continue;
            ItemStack clean = withoutDisplayLore(storage[slot]);
            inv.setItem(slot, null);
            Map<Integer, ItemStack> leftover = inv.addItem(clean);
            if (!leftover.isEmpty()) inv.setItem(slot, leftover.values().iterator().next());
        }
    }

    private boolean hasDisplayLore(ItemStack item) {
        return item != null && item.hasItemMeta()
                && item.getItemMeta().getPersistentDataContainer().has(DISPLAY_LINES_KEY, PersistentDataType.INTEGER);
    }

    private ItemStack withoutDisplayLore(ItemStack item) {
        ItemStack clean = item.clone();
        ItemMeta meta = clean.getItemMeta();
        Integer added = meta.getPersistentDataContainer().get(DISPLAY_LINES_KEY, PersistentDataType.INTEGER);
        meta.getPersistentDataContainer().remove(DISPLAY_LINES_KEY);
        List<Component> lore = meta.lore();
        if (lore != null && added != null) {
            List<Component> kept = new ArrayList<>(lore.subList(0, Math.max(0, lore.size() - added)));
            meta.lore(kept.isEmpty() ? null : kept);
        }
        clean.setItemMeta(meta);
        return clean;
    }

    @EventHandler(ignoreCancelled = true)
    public void onDropItem(PlayerDropItemEvent event) {
        ItemStack dropped = event.getItemDrop().getItemStack();
        if (hasDisplayLore(dropped)) event.getItemDrop().setItemStack(withoutDisplayLore(dropped));
    }

    /** Shows a just-emptied global trade as sold out in other players' open windows. */
    private void refreshSoldOut(UUID villager, int index, Merchant buyerMerchant) {
        for (Map.Entry<Merchant, MerchantSession> entry : merchantSessions.entrySet()) {
            Merchant merchant = entry.getKey();
            MerchantSession session = entry.getValue();
            if (merchant == buyerMerchant || !session.villager().equals(villager)) continue;
            foliaLib.getScheduler().runAtEntity(session.player(), task -> {
                updateWindow(merchant, session, List.of(index), true);
                scheduleRestockRefresh(merchant, session, index);
            });
        }
    }

    /** Makes a sold-out trade buyable again in an open window once its stock restocks. */
    private void scheduleRestockRefresh(Merchant merchant, MerchantSession session, int index) {
        TradeLimit limit = session.limits().get(index);
        Player viewer = session.player();
        long restockAt = tradeStock.restockAt(session.villager(), index, viewer.getUniqueId(), limit);
        if (restockAt == 0 || session.restockTimers().containsKey(index)) return;
        long delay = Math.max(0, restockAt - System.currentTimeMillis()) + 50;
        WrappedTask timer = foliaLib.getScheduler().runAtEntityLater(viewer, () -> {
            session.restockTimers().remove(index);
            if (merchantSessions.get(merchant) != session) return; // window closed
            int used = tradeStock.used(session.villager(), index, viewer.getUniqueId(), limit);
            if (used >= limit.limit()) {
                // Ticks can run ahead of the wall clock, and shared stock may be bought again; wait for the next restock
                scheduleRestockRefresh(merchant, session, index);
                return;
            }
            updateWindow(merchant, session, List.of(index), true);
        }, delay, TimeUnit.MILLISECONDS);
        session.restockTimers().put(index, timer);
    }

    /**
     * Applies {@code change} to a player's open trade window and reopens it so the client sees it; the
     * fallback when {@link OfferRefresher} can't update it in place. Reopening resets the trade selection.
     * Must run on the viewer's thread; does nothing once the window is closed.
     */
    private void reopenMerchant(Merchant merchant, MerchantSession session, Runnable change) {
        Player viewer = session.player();
        if (!(viewer.getOpenInventory().getTopInventory() instanceof MerchantInventory open)
                || open.getMerchant() != merchant) {
            return;
        }
        change.run();
        reopeningMerchants.add(merchant);
        try {
            viewer.openMerchant(merchant, true);
        } finally {
            reopeningMerchants.remove(merchant);
        }
    }

    private void handleDeleteVillager(Villager villager, Player player, Inventory inv) {
        // Proactively drop GUI state so InventoryClose doesn't try to save
        inventoryMap.remove(inv);
        tradeAlteredMap.remove(inv);
        pageMap.remove(inv);
        editBuffer.remove(villager);
        tradeStock.clearVillager(villager.getUniqueId());
        limitCache.remove(villager.getUniqueId());
        pendingProfessionMap.remove(villager);
        permissionMap.remove(villager.getUniqueId());
        staticMap.remove(villager.getUniqueId());

        // Close GUI to avoid further interactions
        player.closeInventory();

        // Schedule removal on the villager's region thread
        foliaLib.getScheduler().runAtEntity(villager, task -> {
            try {
                if (registry != null) registry.remove(villager.getUniqueId());
                villager.remove();
            } catch (Throwable ignored) { }
            wrapper.sendMessage(player, "villagerDeleted");
        });
    }

    /**
     * The handleStaticModeToggle method toggles the static mode of a Villager entity.
     * If the Villager is in static mode, it deactivates the static mode and vice versa.
     * It updates the display item in the inventory to reflect the new static mode status.
     *
     * @param villager The Villager entity whose static mode is to be toggled.
     * @param player   The Player who toggled the static mode.
     * @param inv      The Inventory associated with the Villager entity.
     */
    // Static controls removed from GUI; villagers are always static when managed

    /**
     * The handleProfessionChange method changes the profession of a Villager entity to the next profession in the list.
     * It updates the display item in the inventory to reflect the new profession.
     *
     * @param villager The Villager entity whose profession is to be changed.
     * @param player   The Player who changed the profession.
     * @param inv      The Inventory associated with the Villager entity.
     */
    private void handleProfessionChange(Villager villager, Player player, Inventory inv) {
        // Don't change profession immediately - just cycle through the pending profession
        Villager.Profession currentProfession = pendingProfessionMap.getOrDefault(villager, villager.getProfession());
        Villager.Profession nextProfession = getNextProfession(currentProfession);

        // Store the pending profession change for when we save
        pendingProfessionMap.put(villager, nextProfession);

        // Apply immediately to the entity so players see the change live
        foliaLib.getScheduler().runAtEntity(villager, task -> {
            allowCareerChange.add(villager.getUniqueId());
            try {
                villager.setProfession(nextProfession);
                // reflect immediately in PDC so chunk unload/load keeps intended state
                villager.getPersistentDataContainer().set(PROFESSION_KEY, PersistentDataType.STRING, nextProfession.getKey().getKey());
            } finally {
                allowCareerChange.remove(villager.getUniqueId());
            }
        });

        // Update the display immediately
        updateProfessionDisplayItem(inv, nextProfession);
        tradeAlteredMap.put(inv, true);
    }

    /**
     * Activates static mode for a Villager entity.
     *
     * @param villager The Villager entity to activate static mode for.
     * @param player   The Player who triggered the activation.
     */
    void activateStaticMode(Villager villager, Player player) {
        wrapper.logDebugPlayer(player, "Static Mode Activated");
        staticMap.put(villager.getUniqueId(), true);
        villager.setInvulnerable(true);
        villager.setAware(false);
        villager.setGravity(false);
        villager.setSilent(plugin.getConfig().getBoolean("mute-villager-sound", false));
        villager.setVelocity(new Vector(0.0, 0.0, 0.0));
        Location currentLocation = villager.getLocation();
        Location centeredLocation = new Location(
                currentLocation.getWorld(),
                Math.floor(currentLocation.getX()) + 0.5,
                currentLocation.getY(),
                Math.floor(currentLocation.getZ()) + 0.5
        );
        villager.teleportAsync(centeredLocation);
        if (villager.getProfession() == Villager.Profession.NONE || villager.getProfession() == Villager.Profession.NITWIT) {
            villager.setProfession(Villager.Profession.ARMORER);
        }
        // Mark as plugin-managed in PDC and enforce non-collidable
        PersistentDataContainer dataContainer = villager.getPersistentDataContainer();
        dataContainer.set(STATIC_KEY, PersistentDataType.STRING, "true");
        villager.setCollidable(false);
        villager.setRecipes(new ArrayList<>());
    }

    /**
     * Deactivates the static mode of a Villager entity.
     *
     * @param villager The Villager entity whose static mode is to be deactivated.
     * @param player   The Player who is deactivating the static mode.
     */
    void deactivateStaticMode(Villager villager, Player player) {
    }

    /**
     * Retrieves the next profession in the list of professions for a Villager.
     *
     * @param currentProfession - The current profession of the Villager.
     * @return The next profession in the list.
     */
    private Villager.Profession getNextProfession(Villager.Profession currentProfession) {
        // Cycle only through valid working professions in a stable order
        Villager.Profession[] allowed = new Villager.Profession[]{
                Villager.Profession.ARMORER,
                Villager.Profession.BUTCHER,
                Villager.Profession.CARTOGRAPHER,
                Villager.Profession.CLERIC,
                Villager.Profession.FARMER,
                Villager.Profession.FISHERMAN,
                Villager.Profession.FLETCHER,
                Villager.Profession.LEATHERWORKER,
                Villager.Profession.LIBRARIAN,
                Villager.Profession.MASON,
                Villager.Profession.SHEPHERD,
                Villager.Profession.TOOLSMITH,
                Villager.Profession.WEAPONSMITH
        };

        int idx = 0;
        for (int i = 0; i < allowed.length; i++) {
            if (allowed[i] == currentProfession) {
                idx = i;
                break;
            }
        }
        return allowed[(idx + 1) % allowed.length];
    }

    /**
     * Gets the next villager type (biome appearance) in a cyclic order.
     *
     * @param currentType The current type of the villager.
     * @return The next type in the cycle.
     */
    private Villager.Type getNextType(Villager.Type currentType) {
        Villager.Type[] types = new Villager.Type[]{
                Villager.Type.DESERT,
                Villager.Type.JUNGLE,
                Villager.Type.PLAINS,
                Villager.Type.SAVANNA,
                Villager.Type.SNOW,
                Villager.Type.SWAMP,
                Villager.Type.TAIGA
        };

        int idx = 0;
        for (int i = 0; i < types.length; i++) {
            if (types[i] == currentType) {
                idx = i;
                break;
            }
        }
        return types[(idx + 1) % types.length];
    }

    /**
     * Gets the next villager level in a cyclic order (1-5).
     *
     * @param currentLevel The current level of the villager.
     * @return The next level (wraps from 5 back to 1).
     */
    private int getNextLevel(int currentLevel) {
        return (currentLevel % 5) + 1;
    }

    /**
     * Gets the display name for a villager level.
     *
     * @param level The villager level (1-5).
     * @return The display name for the level.
     */
    private String getLevelName(int level) {
        return switch (level) {
            case 1 -> "Novice";
            case 2 -> "Apprentice";
            case 3 -> "Journeyman";
            case 4 -> "Expert";
            case 5 -> "Master";
            default -> "Unknown";
        };
    }

    /**
     * Creates a styled component with gold label and white value.
     *
     * @param label The label text.
     * @param value The value text.
     * @return A styled Component.
     */
    private Component styledLabel(String label, String value) {
        return Component.text(label + ": ", NamedTextColor.GOLD)
                .append(Component.text(value, NamedTextColor.WHITE));
    }

    /**
     * Formats an enum name to title case (e.g., PLAINS -> Plains).
     *
     * @param name The enum name in uppercase.
     * @return The formatted name in title case.
     */
    private String toTitleCase(String name) {
        if (name == null || name.isEmpty()) return name;
        return Character.toUpperCase(name.charAt(0)) + name.substring(1).toLowerCase(Locale.ROOT);
    }

    /**
     * Resolves a stored profession name to a Villager.Profession via Registry.
     * Accepts both legacy uppercase names ("FARMER") and lowercase keys ("farmer").
     * Returns Villager.Profession.NONE for null, empty, or unknown names.
     */
    private static Villager.Profession resolveProfession(String stored) {
        if (stored == null || stored.isEmpty()) return Villager.Profession.NONE;
        Villager.Profession p = Registry.VILLAGER_PROFESSION.get(NamespacedKey.minecraft(stored.toLowerCase(Locale.ROOT)));
        return p != null ? p : Villager.Profession.NONE;
    }

    /**
     * Resolves a stored villager type name to a Villager.Type via Registry.
     * Accepts both legacy uppercase names and lowercase keys. Returns null for unknown.
     */
    private static Villager.Type resolveVillagerType(String stored) {
        if (stored == null || stored.isEmpty()) return null;
        return Registry.VILLAGER_TYPE.get(NamespacedKey.minecraft(stored.toLowerCase(Locale.ROOT)));
    }

    /**
     * Updates the display item in the inventory to reflect the new profession.
     *
     * @param inv            The Inventory object associated with the Villager entity.
     * @param nextProfession The Profession object representing the next profession for the Villager entity.
     */
    private void updateProfessionDisplayItem(Inventory inv, Villager.Profession nextProfession) {
        ItemStack changeProfessionItem = inv.getItem(at(inv, SLOT_PROFESSION));
        if (changeProfessionItem == null) {
            changeProfessionItem = new ItemStack(Material.LEATHER_CHESTPLATE);
        }
        ItemMeta meta = changeProfessionItem.getItemMeta();
        meta.displayName(styledLabel("Profession", toTitleCase(nextProfession.getKey().getKey())));
        meta.lore(List.of(Component.text("Click to change profession", NamedTextColor.GRAY)));
        changeProfessionItem.setItemMeta(meta);
        inv.setItem(at(inv, SLOT_PROFESSION), changeProfessionItem);
    }

    /**
     * Updates the type display item in the inventory (SLOT_TYPE).
     *
     * @param inv  The Inventory object.
     * @param type The villager type to display.
     */
    private void updateTypeDisplayItem(Inventory inv, Villager.Type type) {
        ItemStack typeItem = new ItemStack(Material.GRASS_BLOCK);
        ItemMeta meta = typeItem.getItemMeta();
        meta.displayName(styledLabel("Type", toTitleCase(type.getKey().getKey())));
        meta.lore(List.of(Component.text("Click to change biome appearance", NamedTextColor.GRAY)));
        typeItem.setItemMeta(meta);
        inv.setItem(at(inv, SLOT_TYPE), typeItem);
    }

    /**
     * Updates the level display item in the inventory (SLOT_LEVEL).
     *
     * @param inv   The Inventory object.
     * @param level The villager level to display.
     */
    private void updateLevelDisplayItem(Inventory inv, int level) {
        ItemStack levelItem = new ItemStack(Material.EXPERIENCE_BOTTLE);
        ItemMeta meta = levelItem.getItemMeta();
        meta.displayName(styledLabel("Level", getLevelName(level)));
        meta.lore(List.of(Component.text("Click to change trading level", NamedTextColor.GRAY)));
        levelItem.setItemMeta(meta);
        inv.setItem(at(inv, SLOT_LEVEL), levelItem);
    }

    /**
     * Handles type change when the type button is clicked.
     *
     * @param villager The villager entity.
     * @param player   The player who clicked.
     * @param inv      The inventory.
     */
    private void handleTypeChange(Villager villager, Player player, Inventory inv) {
        foliaLib.getScheduler().runAtEntity(villager, task -> {
            Villager.Type currentType = villager.getVillagerType();
            Villager.Type nextType = getNextType(currentType);
            villager.setVillagerType(nextType);
            villager.getPersistentDataContainer().set(TYPE_KEY, PersistentDataType.STRING, nextType.getKey().getKey());

            foliaLib.getScheduler().runNextTick(t -> {
                updateTypeDisplayItem(inv, nextType);
            });
        });
        tradeAlteredMap.put(inv, true);
    }

    /**
     * Handles level change when the level button is clicked.
     *
     * @param villager The villager entity.
     * @param player   The player who clicked.
     * @param inv      The inventory.
     */
    private void handleLevelChange(Villager villager, Player player, Inventory inv) {
        foliaLib.getScheduler().runAtEntity(villager, task -> {
            int currentLevel = villager.getVillagerLevel();
            int nextLevel = getNextLevel(currentLevel);
            villager.setVillagerLevel(nextLevel);
            villager.getPersistentDataContainer().set(LEVEL_KEY, PersistentDataType.INTEGER, nextLevel);

            foliaLib.getScheduler().runNextTick(t -> {
                updateLevelDisplayItem(inv, nextLevel);
            });
        });
        tradeAlteredMap.put(inv, true);
    }

    private void updateNameDisplayItem(Inventory inv, Component nameComp) {
        ItemStack setNameItem = new ItemStack(Material.NAME_TAG);
        ItemMeta setNameMeta = setNameItem.getItemMeta();
        Component label = (nameComp == null)
                ? styledLabel("Name", "(none)")
                : Component.text("Name: ", NamedTextColor.GOLD).append(nameComp);
        setNameMeta.displayName(label);
        setNameMeta.lore(List.of(Component.text("Click to set custom name", NamedTextColor.GRAY)));
        setNameItem.setItemMeta(setNameMeta);
        inv.setItem(at(inv, SLOT_NAME), setNameItem);
    }

    private String getPlainName(Villager villager) {
        Component comp = villager.customName();
        if (comp == null) return null;
        return PlainTextComponentSerializer.plainText().serialize(comp);
    }

    private Component parseNameComponent(String input) {
        String msg = input.trim();
        if (msg.toLowerCase().startsWith("mini:")) {
            return MiniMessage.miniMessage().deserialize(msg.substring(5));
        }
        if (msg.toLowerCase().startsWith("mm:")) {
            return MiniMessage.miniMessage().deserialize(msg.substring(3));
        }
        // Heuristic: contains MiniMessage-like tags
        if (msg.contains("<") && msg.contains(">")) {
            try {
                return MiniMessage.miniMessage().deserialize(msg);
            } catch (Throwable ignored) {
            }
        }
        // Legacy color codes
        if (msg.indexOf('&') >= 0 || msg.indexOf('§') >= 0) {
            String normalized = msg.replace('§', '&');
            return LegacyComponentSerializer.legacyAmpersand().deserialize(normalized);
        }
        return Component.text(msg);
    }

    private boolean isVillagerManaged(Villager villager) {
        UUID id = villager.getUniqueId();
        Boolean cached = staticMap.get(id);
        if (cached != null) {
            return cached;
        }
        PersistentDataContainer container = villager.getPersistentDataContainer();
        String stored = container.get(STATIC_KEY, PersistentDataType.STRING);
        if (stored != null) {
            boolean managed = Boolean.parseBoolean(stored);
            staticMap.put(id, managed);
            return managed;
        }
        return false;
    }

    /**
     * The onEntityPathFind method is an event handler method that is called when an entity tries to find a path to a target location.
     * It checks if the entity is a Villager, If it is not, the method returns.
     * If the entity is a Villager and its static mode is set to true, the method cancels the pathfinding event.
     *
     * @param event The EntityPathfindEvent object representing the event that occurred.
     */
    @EventHandler
    public void onEntityPathFind(EntityPathfindEvent event) {
        if (!(event.getEntity() instanceof Villager villager)) {
            return;
        }

        if (isVillagerManaged(villager)) {
            event.setCancelled(true);
        }
    }

    /**
     * The onEntityDamage method is an event handler method that is called when an entity is damaged.
     * It checks if the damaged entity is an instance of Villager.
     * If it is, it checks if the villager is in the static mode, and cancels the damage event if it is.
     *
     * @param event The EntityDamageEvent object representing the event that occurred.
     */
    @EventHandler
    public void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Villager villager)) {
            return;
        }

        if (isVillagerManaged(villager)) {
            event.setCancelled(true);
        }
    }

    /**
     * Managed villagers are immovable. setInvulnerable blocks damage but explosion knockback
     * is applied as a separate velocity impulse, so it must be cancelled here too.
     */
    @EventHandler
    public void onEntityKnockback(EntityKnockbackEvent event) {
        if (event.getEntity() instanceof Villager villager && isVillagerManaged(villager)) {
            event.setCancelled(true);
        }
    }

    /**
     * The onVillagerCareerChange method is an event handler method that is called when a Villager's career changes.
     * It cancels the career change event if the Villager is in the static mode.
     *
     * @param event The VillagerCareerChangeEvent object representing the event that occurred.
     */
    @EventHandler
    public void onVillagerCareerChange(VillagerCareerChangeEvent event) {

        Villager villager = event.getEntity();

        // If this change is initiated by our save flow, allow it
        if (allowCareerChange.contains(villager.getUniqueId())) {
            return;
        }

        if (isVillagerManaged(villager)) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onEntityDamageByEntity(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Villager) || !(event.getDamager() instanceof Player)) {
            return;
        }

        Player player = (Player) event.getDamager();
        ItemStack itemInHand = player.getInventory().getItemInMainHand();

        if (itemInHand.getType() == Material.NAME_TAG) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        Inventory inv = event.getInventory();
        LimitMenu limitMenu = limitMenus.get(inv);
        if (limitMenu != null) {
            if (suspendedLimitMenus.remove(inv)) return;
            limitMenus.remove(inv);
            Player player = (Player) event.getPlayer();
            foliaLib.getScheduler().runAtEntity(player, task -> {
                renderPage(limitMenu.villager, limitMenu.editor, pageMap.getOrDefault(limitMenu.editor, 0));
                player.openInventory(limitMenu.editor);
            });
            return;
        }
        if (inventoryMap.containsKey(inv)) {
            Villager villager = inventoryMap.get(inv);
            Player player = (Player) event.getPlayer();

            // Internal close (chat prompt round-trip): capture in-progress edits to the buffer
            // but keep editor state alive so the same inv can be reopened with full context.
            if (suspendedInventories.remove(inv)) {
                syncVisiblePageToBuffer(villager, inv);
                return;
            }

            // Build new recipes from the visible buffer and save
            syncVisiblePageToBuffer(villager, inv);
            List<MerchantRecipe> newRecipes = new ArrayList<>();
            List<TradeLimit> newLimits = new ArrayList<>();
            for (RecipeRow row : ensureBuffer(villager)) {
                if (row.isEmpty()) continue;
                MerchantRecipe newRecipe = new MerchantRecipe(cloneOrAir(row.result), 9999);
                if (row.ingredient1 != null && row.ingredient1.getType() != Material.AIR) {
                    newRecipe.addIngredient(cloneOrAir(row.ingredient1));
                }
                if (row.ingredient2 != null && row.ingredient2.getType() != Material.AIR) {
                    newRecipe.addIngredient(cloneOrAir(row.ingredient2));
                }
                neutralizeRecipeDiscounts(newRecipe);
                newRecipes.add(newRecipe);
                newLimits.add(row.limit);
            }
            if (newLimits.stream().allMatch(Objects::isNull)) newLimits.clear();

            // Only save for managed/static villagers (editor only opens for these)
            if (isVillagerManaged(villager)) {
                foliaLib.getScheduler().runAtEntity(villager, task -> {
                    // Apply pending profession change before saving
                    if (pendingProfessionMap.containsKey(villager)) {
                        // Temporarily allow the career change event from this setProfession call
                        allowCareerChange.add(villager.getUniqueId());
                        try {
                            villager.setProfession(pendingProfessionMap.get(villager));
                        } finally {
                            allowCareerChange.remove(villager.getUniqueId());
                        }
                        pendingProfessionMap.remove(villager);
                    }

                    // Counters are per trade index, so any change to the trades or limits starts them over
                    if (!sameTrades(villager.getRecipes(), newRecipes) || !readLimits(villager).equals(newLimits)) {
                        tradeStock.clearVillager(villager.getUniqueId());
                    }
                    if (newLimits.isEmpty()) {
                        villager.getPersistentDataContainer().remove(LIMITS_KEY);
                    } else {
                        villager.getPersistentDataContainer().set(LIMITS_KEY, PersistentDataType.STRING, TradeLimit.encode(newLimits));
                    }
                    cacheLimits(villager.getUniqueId(), newLimits);
                    villager.setRecipes(newRecipes);
                    storeVillagerData(villager);
                    // Silent save; no chat spam
                });
            }

            // Cleanup state for this inventory
            tradeAlteredMap.remove(inv);
            pageMap.remove(inv);
            inventoryMap.remove(inv);
            editBuffer.remove(villager);
            pendingProfessionMap.remove(villager);
        }

        // Restore Hero of the Village if we removed it for a merchant trade
        if (event.getPlayer() instanceof Player player && event.getInventory() instanceof MerchantInventory merchantInv) {
            if (!reopeningMerchants.contains(merchantInv.getMerchant())) {
                MerchantSession closed = merchantSessions.remove(merchantInv.getMerchant());
                if (closed != null) {
                    closed.restockTimers().values().forEach(WrappedTask::cancel);
                    WrappedTask countdown = closed.countdown().get();
                    if (countdown != null) countdown.cancel();
                    foliaLib.getScheduler().runAtEntity(player, task -> stripDisplayLore(player));
                }
            }
            UUID id = player.getUniqueId();
            PotionEffect prev = removedHotv.remove(id);
            if (prev != null) {
                player.addPotionEffect(prev);
            }
        }
    }

    private static boolean sameTrades(List<MerchantRecipe> a, List<MerchantRecipe> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            if (!a.get(i).getResult().equals(b.get(i).getResult())
                    || !a.get(i).getIngredients().equals(b.get(i).getIngredients())) {
                return false;
            }
        }
        return true;
    }

    private static final double TURN_RADIUS = 5.0;

    @EventHandler
    public void onPlayerMove(PlayerMoveEvent event) {
        if (!event.hasChangedPosition()) {
            return;
        }
        Player player = event.getPlayer();
        Location playerLocation = event.getTo().clone();

        // Vehicle/passenger moves can fire off the region thread on Folia; getNearbyEntities requires the owning tick thread.
        foliaLib.getScheduler().runAtEntity(player, task -> {
            if (!player.isOnline()) {
                return;
            }
            for (Entity entity : player.getNearbyEntities(TURN_RADIUS, TURN_RADIUS, TURN_RADIUS)) {
                if (entity instanceof Villager villager && isVillagerManaged(villager)) {
                    turnVillagerTowardsPlayer(villager, playerLocation);
                }
            }
        });
    }

    private void turnVillagerTowardsPlayer(Villager villager, Location playerLocation) {
        Location villagerLocation = villager.getLocation();
        Vector direction = playerLocation.toVector().subtract(villagerLocation.toVector());
        villagerLocation.setDirection(direction);
        villager.teleportAsync(villagerLocation);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        pendingChatPrompts.remove(id);
        PotionEffect prev = removedHotv.remove(id);
        if (prev != null) {
            // Best-effort restore on next login not feasible; just drop to avoid giving free effect time.
        }
    }


}
