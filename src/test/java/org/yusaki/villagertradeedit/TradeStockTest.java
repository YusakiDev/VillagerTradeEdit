package org.yusaki.villagertradeedit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class TradeStockTest {

    private static final long HOUR = 3_600_000L;
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final TradeStock stock = new TradeStock(now::get);
    private final UUID villager = UUID.randomUUID();
    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @Test
    void soldOutOnceLimitIsReached() {
        TradeLimit limit = new TradeLimit(2, HOUR, false);
        assertTrue(stock.tryPurchase(villager, 0, alice, limit));
        assertTrue(stock.tryPurchase(villager, 0, alice, limit));
        assertFalse(stock.tryPurchase(villager, 0, alice, limit));
        assertEquals(2, stock.used(villager, 0, alice, limit));
    }

    @Test
    void restocksExactlyOneIntervalAfterFirstPurchase() {
        TradeLimit limit = new TradeLimit(1, HOUR, false);
        now.addAndGet(5 * HOUR); // idle time before the first purchase must not count
        long firstPurchase = now.get();
        assertTrue(stock.tryPurchase(villager, 0, alice, limit));

        now.set(firstPurchase + HOUR - 1);
        assertFalse(stock.tryPurchase(villager, 0, alice, limit));
        assertEquals(1, stock.used(villager, 0, alice, limit));

        now.set(firstPurchase + HOUR);
        assertEquals(0, stock.used(villager, 0, alice, limit));
        assertTrue(stock.tryPurchase(villager, 0, alice, limit));
    }

    @Test
    void globalStockIsSharedAndLocalIsNot() {
        TradeLimit local = new TradeLimit(1, HOUR, false);
        assertTrue(stock.tryPurchase(villager, 0, alice, local));
        assertTrue(stock.tryPurchase(villager, 0, bob, local));

        TradeLimit global = new TradeLimit(1, HOUR, true);
        assertTrue(stock.tryPurchase(villager, 1, alice, global));
        assertFalse(stock.tryPurchase(villager, 1, bob, global));
        assertEquals(1, stock.used(villager, 1, bob, global));
    }

    @Test
    void tradesAndVillagersAreCountedSeparately() {
        TradeLimit limit = new TradeLimit(1, HOUR, false);
        assertTrue(stock.tryPurchase(villager, 0, alice, limit));
        assertTrue(stock.tryPurchase(villager, 1, alice, limit));
        assertTrue(stock.tryPurchase(UUID.randomUUID(), 0, alice, limit));
    }

    @Test
    void lifetimeLimitNeverRestocks() {
        TradeLimit limit = new TradeLimit(1, 0L, false);
        assertTrue(stock.tryPurchase(villager, 0, alice, limit));
        now.addAndGet(10_000 * HOUR);
        assertFalse(stock.tryPurchase(villager, 0, alice, limit));
    }

    @Test
    void reportsWhenAWindowRestocks() {
        TradeLimit hourly = new TradeLimit(2, HOUR, false);
        assertEquals(0L, stock.restockAt(villager, 0, alice, hourly)); // nothing bought yet

        long firstPurchase = now.get();
        stock.tryPurchase(villager, 0, alice, hourly);
        now.addAndGet(HOUR / 2);
        stock.tryPurchase(villager, 0, alice, hourly);
        assertEquals(firstPurchase + HOUR, stock.restockAt(villager, 0, alice, hourly));

        now.set(firstPurchase + HOUR);
        assertEquals(0L, stock.restockAt(villager, 0, alice, hourly));

        TradeLimit lifetime = new TradeLimit(1, 0L, true);
        stock.tryPurchase(villager, 1, bob, lifetime);
        assertEquals(0L, stock.restockAt(villager, 1, alice, lifetime));
    }

    @Test
    void clearingAVillagerResetsOnlyItsCounters() {
        TradeLimit limit = new TradeLimit(1, 0L, true);
        UUID other = UUID.randomUUID();
        stock.tryPurchase(villager, 0, alice, limit);
        stock.tryPurchase(other, 0, alice, limit);

        stock.clearVillager(villager);

        assertEquals(0, stock.used(villager, 0, alice, limit));
        assertEquals(1, stock.used(other, 0, alice, limit));
    }

    @Test
    void survivesSaveAndLoadAndDropsRestockedEntries(@TempDir File dir) throws Exception {
        TradeLimit hourly = new TradeLimit(3, HOUR, false);
        TradeLimit lifetime = new TradeLimit(3, 0L, true);
        stock.tryPurchase(villager, 0, alice, hourly);
        stock.tryPurchase(villager, 0, alice, hourly);
        stock.tryPurchase(villager, 1, bob, lifetime);
        now.addAndGet(HOUR / 2);
        stock.tryPurchase(villager, 2, alice, hourly);

        now.addAndGet(HOUR / 2); // trade 0's window has restocked; trade 2's has not
        File file = new File(dir, "stock.yml");
        stock.save(file);

        TradeStock loaded = new TradeStock(now::get);
        loaded.load(file);
        assertEquals(0, loaded.used(villager, 0, alice, hourly));
        assertEquals(1, loaded.used(villager, 1, alice, lifetime));
        assertEquals(1, loaded.used(villager, 2, alice, hourly));
        assertEquals(2, loaded.size());
    }
}
