package org.yusaki.villagertradeedit;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TradeLimitTest {

    @Test
    void parsesUses() {
        assertEquals(5, TradeLimit.parseUses("5"));
        assertEquals(0, TradeLimit.parseUses(" 0 "));
        for (String bad : List.of("", "-1", "five", "1.5", "5 1h")) {
            assertThrows(IllegalArgumentException.class, () -> TradeLimit.parseUses(bad), bad);
        }
    }

    @Test
    void parsesRestockInterval() {
        assertEquals(30_000L, TradeLimit.parseInterval("30s"));
        assertEquals(1_800_000L, TradeLimit.parseInterval("30m"));
        assertEquals(3_600_000L, TradeLimit.parseInterval(" 1H "));
        assertEquals(172_800_000L, TradeLimit.parseInterval("2d"));
        assertEquals(0L, TradeLimit.parseInterval("never"));
        for (String bad : List.of("", "5x", "0s", "1h30m", "h", "global")) {
            assertThrows(IllegalArgumentException.class, () -> TradeLimit.parseInterval(bad), bad);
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
        assertEquals("5 per 1h, each player", new TradeLimit(5, 3_600_000L, false).describe());
        assertEquals("1 total, everyone shares", new TradeLimit(1, 0L, true).describe());
        assertEquals("never", TradeLimit.describeInterval(0L));
        assertEquals("every 90m", TradeLimit.describeInterval(5_400_000L));
    }
}
