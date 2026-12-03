package vexpad.core;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** All pads of one world, plus the message-filter snapshot derived from them. */
public final class PadRegistry {
    private final Map<String, Pad> pads = new LinkedHashMap<>();
    /** Bot names of removed pads, kept briefly so their leave messages are still filtered. lower name -> {flags, untilTick} */
    private final Map<String, long[]> retired = new HashMap<>();
    private volatile SuppressSnapshot snapshot = SuppressSnapshot.EMPTY;
    private boolean dirty;

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    public synchronized List<Pad> all() {
        return new ArrayList<>(pads.values());
    }

    public synchronized int size() {
        return pads.size();
    }

    public synchronized Pad get(String name) {
        return name == null ? null : pads.get(key(name));
    }

    /** @return null on success, otherwise why the pad can't be added */
    public synchronized String add(Pad pad) {
        if (pads.containsKey(key(pad.name))) return "A pad named '" + pad.name + "' already exists.";
        if (prefixTaken(pad.prefix, null)) return "Another pad already uses the bot prefix '" + pad.prefix + "'.";
        pads.put(key(pad.name), pad);
        touch();
        return null;
    }

    public synchronized Pad remove(String name) {
        Pad p = pads.remove(key(name));
        if (p != null) touch();
        return p;
    }

    /** @return null on success, otherwise why not */
    public synchronized String rename(Pad pad, String newName) {
        if (key(newName).equals(key(pad.name))) {
            pad.name = newName; // case-only change
            touch();
            return null;
        }
        if (pads.containsKey(key(newName))) return "A pad named '" + newName + "' already exists.";
        pads.remove(key(pad.name));
        pad.name = newName;
        pads.put(key(newName), pad);
        touch();
        return null;
    }

    public synchronized boolean prefixTaken(String prefix, Pad except) {
        for (Pad p : pads.values()) {
            if (p != except && p.prefix.equalsIgnoreCase(prefix)) return true;
        }
        return false;
    }

    /** Sum of target bots over all pads, optionally excluding one (when that pad is being resized). */
    public synchronized int totalBots(Pad except) {
        int sum = 0;
        for (Pad p : pads.values()) if (p != except) sum += p.bots;
        return sum;
    }

    /** Remember that something changed: schedules a save and rebuilds the message filter. */
    public synchronized void touch() {
        dirty = true;
        rebuild();
    }

    public synchronized boolean consumeDirty() {
        boolean d = dirty;
        dirty = false;
        return d;
    }

    /** Keep a removed pad's names in the filter for a little while. */
    public synchronized void retire(Pad pad, long untilTick) {
        int bits = bits(pad);
        if (bits == 0) return;
        for (String n : pad.allBotNames()) retired.put(key(n), new long[]{bits, untilTick});
        rebuild();
    }

    public synchronized void pruneRetired(long now) {
        if (retired.isEmpty()) return;
        if (retired.values().removeIf(v -> v[1] <= now)) rebuild();
    }

    public SuppressSnapshot snapshot() {
        return snapshot;
    }

    private static int bits(Pad p) {
        return (p.hideJoin ? SuppressSnapshot.JOIN : 0)
                | (p.hideLeave ? SuppressSnapshot.LEAVE : 0)
                | (p.hideDeath ? SuppressSnapshot.DEATH : 0);
    }

    private void rebuild() {
        Map<String, Integer> flags = new HashMap<>();
        for (Map.Entry<String, long[]> e : retired.entrySet()) flags.merge(e.getKey(), (int) e.getValue()[0], (a, b) -> a | b);
        for (Pad p : pads.values()) {
            int b = bits(p);
            if (b == 0) continue;
            for (int i = 0; i < p.bots; i++) flags.merge(key(p.botName(i)), b, (a, c) -> a | c);
        }
        snapshot = flags.isEmpty() ? SuppressSnapshot.EMPTY : new SuppressSnapshot(flags);
    }
}
