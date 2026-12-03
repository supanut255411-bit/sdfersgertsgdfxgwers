package vexpad.core;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses and prints durations like {@code 10}, {@code 10s}, {@code 1m30s}, {@code 500ms}, {@code 20t}. */
public final class TimeArg {
    public static final long MAX_TICKS = 7L * 24 * 3600 * 20;
    private static final Pattern PART = Pattern.compile("(\\d+(?:\\.\\d+)?)(ms|t|s|m|h|d)?");

    private TimeArg() {
    }

    /**
     * A bare number means seconds. Units: ms, t (ticks), s, m, h, d; they can be chained ("1m30s").
     *
     * @return ticks (20 per second)
     * @throws IllegalArgumentException with a user-presentable message
     */
    public static long parse(String input) {
        if (input == null || input.isBlank()) throw new IllegalArgumentException("Duration is empty.");
        String t = input.trim().toLowerCase(Locale.ROOT);
        Matcher m = PART.matcher(t);
        int pos = 0;
        int parts = 0;
        double ticks = 0;
        while (pos < t.length()) {
            m.region(pos, t.length());
            if (!m.lookingAt()) throw bad(input);
            String unit = m.group(2);
            if (unit == null) {
                // a unit-less number is only valid as the whole value
                if (parts > 0 || m.end() != t.length()) throw bad(input);
                unit = "s";
            }
            ticks += Double.parseDouble(m.group(1)) * unitTicks(unit);
            pos = m.end();
            parts++;
        }
        long result = Math.round(ticks);
        if (result > MAX_TICKS) throw new IllegalArgumentException("Duration is too long (max 7 days).");
        return result;
    }

    public static String format(long ticks) {
        if (ticks <= 0) return "0s";
        if (ticks % 20 != 0) return ticks + "t";
        long sec = ticks / 20;
        StringBuilder sb = new StringBuilder();
        long h = sec / 3600, m = (sec % 3600) / 60, s = sec % 60;
        if (h > 0) sb.append(h).append('h');
        if (m > 0) sb.append(m).append('m');
        if (s > 0 || sb.length() == 0) sb.append(s).append('s');
        return sb.toString();
    }

    private static double unitTicks(String unit) {
        return switch (unit) {
            case "ms" -> 0.02;
            case "t" -> 1;
            case "s" -> 20;
            case "m" -> 20 * 60;
            case "h" -> 20 * 3600;
            case "d" -> 20 * 86400;
            default -> throw new IllegalArgumentException("Unknown unit " + unit);
        };
    }

    private static IllegalArgumentException bad(String input) {
        return new IllegalArgumentException("Can't read '" + input + "' as a duration. Try 10, 10s, 1m30s or 20t.");
    }
}
