package vexpad.core;

import java.util.Map;

/**
 * Immutable lookup used by the chat mixin to decide whether a broadcast should be dropped.
 * It maps lower-cased bot names to a bit set of {@link #JOIN}/{@link #LEAVE}/{@link #DEATH}.
 */
public final class SuppressSnapshot {
    public static final int JOIN = 1, LEAVE = 2, DEATH = 4;
    public static final SuppressSnapshot EMPTY = new SuppressSnapshot(Map.of());

    private final Map<String, Integer> flags;

    public SuppressSnapshot(Map<String, Integer> flagsByLowerName) {
        this.flags = Map.copyOf(flagsByLowerName);
    }

    public boolean isEmpty() {
        return flags.isEmpty();
    }

    /**
     * @param translationKey key of the broadcast component, e.g. multiplayer.player.joined
     * @param firstArgText   its first argument rendered as text (the player's display name), may be null
     */
    public boolean suppress(String translationKey, String firstArgText) {
        if (flags.isEmpty() || translationKey == null || firstArgText == null) return false;
        int wanted;
        if (translationKey.equals("multiplayer.player.joined") || translationKey.equals("multiplayer.player.joined.renamed")) {
            wanted = JOIN;
        } else if (translationKey.equals("multiplayer.player.left")) {
            wanted = LEAVE;
        } else if (translationKey.startsWith("death.")) {
            wanted = DEATH;
        } else {
            return false;
        }
        return containsFlaggedName(firstArgText, wanted);
    }

    /**
     * Display names can carry team prefixes/suffixes ("[Red] Arena_3"), so split the text into
     * name-shaped tokens and look each one up exactly. This avoids substring false positives
     * (Arena_1 vs Arena_10).
     */
    private boolean containsFlaggedName(String text, int wanted) {
        int len = text.length();
        int i = 0;
        while (i < len) {
            while (i < len && !isNameChar(text.charAt(i))) i++;
            int start = i;
            while (i < len && isNameChar(text.charAt(i))) i++;
            if (i > start) {
                Integer f = flags.get(text.substring(start, i).toLowerCase(java.util.Locale.ROOT));
                if (f != null && (f & wanted) != 0) return true;
            }
        }
        return false;
    }

    private static boolean isNameChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_';
    }
}
