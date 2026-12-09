package org.yusaki.villagertradeedit;

import com.tcoded.folialib.FoliaLib;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.plugin.java.JavaPlugin;
import org.yusaki.lib.YskLib;
import org.yusaki.lib.config.ConfigMigration;
import org.yusaki.lib.config.ConfigUpdateOptions;
import org.yusaki.lib.modules.CommandAliasManager;

import java.io.File;
import java.io.IOException;


public final class VillagerTradeEdit extends JavaPlugin {

    private YskLib yskLib;
    public YskLibWrapper wrapper;
    private FoliaLib foliaLib;
    private VillagerEditListener villagerEditListener;
    private NamespacedKey forceSpawnKey;
    private NamespacedKey vteIdKey;
    private VillagerRegistry villagerRegistry;
    private TradeStock tradeStock;
    private File tradeStockFile;
    private VTEPlaceholders placeholders;
    // Read by placeholders from any thread, so it can't go through getConfig() there
    private volatile boolean advancedMode;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        yskLib = (YskLib) Bukkit.getPluginManager().getPlugin("YskLib");
        updateConfigSchema();
        advancedMode = getConfig().getBoolean("advanced-mode", false);
        yskLib.loadMessages(this);
        wrapper = new YskLibWrapper(yskLib);
        foliaLib = new FoliaLib(this);
        forceSpawnKey = new NamespacedKey(this, "force_spawn");
        vteIdKey = new NamespacedKey(this, "vte_id");
        villagerRegistry = new VillagerRegistry(this, foliaLib);
        villagerRegistry.load();
        villagerRegistry.startAutoSave();
        tradeStock = new TradeStock(System::currentTimeMillis);
        tradeStockFile = new File(getDataFolder(), "stock.yml");
        tradeStock.load(tradeStockFile);
        foliaLib.getScheduler().runTimerAsync(t -> {
            if (tradeStock.isDirty()) saveTradeStock();
        }, 600L, 600L);
        getLogger().info("VillagerTradeEdit enabled!");
        villagerEditListener = new VillagerEditListener();
        getServer().getPluginManager().registerEvents(villagerEditListener, this);
        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            placeholders = new VTEPlaceholders(this, villagerEditListener);
            placeholders.register();
        }
        VTECommandExecutor vteCommandExecutor = new VTECommandExecutor(this, villagerEditListener);
        getServer().getPluginManager().registerEvents(new SelectionListener(vteCommandExecutor.getSelections()), this);
        this.getCommand("vte").setExecutor(vteCommandExecutor);
        this.getCommand("vte").setTabCompleter(vteCommandExecutor);
        applyCommandAliases();

        // Restore data for any already-loaded villagers (important for plugin reloads and server wake-ups)
        restoreAllLoadedVillagers(villagerEditListener);
    }

    /**
     * Restores data for all already-loaded managed villagers.
     * Called during plugin enable to handle cases where:
     * - Plugin is reloaded while server is running
     * - Server wakes from sleep with chunks already loaded
     * - Plugin loads after villagers are already in memory
     */
    private void restoreAllLoadedVillagers(VillagerEditListener listener) {
        foliaLib.getScheduler().runNextTick((task) -> {
            int restoredCount = 0;
            for (org.bukkit.World world : Bukkit.getWorlds()) {
                if (!wrapper.canExecuteInWorld(world)) {
                    continue;
                }
                for (org.bukkit.entity.Entity entity : world.getEntities()) {
                    if (entity instanceof org.bukkit.entity.Villager) {
                        org.bukkit.entity.Villager villager = (org.bukkit.entity.Villager) entity;
                        org.bukkit.persistence.PersistentDataContainer pdc = villager.getPersistentDataContainer();
                        org.bukkit.NamespacedKey staticKey = new org.bukkit.NamespacedKey(this, "static");

                        if (pdc.has(staticKey, org.bukkit.persistence.PersistentDataType.STRING)) {
                            listener.retrieveVillagerData(villager);
                            restoredCount++;
                        }
                    }
                }
            }
            if (restoredCount > 0) {
                getLogger().info("Restored data for " + restoredCount + " already-loaded managed villagers");
            }
        });
    }

    @Override
    public void onDisable() {
        // persist() keeps an expansion past its plugin's disable unless it's unregistered
        if (placeholders != null) placeholders.unregister();
        getLogger().info("VillagerTradeEdit disabling, saving all managed villagers...");
        saveAllManagedVillagers();
        if (villagerRegistry != null) {
            villagerRegistry.save();
        }
        if (tradeStock != null) {
            saveTradeStock();
        }
        getLogger().info("VillagerTradeEdit disabled!");
    }

    private void saveTradeStock() {
        try {
            tradeStock.save(tradeStockFile);
        } catch (IOException e) {
            getLogger().severe("Failed to save stock.yml: " + e.getMessage());
        }
    }

    /**
     * Saves data for all managed villagers across all enabled worlds.
     * Called during plugin disable to ensure persistence through server restarts and sleep cycles.
     */
    private void saveAllManagedVillagers() {
        // Folia: world.getEntities() + PDC writes off-region trip TickThread checks.
        if (foliaLib != null && foliaLib.isFolia()) {
            return;
        }

        int savedCount = 0;
        for (org.bukkit.World world : Bukkit.getWorlds()) {
            if (!wrapper.canExecuteInWorld(world)) {
                continue;
            }
            for (org.bukkit.entity.Entity entity : world.getEntities()) {
                if (entity instanceof org.bukkit.entity.Villager) {
                    org.bukkit.entity.Villager villager = (org.bukkit.entity.Villager) entity;
                    org.bukkit.persistence.PersistentDataContainer pdc = villager.getPersistentDataContainer();
                    org.bukkit.NamespacedKey staticKey = new org.bukkit.NamespacedKey(this, "static");

                    if (pdc.has(staticKey, org.bukkit.persistence.PersistentDataType.STRING)) {
                        if (villagerEditListener != null) {
                            villagerEditListener.storeVillagerDataSync(villager);
                            savedCount++;
                        }
                    }
                }
            }
        }
        getLogger().info("Saved data for " + savedCount + " managed villagers");
    }

    public static VillagerTradeEdit getInstance() {
        return getPlugin(VillagerTradeEdit.class);
    }

    public FoliaLib getFoliaLib() {
        return foliaLib;
    }

    public TradeStock getTradeStock() {
        return tradeStock;
    }

    public NamespacedKey getForceSpawnKey() {
        return forceSpawnKey;
    }

    public NamespacedKey getVteIdKey() {
        return vteIdKey;
    }

    public VillagerRegistry getVillagerRegistry() {
        return villagerRegistry;
    }

    public boolean isAdvancedMode() {
        return advancedMode;
    }

    public void reloadPluginConfig() {
        updateConfigSchema();
        advancedMode = getConfig().getBoolean("advanced-mode", false);
        yskLib.loadMessages(this);
        applyCommandAliases();
    }

    private void updateConfigSchema() {
        ConfigUpdateOptions configOptions = ConfigUpdateOptions.builder()
                .fileName("config.yml")
                .resourcePath("config.yml")
                .versionPath("version")
                .reloadAction(file -> reloadConfig())
                .resetAction(file -> saveDefaultConfig())
                .skipMergeIfVersionMatches(true)
                .addMigration(ConfigMigration.of(3.0, configuration -> {
                    Object value = configuration.get("debug");
                    if (value instanceof Boolean booleanValue) {
                        configuration.set("debug", booleanValue ? 3 : 0);
                    }
                }, "Convert legacy boolean debug flag to numeric level"))
                .build();
        yskLib.updateConfig(this, configOptions);
    }

    private void applyCommandAliases() {
        CommandAliasManager.applyAliases(this, "vte", getConfig(), "settings.command-aliases.vte");
    }

}
