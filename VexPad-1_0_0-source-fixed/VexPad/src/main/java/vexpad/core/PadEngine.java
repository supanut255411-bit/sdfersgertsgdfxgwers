package vexpad.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import vexpad.core.BotBackend.Obs;
import vexpad.core.Slot.State;

/**
 * Keeps every pad topped up. Each evaluation does two passes:
 * <ol>
 *   <li><b>observe</b> - ask the backend what each slot's bot is doing and advance the slot's state machine
 *       (this is how kills, leaves and respawns are noticed, and how the respawn delay is started);</li>
 *   <li><b>spawn</b> - start replacements for EMPTY slots whose delay has elapsed, limited by a per-cycle budget
 *       and by how many joins VexBot already has in flight.</li>
 * </ol>
 * State is derived from what actually exists, never from "events", so a missed death event, a restart,
 * or a manually spawned bot can't desync a pad. It is also safe to run at any tick interval.
 */
public final class PadEngine {
    public interface Log {
        void info(String message);

        void warn(String message);
    }

    public record Summary(int active, int spawning, int dead, int empty, int waiting) {
    }

    private final Settings cfg;
    private final BotBackend backend;
    private final Log log;
    private final Random rng;
    private final Set<String> warnedBlocked = new HashSet<>();
    private long runAfter = 0;
    private long lastRun = Long.MIN_VALUE / 2;
    private int rotate = 0;

    public PadEngine(Settings cfg, BotBackend backend, Log log, Random rng) {
        this.cfg = cfg;
        this.backend = backend;
        this.log = log;
        this.rng = rng;
    }

    /** Call once when the server has started; pads begin running after the configured startup delay. */
    public void begin(long now) {
        runAfter = now + cfg.startupDelayTicks;
    }

    public void tick(long now, PadRegistry registry) {
        if (now < runAfter || now - lastRun < cfg.checkIntervalTicks) return;
        lastRun = now;

        registry.pruneRetired(now);
        List<Pad> pads = registry.all();
        int n = pads.size();
        if (n == 0) return;

        // pass 1: observe + advance every slot
        for (Pad pad : pads) {
            syncSlots(pad, now);
            for (Slot s : pad.slots()) advance(pad, s, now);
        }

        // pass 2: spawn replacements, round-robin across pads so a big pad can't starve the others
        int budget = cfg.maxSpawnsPerCycle;
        int pending = backend.pendingSpawns();
        int start = Math.floorMod(rotate++, n);
        for (int k = 0; k < n && budget > 0; k++) {
            Pad pad = pads.get((start + k) % n);
            if (!pad.enabled) continue;
            for (Slot s : pad.slots()) {
                if (budget <= 0 || pending >= cfg.maxPendingSpawns) {
                    budget = 0;
                    break;
                }
                if (s.state != State.EMPTY || now < s.readyAt || s.lastObs != Obs.ABSENT) continue;
                if (trySpawn(pad, s, now)) {
                    budget--;
                    pending++;
                }
            }
        }
    }

    // ---------------------------------------------------------------- commands' entry points

    /** Despawn every bot this pad owns and forget its slots (used before removing or re-prefixing a pad). */
    public void reset(Pad pad) {
        List<String> names = new ArrayList<>();
        for (Slot s : pad.slots()) {
            String name = pad.botName(s.index);
            names.add(name);
            if (s.state != State.EMPTY) backend.despawn(name);
        }
        if (pad.team != null && !names.isEmpty()) backend.setTeam(names, null);
        pad.slots().clear();
    }

    /** Despawn all of the pad's bots now. They come back after the pad's delay (unless the pad is disabled). */
    public int killAll(Pad pad, long now) {
        int killed = 0;
        for (Slot s : pad.slots()) {
            if (s.state == State.EMPTY) continue;
            backend.despawn(pad.botName(s.index));
            s.state = State.EMPTY;
            s.readyAt = now + pad.delayTicks;
            s.failures = 0;
            s.lastObs = Obs.ABSENT;
            killed++;
        }
        return killed;
    }

    /** Make every waiting slot eligible to spawn immediately. */
    public void refill(Pad pad, long now) {
        for (Slot s : pad.slots()) {
            if (s.state == State.EMPTY) {
                s.readyAt = now;
                s.failures = 0;
            }
        }
    }

    /** Move all of the pad's current bots into the pad's (possibly new) team, or out of any team. */
    public void applyTeam(Pad pad) {
        List<String> names = new ArrayList<>();
        for (Slot s : pad.slots()) names.add(pad.botName(s.index));
        if (!names.isEmpty()) backend.setTeam(names, pad.team);
    }

    public Summary summary(Pad pad, long now) {
        int a = 0, sp = 0, d = 0, e = 0, w = 0;
        for (Slot s : pad.slots()) {
            switch (s.state) {
                case ACTIVE -> a++;
                case SPAWNING -> sp++;
                case DEAD -> d++;
                case EMPTY -> {
                    e++;
                    if (s.readyAt > now) w++;
                }
            }
        }
        return new Summary(a, sp, d, e, w);
    }

    // ---------------------------------------------------------------- internals

    private void syncSlots(Pad pad, long now) {
        List<Slot> slots = pad.slots();
        while (slots.size() < pad.bots) slots.add(new Slot(slots.size(), now));
        while (slots.size() > pad.bots) {
            Slot gone = slots.remove(slots.size() - 1);
            String name = pad.botName(gone.index);
            if (gone.state != State.EMPTY) backend.despawn(name);
            if (pad.team != null) backend.setTeam(List.of(name), null);
        }
    }

    private void advance(Pad pad, Slot s, long now) {
        String name = pad.botName(s.index);
        Obs obs = backend.observe(name);
        s.lastObs = obs;

        if (obs == Obs.BLOCKED) {
            if (warnedBlocked.add(name)) {
                log.warn("Pad '" + pad.name + "': a non-bot player is using the name " + name
                        + ", so that slot can't spawn until they leave.");
            }
        } else if (!warnedBlocked.isEmpty()) {
            warnedBlocked.remove(name);
        }

        switch (s.state) {
            case EMPTY -> {
                // adopt bots that already exist (server restart, VexBot restored them, manual spawn)
                if (obs == Obs.ALIVE) enter(s, State.ACTIVE, now);
                else if (obs == Obs.DEAD) enter(s, State.DEAD, now);
                else if (obs == Obs.JOINING) enter(s, State.SPAWNING, now);
            }
            case SPAWNING -> {
                if (obs == Obs.ALIVE) {
                    enter(s, State.ACTIVE, now);
                    s.failures = 0;
                } else if (obs == Obs.DEAD) {
                    enter(s, State.DEAD, now);
                } else {
                    // ABSENT = still queued inside VexBot; JOINING = being created. A join that is stuck for
                    // 3x the timeout is abandoned too, otherwise one wedged join could block its slot forever.
                    long limit = obs == Obs.JOINING ? 3L * cfg.spawnTimeoutTicks : cfg.spawnTimeoutTicks;
                    if (now - s.since > limit) {
                        fail(pad, s, now, "the bot never came online within " + TimeArg.format(limit) + " of the spawn", true);
                    }
                }
            }
            case ACTIVE -> {
                if (obs == Obs.ABSENT || obs == Obs.BLOCKED) {
                    // died and left (or was removed): start the respawn delay now
                    s.state = State.EMPTY;
                    s.readyAt = now + pad.delayTicks;
                    s.since = now;
                } else if (obs == Obs.DEAD) {
                    enter(s, State.DEAD, now);
                }
            }
            case DEAD -> {
                if (obs == Obs.ALIVE) {
                    enter(s, State.ACTIVE, now);
                } else if (obs == Obs.ABSENT || obs == Obs.BLOCKED) {
                    s.state = State.EMPTY;
                    s.readyAt = s.since + pad.delayTicks; // delay is measured from the moment of death
                    s.despawnSent = -1;
                } else if (obs == Obs.DEAD && pad.removeDead && now - s.since >= cfg.deadGraceTicks
                        && (s.despawnSent < 0 || now - s.despawnSent >= 100)) {
                    backend.despawn(name);
                    s.despawnSent = now;
                }
            }
        }
    }

    private static void enter(Slot s, State state, long now) {
        s.state = state;
        s.since = now;
        s.despawnSent = -1;
    }

    /**
     * @param cleanup ask VexBot to drop whatever half-created bot holds the name (used for timeouts, so a wedged
     *                join doesn't get re-adopted forever)
     */
    private void fail(Pad pad, Slot s, long now, String why, boolean cleanup) {
        if (cleanup) backend.despawn(pad.botName(s.index));
        s.state = State.EMPTY;
        s.failures++;
        s.readyAt = now + backoff(s.failures);
        pad.lastError = why;
        if (s.failures == 1 || s.failures % 10 == 0) {
            log.warn("Pad '" + pad.name + "' slot " + (s.index + 1) + ": " + why + " (attempt " + s.failures + ", retrying in "
                    + TimeArg.format(backoff(s.failures)) + ")");
        }
    }

    private long backoff(int failures) {
        return Math.min((long) cfg.failureBackoffTicks * Math.max(1, failures), 6000L);
    }

    private boolean trySpawn(Pad pad, Slot s, long now) {
        double[] off = SpawnLayout.offset(pad.spots, pad.spacing, s.index);
        BotBackend.SpawnRequest req = new BotBackend.SpawnRequest(
                pad.botName(s.index), pad.dimension, pad.x + off[0], pad.y, pad.z + off[1], pad.yaw,
                pad.team, pickKit(pad, s));
        String err;
        try {
            err = backend.spawn(req);
        } catch (RuntimeException ex) {
            err = ex.getClass().getSimpleName() + (ex.getMessage() == null ? "" : ": " + ex.getMessage());
        }
        if (err == null) {
            enter(s, State.SPAWNING, now);
            pad.lastError = null;
            return true;
        }
        fail(pad, s, now, err, false);
        return false;
    }

    private String pickKit(Pad pad, Slot s) {
        List<String> kits = pad.kits;
        if (kits == null || kits.isEmpty()) return null;
        if (pad.kitMode == Pad.KitMode.ROTATE) return kits.get(s.index % kits.size());
        return kits.get(rng.nextInt(kits.size()));
    }
}
