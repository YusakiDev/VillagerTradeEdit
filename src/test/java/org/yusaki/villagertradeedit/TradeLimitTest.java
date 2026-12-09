package org.yusaki.villagertradeedit;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TradeLimitTest {

    @Test
    void parsesLimitIntervalAndScope() {
        assertEquals(new TradeLimit(5, 3_600_000L, false), TradeLimit.parse("5 1h local"));
        assertEquals(new TradeLimit(3, 1_800_000L, true), TradeLimit.parse("3 30m global"));
        assertEquals(new TradeLimit(2, 86_400_000L, true), TradeLimit.parse("2 global 1d"));
    }

    @Test
    void defaultsToLocalLifetimeLimit() {
        assertEquals(new TradeLimit(5, 0L, false), TradeLimit.parse("5"));
        assertEquals(new TradeLimit(5, 10_000L, false), TradeLimit.parse("5 10s"));
    }

    @Test
    void offClearsTheLimit() {
        assertNull(TradeLimit.parse("off"));
        assertNull(TradeLimit.parse(" OFF "));
    }

    @Test
    void rejectsBadInput() {
        for (String bad : List.of("", "0", "-1 1h", "five", "5 1x", "5 0s", "5 1h local global", "5 1h 2h")) {
            assertThrows(IllegalArgumentException.class, () -> TradeLimit.parse(bad), bad);
        }
    }

    @Test
    void encodesAlignedListWithGaps() {
        List<TradeLimit> limits = Arrays.asList(new TradeLimit(5, 3_600_000L, false), null, new TradeLimit(1, 0L, true));
        assertEquals(limits, TradeLimit.decode(TradeLimit.encode(limits)));
        assertTrue(TradeLimit.decode(null).isEmpty());
    }

    @Test
    void describesForTheEditor() {
        assertEquals("5 per 1h, local", new TradeLimit(5, 3_600_000L, false).describe());
        assertEquals("1 total, global", new TradeLimit(1, 0L, true).describe());
        assertEquals("3 per 90m, local", new TradeLimit(3, 5_400_000L, false).describe());
    }
}
