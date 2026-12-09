package org.yusaki.villagertradeedit;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How often one trade may be used: {@code limit} uses per {@code intervalMillis} (0 = never restocks),
 * counted for everyone together when {@code global}, otherwise per player.
 */
public record TradeLimit(int limit, long intervalMillis, boolean global) {

    private static final Pattern DURATION = Pattern.compile("(\\d+)([smhd])");
    private static final long[] UNIT_MILLIS = {86_400_000L, 3_600_000L, 60_000L, 1_000L};
    private static final String UNITS = "dhms";

    /** Uses typed in the limit menu; 0 clears the limit. */
    public static int parseUses(String input) {
        String s = input.trim();
        int uses;
        try {
            uses = Integer.parseInt(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("'" + s + "' isn't a whole number");
        }
        if (uses < 0) throw new IllegalArgumentException("Uses can't be negative");
        return uses;
    }

    /** Restock interval typed in the limit menu, such as {@code 30m} or {@code 2d}; 0 for {@code never}. */
    public static long parseInterval(String input) {
        String s = input.trim().toLowerCase(Locale.ROOT);
        if (s.equals("never")) return 0L;
        Matcher m = DURATION.matcher(s);
        if (!m.matches()) throw new IllegalArgumentException("Use a number followed by s, m, h or d, like 30m");
        long interval = Long.parseLong(m.group(1)) * UNIT_MILLIS[UNITS.indexOf(m.group(2))];
        if (interval < 1_000L) throw new IllegalArgumentException("Restock must be at least 1s");
        return interval;
    }

    public String describe() {
        String per = intervalMillis == 0 ? " total" : " per " + formatDuration(intervalMillis);
        return limit + per + ", " + (global ? "everyone shares" : "each player");
    }

    public static String describeInterval(long millis) {
        return millis == 0 ? "never" : "every " + formatDuration(millis);
    }

    /** Time left as its two largest units, rounded up to the second: {@code 4m 12s}, {@code 1d 3h}. */
    public static String formatCountdown(long millis) {
        long seconds = Math.max(1, (millis + 999) / 1000);
        long[] unitSeconds = {86_400, 3_600, 60, 1};
        StringBuilder out = new StringBuilder();
        int shown = 0;
        for (int i = 0; i < unitSeconds.length && shown < 2; i++) {
            long n = seconds / unitSeconds[i];
            if (n == 0 && shown == 0) continue;
            seconds %= unitSeconds[i];
            if (n > 0) {
                if (!out.isEmpty()) out.append(' ');
                out.append(n).append(UNITS.charAt(i));
            }
            shown++;
        }
        return out.toString();
    }

    private static String formatDuration(long millis) {
        for (int i = 0; i < UNIT_MILLIS.length; i++) {
            if (millis % UNIT_MILLIS[i] == 0) return millis / UNIT_MILLIS[i] + String.valueOf(UNITS.charAt(i));
        }
        return millis + "ms";
    }

    /** One entry per trade index; {@code -} marks a trade without a limit. */
    public static String encode(List<TradeLimit> limits) {
        List<String> parts = new ArrayList<>(limits.size());
        for (TradeLimit l : limits) {
            parts.add(l == null ? "-" : l.limit + "," + l.intervalMillis + "," + (l.global ? "G" : "L"));
        }
        return String.join(";", parts);
    }

    public static List<TradeLimit> decode(String data) {
        List<TradeLimit> limits = new ArrayList<>();
        if (data == null || data.isEmpty()) return limits;
        for (String part : data.split(";", -1)) {
            if (part.equals("-")) {
                limits.add(null);
                continue;
            }
            String[] f = part.split(",");
            limits.add(new TradeLimit(Integer.parseInt(f[0]), Long.parseLong(f[1]), f[2].equals("G")));
        }
        return limits;
    }
}
