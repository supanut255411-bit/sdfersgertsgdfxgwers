package vexpad.core;

import java.util.ArrayList;
import java.util.List;

/**
 * A named spawn pad: a group of spawn spots that keeps {@link #bots} VexBot bots alive.
 * Public fields are persisted with Gson; {@code transient} fields are runtime state only.
 */
public final class Pad {
    public enum KitMode {
        /** Each spawn picks one of the pad's kits at random. */
        RANDOM,
        /** Slot i always gets kit (i mod kitCount), giving a stable squad composition. */
        ROTATE
    }

    public String name;
    /** Bot names are {@code <prefix>_<n>}. Defaults to the pad name; unchanged by rename. */
    public String prefix;
    public String dimension = "minecraft:overworld";
    public double x, y, z;
    public float yaw;
    /** Number of spawn spots laid out on a grid around (x, z). */
    public int spots = 1;
    /** Distance between neighbouring spots, in blocks. */
    public double spacing = 2.0;
    /** How many bots the pad keeps alive. */
    public int bots = 1;
    /** Ticks between a bot dying and its replacement spawning. */
    public long delayTicks = 100;
    /** VexBot team the bots join; null = no team. */
    public String team = null;
    /** Saved kit names, shared kit codes, or the token "random" (VexBot random gear). Empty = no kit. */
    public List<String> kits = new ArrayList<>();
    public KitMode kitMode = KitMode.RANDOM;
    public boolean enabled = true;
    public boolean hideJoin = true;
    public boolean hideLeave = true;
    public boolean hideDeath = false;
    /** Remove bots that are dead but still online so the slot can respawn on schedule. */
    public boolean removeDead = true;

    public transient List<Slot> slots = new ArrayList<>();
    public transient String lastError;

    public List<Slot> slots() {
        if (slots == null) slots = new ArrayList<>();
        return slots;
    }

    /** Bot name for a zero-based slot index. */
    public String botName(int slotIndex) {
        return PadNames.botName(prefix, slotIndex + 1);
    }

    /** All bot names this pad may own right now. */
    public List<String> allBotNames() {
        List<String> out = new ArrayList<>(bots);
        for (int i = 0; i < bots; i++) out.add(botName(i));
        return out;
    }

    /**
     * Repairs a pad loaded from disk (hand-edited or from an older version).
     *
     * @return null if the pad is usable, otherwise why it must be dropped
     */
    public String sanitize(Settings cfg) {
        String bad = PadNames.validatePad(name, cfg.botNameLimit);
        if (bad != null) return bad;
        bots = Math.max(1, Math.min(bots, Math.min(cfg.maxBotsPerPad, Settings.HARD_MAX_BOTS_PER_PAD)));
        spots = Math.max(1, Math.min(spots, cfg.maxSpotsPerPad));
        if (!(spacing >= 0.5 && spacing <= 64)) spacing = cfg.defaultSpacing;
        delayTicks = Math.max(0, Math.min(delayTicks, TimeArg.MAX_TICKS));
        if (prefix == null || prefix.isEmpty()) prefix = name;
        bad = PadNames.validatePrefix(prefix, bots, cfg.botNameLimit);
        if (bad != null) return "prefix '" + prefix + "': " + bad;
        if (dimension == null || dimension.isBlank()) dimension = "minecraft:overworld";
        if (kitMode == null) kitMode = KitMode.RANDOM;
        if (kits == null) kits = new ArrayList<>();
        kits.removeIf(k -> k == null || k.isBlank());
        if (team != null && team.isBlank()) team = null;
        return null;
    }
}
