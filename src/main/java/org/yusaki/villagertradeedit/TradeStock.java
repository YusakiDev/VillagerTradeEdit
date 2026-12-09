package org.yusaki.villagertradeedit;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.logging.Logger;

/**
 * Uses of limited trades, keyed by villager, trade index and buyer (none for global stock).
 * A window opens at the first purchase after a restock and restocks one interval later.
 */
public final class TradeStock {

    private static final Logger LOGGER = Logger.getLogger("VillagerTradeEdit");

    private record Key(UUID villager, int index, UUID player) {
        String encode() {
            return villager + ":" + index + ":" + (player == null ? "*" : player);
        }

        static Key decode(String s) {
            String[] f = s.split(":");
            return new Key(UUID.fromString(f[0]), Integer.parseInt(f[1]), f[2].equals("*") ? null : UUID.fromString(f[2]));
        }
    }

    /** {@code restockAt} 0 means the window never restocks. */
    private record Entry(int uses, long restockAt) {
        boolean restocked(long now) {
            return restockAt != 0 && now >= restockAt;
        }
    }

    private final LongSupplier clock;
    private final Map<Key, Entry> entries = new ConcurrentHashMap<>();
    private final AtomicBoolean dirty = new AtomicBoolean(false);

    public TradeStock(LongSupplier clock) {
        this.clock = clock;
    }

    private static Key key(UUID villager, int index, UUID player, TradeLimit limit) {
        return new Key(villager, index, limit.global() ? null : player);
    }

    public int used(UUID villager, int index, UUID player, TradeLimit limit) {
        Entry e = entries.get(key(villager, index, player, limit));
        return e == null || e.restocked(clock.getAsLong()) ? 0 : e.uses;
    }

    /** Epoch millis when the current window restocks; 0 when nothing is counted or it never restocks. */
    public long restockAt(UUID villager, int index, UUID player, TradeLimit limit) {
        Entry e = entries.get(key(villager, index, player, limit));
        return e == null || e.restocked(clock.getAsLong()) ? 0 : e.restockAt;
    }

    /** Records one purchase; false when the trade is sold out for this buyer. */
    public boolean tryPurchase(UUID villager, int index, UUID player, TradeLimit limit) {
        long now = clock.getAsLong();
        boolean[] bought = {false};
        entries.compute(key(villager, index, player, limit), (k, e) -> {
            if (e == null || e.restocked(now)) {
                e = new Entry(0, limit.intervalMillis() == 0 ? 0 : now + limit.intervalMillis());
            }
            if (e.uses >= limit.limit()) return e;
            bought[0] = true;
            return new Entry(e.uses + 1, e.restockAt);
        });
        if (bought[0]) dirty.set(true);
        return bought[0];
    }

    public void clearVillager(UUID villager) {
        if (entries.keySet().removeIf(k -> k.villager.equals(villager))) dirty.set(true);
    }

    int size() {
        return entries.size();
    }

    public boolean isDirty() {
        return dirty.get();
    }

    public synchronized void save(File file) throws IOException {
        dirty.set(false);
        long now = clock.getAsLong();
        entries.values().removeIf(e -> e.restocked(now));
        YamlConfiguration cfg = new YamlConfiguration();
        for (Map.Entry<Key, Entry> e : entries.entrySet()) {
            String base = e.getKey().encode() + ".";
            cfg.set(base + "uses", e.getValue().uses);
            cfg.set(base + "restockAt", e.getValue().restockAt);
        }
        try {
            cfg.save(file);
        } catch (IOException ex) {
            dirty.set(true);
            throw ex;
        }
    }

    public synchronized void load(File file) {
        entries.clear();
        if (!file.exists()) return;
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        for (String k : cfg.getKeys(false)) {
            ConfigurationSection s = cfg.getConfigurationSection(k);
            if (s == null) continue;
            try {
                entries.put(Key.decode(k), new Entry(s.getInt("uses"), s.getLong("restockAt")));
            } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException e) {
                LOGGER.warning("Skipping malformed stock entry " + k + ": " + e.getMessage());
            }
        }
    }
}
