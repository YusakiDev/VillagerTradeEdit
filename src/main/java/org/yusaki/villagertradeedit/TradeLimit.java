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

    /** Parses editor input such as {@code 5 1h local}; returns null for {@code off}. */
    public static TradeLimit parse(String input) {
        String[] tokens = input.trim().toLowerCase(Locale.ROOT).split("\\s+");
        if (tokens.length == 1 && tokens[0].equals("off")) return null;

        int limit;
        try {
            limit = Integer.parseInt(tokens[0]);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("limit must be a number: " + tokens[0]);
        }
        if (limit < 1) throw new IllegalArgumentException("limit must be at least 1");

        Long interval = null;
        Boolean global = null;
        for (int i = 1; i < tokens.length; i++) {
            String token = tokens[i];
            Matcher m = DURATION.matcher(token);
            if (m.matches() && interval == null) {
                interval = Long.parseLong(m.group(1)) * UNIT_MILLIS[UNITS.indexOf(m.group(2))];
                if (interval < 1_000L) throw new IllegalArgumentException("interval must be at least 1s");
            } else if ((token.equals("local") || token.equals("global")) && global == null) {
                global = token.equals("global");
            } else {
                throw new IllegalArgumentException("unexpected: " + token);
            }
        }
        return new TradeLimit(limit, interval == null ? 0L : interval, global != null && global);
    }

    public String describe() {
        String per = intervalMillis == 0 ? " total" : " per " + formatDuration(intervalMillis);
        return limit + per + ", " + (global ? "global" : "local");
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
