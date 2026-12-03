package vexpad.core;

import java.util.regex.Pattern;

/** Naming rules. Bot names are {@code <prefix>_<n>}; Minecraft player names are [A-Za-z0-9_] and limited in length. */
public final class PadNames {
    private static final Pattern CHARS = Pattern.compile("[A-Za-z0-9_]+");

    private PadNames() {
    }

    public static String botName(String prefix, int oneBasedIndex) {
        return prefix + "_" + oneBasedIndex;
    }

    /** Longest prefix that still fits {@code <prefix>_<n>} for n up to {@code maxBots}. */
    public static int maxPrefixLength(int nameLimit, int maxBots) {
        return nameLimit - 1 - String.valueOf(Math.max(1, maxBots)).length();
    }

    /** Pad names are always valid prefixes for any bot count up to 999. */
    public static int maxPadNameLength(int nameLimit) {
        return maxPrefixLength(nameLimit, Settings.HARD_MAX_BOTS_PER_PAD);
    }

    /** @return null if valid, otherwise why not */
    public static String validatePad(String name, int nameLimit) {
        if (name == null || name.isEmpty()) return "Pad name is empty.";
        if (!CHARS.matcher(name).matches()) return "Pad names can only use letters, digits and underscores.";
        int max = maxPadNameLength(nameLimit);
        if (name.length() > max) return "Pad names can be at most " + max + " characters.";
        return null;
    }

    /** @return null if valid, otherwise why not */
    public static String validatePrefix(String prefix, int bots, int nameLimit) {
        if (prefix == null || prefix.isEmpty()) return "Prefix is empty.";
        if (!CHARS.matcher(prefix).matches()) return "Prefixes can only use letters, digits and underscores.";
        int max = maxPrefixLength(nameLimit, bots);
        if (prefix.length() > max) {
            return "With " + bots + " bots the prefix can be at most " + max + " characters (names look like "
                    + prefix.substring(0, Math.min(prefix.length(), 3)) + "…_" + bots + ").";
        }
        return null;
    }
}
