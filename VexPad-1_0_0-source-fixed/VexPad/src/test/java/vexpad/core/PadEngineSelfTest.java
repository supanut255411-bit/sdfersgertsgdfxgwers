package vexpad.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import vexpad.core.BotBackend.Obs;
import vexpad.core.Slot.State;

/**
 * Dependency-free test of everything in vexpad.core. Run with scripts/selftest.sh or `gradle selfTest`.
 * Exit code is non-zero if any check fails.
 */
public final class PadEngineSelfTest {
    private static int checks = 0;
    private static final List<String> failures = new ArrayList<>();

    private static void check(boolean ok, String what) {
        checks++;
        if (!ok) {
            failures.add(what);
            System.out.println("  FAIL: " + what);
        }
    }

    // ------------------------------------------------------------------ fake VexBot

    static final class FakeBackend implements BotBackend {
        enum S {QUEUED, JOINING, ALIVE, DEAD}

        static final class Bot {
            S s;
            long visibleAt, aliveAt;
        }

        record Spawn(long tick, SpawnRequest req) {
        }

        final Map<String, Bot> bots = new HashMap<>();
        final Set<String> humans = new HashSet<>();
        final List<Spawn> spawns = new ArrayList<>();
        final Map<String, String> teams = new HashMap<>();
        final List<String> despawned = new ArrayList<>();
        int queueDelay = 5, joinDelay = 20;
        boolean reject, neverJoin;
        String rejectReason = "VexBot said no";
        long now;
        int doubleSpawnViolations = 0;

        void advance(long t) {
            now = t;
            for (Bot b : bots.values()) {
                if (b.s == S.QUEUED && t >= b.visibleAt) b.s = S.JOINING;
                if (b.s == S.JOINING && !neverJoin && t >= b.aliveAt) b.s = S.ALIVE;
            }
        }

        public Obs observe(String n) {
            if (humans.contains(n)) return Obs.BLOCKED;
            Bot b = bots.get(n);
            if (b == null) return Obs.ABSENT;
            return switch (b.s) {
                case QUEUED -> Obs.ABSENT; // accepted but not created yet, like a queued VexBot placement
                case JOINING -> Obs.JOINING;
                case ALIVE -> Obs.ALIVE;
                case DEAD -> Obs.DEAD;
            };
        }

        public int pendingSpawns() {
            int c = 0;
            for (Bot b : bots.values()) if (b.s == S.QUEUED || b.s == S.JOINING) c++;
            return c;
        }

        public String spawn(SpawnRequest r) {
            if (reject) return rejectReason;
            if (bots.containsKey(r.name())) doubleSpawnViolations++;
            Bot b = new Bot();
            b.s = S.QUEUED;
            b.visibleAt = now + queueDelay;
            b.aliveAt = now + queueDelay + joinDelay;
            bots.put(r.name(), b);
            spawns.add(new Spawn(now, r));
            if (r.team() != null) teams.put(r.name(), r.team());
            return null;
        }

        public void despawn(String n) {
            bots.remove(n);
            despawned.add(n);
        }

        public void setTeam(Collection<String> names, String team) {
            for (String n : names) {
                if (team == null) teams.remove(n);
                else teams.put(n, team);
            }
        }

        // test helpers
        void kill(String n, boolean leave) {
            Bot b = bots.get(n);
            if (b == null) return;
            if (leave) bots.remove(n);
            else b.s = S.DEAD;
        }

        int count(String prefix, S s) {
            int c = 0;
            for (Map.Entry<String, Bot> e : bots.entrySet()) if (e.getKey().startsWith(prefix + "_") && e.getValue().s == s) c++;
            return c;
        }

        long lastSpawnTick(String name) {
            long t = -1;
            for (Spawn sp : spawns) if (sp.req().name().equals(name)) t = sp.tick();
            return t;
        }

        int spawnCount(String name) {
            int c = 0;
            for (Spawn sp : spawns) if (sp.req().name().equals(name)) c++;
            return c;
        }
    }

    static final class Rig {
        final Settings cfg = new Settings();
        final FakeBackend be = new FakeBackend();
        final PadRegistry reg = new PadRegistry();
        final PadEngine engine;
        final List<String> warnings = new ArrayList<>();
        long t = 0;
        int maxPendingSeen = 0;

        Rig() {
            cfg.startupDelayTicks = 0;
            engine = new PadEngine(cfg, be, new PadEngine.Log() {
                public void info(String m) {
                }

                public void warn(String m) {
                    warnings.add(m);
                }
            }, new Random(42));
            engine.begin(0);
        }

        Pad pad(String name, int bots, long delay) {
            Pad p = new Pad();
            p.name = name;
            p.prefix = name;
            p.bots = bots;
            p.delayTicks = delay;
            p.y = 64;
            check(reg.add(p) == null, "register pad " + name);
            return p;
        }

        void run(long ticks) {
            long end = t + ticks;
            for (; t < end; t++) {
                be.advance(t);
                engine.tick(t, reg);
                maxPendingSeen = Math.max(maxPendingSeen, be.pendingSpawns());
            }
        }
    }

    // ------------------------------------------------------------------ tests

    static void timeArg() {
        System.out.println("TimeArg");
        check(TimeArg.parse("10") == 200, "bare number = seconds");
        check(TimeArg.parse("10s") == 200, "10s");
        check(TimeArg.parse("1m30s") == 1800, "1m30s");
        check(TimeArg.parse("20t") == 20, "20t");
        check(TimeArg.parse("500ms") == 10, "500ms");
        check(TimeArg.parse("1.5s") == 30, "1.5s");
        check(TimeArg.parse("0") == 0, "0");
        check(TimeArg.parse(" 2H ") == 144000, "2H trimmed + case-insensitive");
        for (String bad : new String[]{"", "abc", "10x", "1m30", "s10", "-5", "1..2s", "99d"}) {
            boolean threw = false;
            try {
                TimeArg.parse(bad);
            } catch (IllegalArgumentException e) {
                threw = true;
            }
            check(threw, "rejects '" + bad + "'");
        }
        check(TimeArg.format(100).equals("5s"), "format 100 -> 5s");
        check(TimeArg.format(1800).equals("1m30s"), "format 1800 -> 1m30s");
        check(TimeArg.format(25).equals("25t"), "format 25 -> 25t");
        check(TimeArg.format(0).equals("0s"), "format 0 -> 0s");
        check(TimeArg.format(72000).equals("1h"), "format 72000 -> 1h");
        for (long v : new long[]{0, 1, 20, 100, 1234, 36000, 72020}) {
            check(TimeArg.parse(TimeArg.format(v)) == v, "round trip " + v);
        }
    }

    static void names() {
        System.out.println("PadNames");
        check(PadNames.maxPadNameLength(16) == 12, "pad names up to 12 chars for a 16-char limit");
        check(PadNames.validatePad("Arena", 16) == null, "Arena ok");
        check(PadNames.validatePad("Arena_2", 16) == null, "underscore ok");
        check(PadNames.validatePad("TwelveChars1", 16) == null, "12 chars ok");
        check(PadNames.validatePad("ThirteenChars", 16) != null, "13 chars rejected");
        check(PadNames.validatePad("Bad Name", 16) != null, "space rejected");
        check(PadNames.validatePad("Bad-Name", 16) != null, "dash rejected");
        check(PadNames.validatePad("", 16) != null, "empty rejected");
        check(PadNames.validatePrefix("ABCDEFGHIJKLM", 9, 16) == null, "13-char prefix fits 1-digit bot counts");
        check(PadNames.validatePrefix("ABCDEFGHIJKLM", 100, 16) != null, "13-char prefix too long for 100 bots");
        check(PadNames.botName("Arena", 7).equals("Arena_7"), "bot name");
        // every possible bot name fits the limit
        Pad p = new Pad();
        p.prefix = "TwelveChars1";
        check(PadNames.botName(p.prefix, 999).length() <= 16, "worst-case bot name <= 16 chars");
    }

    static void layout() {
        System.out.println("SpawnLayout");
        double[] c = SpawnLayout.offset(1, 2.0, 0);
        check(c[0] == 0 && c[1] == 0, "single spot is the origin");
        // 4 spots -> 2x2 grid centred on origin
        double sx = 0, sz = 0;
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 4; i++) {
            double[] o = SpawnLayout.offset(4, 2.0, i);
            sx += o[0];
            sz += o[1];
            seen.add(o[0] + "," + o[1]);
        }
        check(Math.abs(sx) < 1e-9 && Math.abs(sz) < 1e-9, "grid is centred");
        check(seen.size() == 4, "4 distinct spots");
        double minD = 1e9;
        for (int i = 0; i < 4; i++)
            for (int j = i + 1; j < 4; j++) {
                double[] a = SpawnLayout.offset(4, 2.0, i), b = SpawnLayout.offset(4, 2.0, j);
                minD = Math.min(minD, Math.hypot(a[0] - b[0], a[1] - b[1]));
            }
        check(Math.abs(minD - 2.0) < 1e-9, "neighbouring spots are `spacing` apart");
        // 100 bots on one spot never overlap
        double min = 1e9;
        for (int i = 0; i < 100; i++)
            for (int j = i + 1; j < 100; j++) {
                double[] a = SpawnLayout.offset(1, 2.0, i), b = SpawnLayout.offset(1, 2.0, j);
                min = Math.min(min, Math.hypot(a[0] - b[0], a[1] - b[1]));
            }
        check(min >= 0.6, "100 stacked bots keep >= 0.6 blocks apart (min=" + String.format("%.2f", min) + ")");
        // non-square counts still produce distinct spots
        Set<String> s7 = new HashSet<>();
        for (int i = 0; i < 7; i++) {
            double[] o = SpawnLayout.offset(7, 3.0, i);
            s7.add(o[0] + "," + o[1]);
        }
        check(s7.size() == 7, "7 spots are all distinct");
    }

    static void suppress() {
        System.out.println("Message filter");
        PadRegistry reg = new PadRegistry();
        Pad a = new Pad();
        a.name = "Arena";
        a.prefix = "Arena";
        a.bots = 12;
        a.hideJoin = true;
        a.hideLeave = false;
        a.hideDeath = true;
        check(reg.add(a) == null, "add pad");
        Pad b = new Pad();
        b.name = "Quiet";
        b.prefix = "Quiet";
        b.bots = 2;
        b.hideJoin = false;
        b.hideLeave = false;
        b.hideDeath = false;
        check(reg.add(b) == null, "add pad");
        SuppressSnapshot s = reg.snapshot();
        check(s.suppress("multiplayer.player.joined", "Arena_3"), "hides join of pad bot");
        check(s.suppress("multiplayer.player.joined.renamed", "arena_3"), "hides renamed-join, case-insensitive");
        check(!s.suppress("multiplayer.player.left", "Arena_3"), "leave not hidden when hideLeave=false");
        check(s.suppress("death.attack.player", "Arena_12"), "hides death of pad bot (arg0 = victim)");
        check(!s.suppress("multiplayer.player.joined", "Arena_13"), "bot beyond pad size not hidden");
        check(!s.suppress("multiplayer.player.joined", "Arena_1x"), "similar name not hidden");
        check(!s.suppress("multiplayer.player.joined", "Steve"), "real player not hidden");
        check(!s.suppress("multiplayer.player.joined", "Quiet_1"), "pad with all options off not hidden");
        check(!s.suppress("chat.type.text", "Arena_3"), "unrelated messages untouched");
        check(s.suppress("multiplayer.player.joined", "[Red] Arena_3 [Team]"), "team prefix/suffix around the name");
        // Arena_1 must not match inside Arena_10 and vice-versa
        check(s.suppress("multiplayer.player.joined", "Arena_10"), "Arena_10 is hidden (exact token)");
        check(!s.suppress("multiplayer.player.joined", "Arena_100"), "Arena_100 is not a pad bot (only 12)");
        check(!s.suppress("multiplayer.player.joined", null), "null arg is safe");
        // retire keeps names filtered briefly
        a.hideLeave = true;
        reg.touch();
        reg.remove("Arena");
        check(!reg.snapshot().suppress("multiplayer.player.left", "Arena_3"), "removed pad no longer filters");
        a.hideLeave = true;
        reg.retire(a, 500);
        check(reg.snapshot().suppress("multiplayer.player.left", "Arena_3"), "retired pad's leave messages still hidden");
        reg.pruneRetired(499);
        check(reg.snapshot().suppress("multiplayer.player.left", "Arena_3"), "still retired at tick 499");
        reg.pruneRetired(500);
        check(!reg.snapshot().suppress("multiplayer.player.left", "Arena_3"), "retired entries expire");
    }

    static void registry() {
        System.out.println("Registry");
        PadRegistry reg = new PadRegistry();
        Pad a = new Pad();
        a.name = "Arena";
        a.prefix = "Arena";
        check(reg.add(a) == null, "add");
        Pad dup = new Pad();
        dup.name = "ARENA";
        dup.prefix = "Other";
        check(reg.add(dup) != null, "duplicate name (case-insensitive) rejected");
        Pad pre = new Pad();
        pre.name = "Other";
        pre.prefix = "arena";
        check(reg.add(pre) != null, "duplicate prefix rejected");
        check(reg.get("arena") == a, "case-insensitive lookup");
        Pad b = new Pad();
        b.name = "Two";
        b.prefix = "Two";
        check(reg.add(b) == null, "add second");
        check(reg.rename(a, "Two") != null, "rename onto existing rejected");
        check(reg.rename(a, "Pit") == null, "rename ok");
        check(reg.get("Arena") == null && reg.get("Pit") == a, "lookup follows rename");
        check(a.prefix.equals("Arena"), "rename keeps bot prefix");
        check(reg.rename(a, "PIT") == null && a.name.equals("PIT"), "case-only rename allowed");
        check(reg.consumeDirty() && !reg.consumeDirty(), "dirty flag consumed once");
        a.bots = 10;
        b.bots = 5;
        check(reg.totalBots(null) == 15 && reg.totalBots(a) == 5, "totalBots with exclusion");
    }

    static void initialFill() {
        System.out.println("Initial fill is throttled and complete");
        Rig r = new Rig();
        Pad p = r.pad("Arena", 10, 100);
        int[] spawnsAtTick = new int[400];
        int last = 0;
        for (int i = 0; i < 400; i++) {
            r.run(1);
            spawnsAtTick[i] = r.be.spawns.size() - last;
            last = r.be.spawns.size();
        }
        int worst = 0;
        for (int v : spawnsAtTick) worst = Math.max(worst, v);
        check(worst <= r.cfg.maxSpawnsPerCycle, "never more than maxSpawnsPerCycle per cycle (saw " + worst + ")");
        check(r.maxPendingSeen <= r.cfg.maxPendingSpawns, "never more than maxPendingSpawns in flight (saw " + r.maxPendingSeen + ")");
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 10, "all 10 bots alive");
        check(r.be.spawns.size() == 10, "exactly 10 spawn requests (no duplicates)");
        check(r.be.doubleSpawnViolations == 0, "never spawned a name that already existed");
        check(r.engine.summary(p, r.t).active() == 10, "summary says 10 active");
    }

    static void respawnDelay() {
        System.out.println("Killed bots respawn after the delay");
        Rig r = new Rig();
        r.pad("Arena", 3, 100);
        r.run(300);
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 3, "filled");
        long t0 = r.t;
        r.be.kill("Arena_2", true);
        r.run(300);
        long respawn = r.be.lastSpawnTick("Arena_2");
        check(r.be.spawnCount("Arena_2") == 2, "Arena_2 spawned exactly twice in total");
        check(respawn >= t0 + 100, "not respawned before the 100-tick delay (at +" + (respawn - t0) + ")");
        check(respawn <= t0 + 100 + 15, "respawned promptly after the delay (at +" + (respawn - t0) + ")");
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 3, "back to 3 alive");
        check(r.be.spawnCount("Arena_1") == 1 && r.be.spawnCount("Arena_3") == 1, "other slots untouched");
    }

    static void zeroDelay() {
        System.out.println("Delay 0");
        Rig r = new Rig();
        r.pad("Zero", 2, 0);
        r.run(200);
        long t0 = r.t;
        r.be.kill("Zero_1", true);
        r.run(100);
        check(r.be.lastSpawnTick("Zero_1") - t0 <= 10, "respawns within one or two cycles");
        check(r.be.count("Zero", FakeBackend.S.ALIVE) == 2, "full again");
    }

    static void deadBotsStayOnline() {
        System.out.println("Dead bots that stay online are cleaned up");
        Rig r = new Rig();
        r.pad("Arena", 2, 100);
        r.run(200);
        long t0 = r.t;
        r.be.kill("Arena_1", false); // dies, stays online as a corpse
        r.run(70);
        check(!r.be.bots.containsKey("Arena_1") || r.be.bots.get("Arena_1").s != FakeBackend.S.DEAD,
                "corpse removed after the grace period");
        check(r.be.despawned.contains("Arena_1"), "engine asked VexBot to despawn it");
        r.run(200);
        long respawn = r.be.lastSpawnTick("Arena_1");
        check(respawn >= t0 + 100, "delay is measured from the death, not the cleanup (at +" + (respawn - t0) + ")");
        check(respawn <= t0 + 125, "and the respawn is not much later (at +" + (respawn - t0) + ")");
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 2, "full again");

        // removeDead=false: leave it for VexBot, never despawn
        Rig r2 = new Rig();
        Pad p2 = r2.pad("Keep", 1, 100);
        p2.removeDead = false;
        r2.run(100);
        r2.be.kill("Keep_1", false);
        r2.run(400);
        check(r2.be.despawned.isEmpty(), "removeDead=false never despawns");
        // VexBot revives it by itself -> slot goes back to ACTIVE
        r2.be.bots.get("Keep_1").s = FakeBackend.S.ALIVE;
        r2.run(20);
        check(p2.slots().get(0).state == State.ACTIVE, "revived bot is ACTIVE again");
    }

    static void resize() {
        System.out.println("Resizing a pad");
        Rig r = new Rig();
        Pad p = r.pad("Arena", 3, 100);
        p.team = "Red";
        r.run(300);
        p.bots = 6;
        r.run(300);
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 6, "grew to 6");
        p.bots = 2;
        r.run(60);
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 2, "shrank to 2");
        check(r.be.bots.containsKey("Arena_1") && r.be.bots.containsKey("Arena_2") && !r.be.bots.containsKey("Arena_3"),
                "highest slots were removed");
        check(!r.be.teams.containsKey("Arena_5"), "removed bots left the team");
        r.run(500);
        check(r.be.spawns.size() == 6, "no respawn churn after shrinking (" + r.be.spawns.size() + " total spawns)");
    }

    static void disableEnable() {
        System.out.println("Disable / enable");
        Rig r = new Rig();
        Pad p = r.pad("Arena", 2, 20);
        r.run(200);
        p.enabled = false;
        r.be.kill("Arena_1", true);
        int before = r.be.spawns.size();
        r.run(1000);
        check(r.be.spawns.size() == before, "disabled pad spawns nothing");
        check(r.be.bots.containsKey("Arena_2"), "disabled pad leaves surviving bots alone");
        p.enabled = true;
        r.run(200);
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 2, "re-enabled pad refills");
    }

    static void failureBackoff() {
        System.out.println("Refused spawns back off instead of spamming");
        Rig r = new Rig();
        Pad p = r.pad("Arena", 1, 100);
        r.be.reject = true;
        int attempts = 0;
        // count attempts by wrapping: backend refuses, so count via warnings + lastError
        r.run(3000);
        check(p.lastError != null && p.lastError.equals("VexBot said no"), "lastError records the reason");
        check(r.warnings.size() >= 1 && r.warnings.size() <= 4, "warnings are rate-limited (" + r.warnings.size() + ")");
        check(p.slots().get(0).failures >= 3 && p.slots().get(0).failures <= 9,
                "linear backoff keeps attempts low (" + p.slots().get(0).failures + " in 3000 ticks)");
        r.be.reject = false;
        r.run(1500);
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 1, "spawns once VexBot accepts again");
        check(p.lastError == null, "lastError cleared on success");
        check(p.slots().get(0).failures == 0, "failure counter reset");
    }

    static void timeouts() {
        System.out.println("Spawns that never complete");
        Rig r = new Rig();
        Pad p = r.pad("Arena", 1, 100);
        r.be.neverJoin = true;
        r.run(3 * r.cfg.spawnTimeoutTicks + 400);
        check(r.be.spawnCount("Arena_1") >= 2, "a wedged join is abandoned and retried (" + r.be.spawnCount("Arena_1") + " attempts)");
        check(!r.warnings.isEmpty() && r.warnings.get(0).contains("never came online"), "the timeout is logged");
        // lost in queue: VexBot accepted but never creates anything
        Rig r2 = new Rig();
        r2.pad("Lost", 1, 100);
        r2.be.queueDelay = 1_000_000; // stays QUEUED => observed ABSENT forever
        r2.run(r2.cfg.spawnTimeoutTicks + 200);
        check(r2.be.spawnCount("Lost_1") >= 2, "a spawn lost in the queue is retried after the timeout");
    }

    static void adoption() {
        System.out.println("Existing bots are adopted, not duplicated (server restart)");
        Rig r = new Rig();
        Pad p = r.pad("Arena", 5, 100);
        for (int i = 1; i <= 5; i++) {
            FakeBackend.Bot b = new FakeBackend.Bot();
            b.s = FakeBackend.S.ALIVE;
            r.be.bots.put("Arena_" + i, b);
        }
        r.run(200);
        check(r.be.spawns.isEmpty(), "no spawn requests for bots that already exist");
        check(r.engine.summary(p, r.t).active() == 5, "all 5 adopted as ACTIVE");
        // a corpse left from before the restart gets cleaned up and respawned
        r.be.kill("Arena_4", false);
        r.run(400);
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 5, "corpse replaced");
    }

    static void startupDelay() {
        System.out.println("Startup delay");
        Rig r = new Rig();
        r.cfg.startupDelayTicks = 200;
        r.engine.begin(0);
        r.pad("Arena", 3, 100);
        r.run(190);
        check(r.be.spawns.isEmpty(), "nothing spawns during the startup delay");
        r.run(300);
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 3, "pads run after the delay");
    }

    static void fairness() {
        System.out.println("Fairness across pads");
        Rig r = new Rig();
        r.cfg.maxSpawnsPerCycle = 1;
        r.cfg.maxPendingSpawns = 1000;
        r.pad("A", 40, 100);
        r.pad("B", 40, 100);
        r.pad("C", 40, 100);
        r.run(300); // 60 cycles -> 60 spawns
        int a = r.be.count("A", FakeBackend.S.ALIVE) + r.be.count("A", FakeBackend.S.JOINING) + r.be.count("A", FakeBackend.S.QUEUED);
        int b = r.be.count("B", FakeBackend.S.ALIVE) + r.be.count("B", FakeBackend.S.JOINING) + r.be.count("B", FakeBackend.S.QUEUED);
        int c = r.be.count("C", FakeBackend.S.ALIVE) + r.be.count("C", FakeBackend.S.JOINING) + r.be.count("C", FakeBackend.S.QUEUED);
        check(Math.abs(a - b) <= 2 && Math.abs(b - c) <= 2 && Math.abs(a - c) <= 2, "pads fill evenly (" + a + "/" + b + "/" + c + ")");
        check(a + b + c <= 61, "global budget respected (" + (a + b + c) + ")");
    }

    static void blockedNames() {
        System.out.println("A real player holding a bot's name");
        Rig r = new Rig();
        Pad p = r.pad("Arena", 3, 100);
        r.be.humans.add("Arena_2");
        r.run(400);
        check(r.be.spawnCount("Arena_2") == 0, "never tries to spawn over a real player");
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 2, "other slots still fill");
        check(r.warnings.stream().filter(w -> w.contains("Arena_2")).count() == 1, "warns exactly once");
        r.be.humans.remove("Arena_2");
        r.run(300);
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 3, "fills the slot once the name is free");
    }

    static void kitsAndTeams() {
        System.out.println("Kits and teams in spawn requests");
        Rig r = new Rig();
        Pad p = r.pad("Squad", 6, 50);
        p.team = "Red";
        p.kits = new ArrayList<>(List.of("tank", "archer", "random"));
        p.kitMode = Pad.KitMode.ROTATE;
        r.run(400);
        boolean ok = true;
        for (FakeBackend.Spawn s : r.be.spawns) {
            int idx = Integer.parseInt(s.req().name().substring("Squad_".length())) - 1;
            ok &= p.kits.get(idx % 3).equals(s.req().kit());
            ok &= "Red".equals(s.req().team());
        }
        check(ok, "ROTATE gives slot i kit i%3 and every request carries the team");

        Rig r2 = new Rig();
        Pad p2 = r2.pad("Mix", 5, 0);
        p2.kits = new ArrayList<>(List.of("a", "b"));
        p2.kitMode = Pad.KitMode.RANDOM;
        for (int i = 0; i < 200; i++) {
            r2.run(30);
            for (int k = 1; k <= 5; k++) r2.be.kill("Mix_" + k, true);
        }
        Set<String> kitsSeen = new HashSet<>();
        for (FakeBackend.Spawn s : r2.be.spawns) kitsSeen.add(String.valueOf(s.req().kit()));
        check(kitsSeen.equals(Set.of("a", "b")), "RANDOM only uses the pad's kits and uses both (" + kitsSeen + ")");

        Rig r3 = new Rig();
        r3.pad("Bare", 2, 0);
        r3.run(100);
        check(r3.be.spawns.stream().allMatch(s -> s.req().kit() == null && s.req().team() == null), "no kit/team when unset");
    }

    static void positions() {
        System.out.println("Spawn positions");
        Rig r = new Rig();
        Pad p = r.pad("Grid", 8, 0);
        p.x = 100;
        p.y = 70;
        p.z = -50;
        p.yaw = 90;
        p.spots = 4;
        p.spacing = 4;
        p.dimension = "minecraft:the_nether";
        r.run(300);
        boolean ok = true;
        Set<String> spots = new HashSet<>();
        for (FakeBackend.Spawn s : r.be.spawns) {
            var q = s.req();
            ok &= q.y() == 70 && q.yaw() == 90 && q.dimension().equals("minecraft:the_nether");
            ok &= Math.abs(q.x() - 100) <= 2.9 && Math.abs(q.z() + 50) <= 2.9;
            spots.add(q.x() + "," + q.z());
        }
        check(ok, "requests carry dimension, yaw, y and stay near the pad");
        check(spots.size() == 8, "8 bots on 4 spots get 8 distinct positions");
    }

    static void reset() {
        System.out.println("reset / killAll / refill / applyTeam");
        Rig r = new Rig();
        Pad p = r.pad("Arena", 4, 100);
        p.team = "Red";
        r.run(300);
        check(r.be.teams.size() == 4, "all bots joined the team at spawn");
        int killed = r.engine.killAll(p, r.t);
        check(killed == 4 && r.be.bots.isEmpty(), "killAll despawns everything");
        long t0 = r.t;
        r.run(60);
        check(r.be.bots.isEmpty(), "no bots before the delay passes");
        r.run(300);
        check(r.be.count("Arena", FakeBackend.S.ALIVE) == 4, "pad refills after killAll");
        check(r.be.lastSpawnTick("Arena_1") >= t0 + 100, "killAll respects the respawn delay");

        // applyTeam moves live bots
        p.team = "Blue";
        r.engine.applyTeam(p);
        check(r.be.teams.values().stream().allMatch("Blue"::equals), "applyTeam moves every bot");
        p.team = null;
        r.engine.applyTeam(p);
        check(r.be.teams.isEmpty(), "applyTeam(null) removes them from teams");

        // refill skips the delay
        r.engine.killAll(p, r.t);
        r.engine.refill(p, r.t);
        long t1 = r.t;
        r.run(150);
        check(r.be.lastSpawnTick("Arena_1") < t1 + 40, "refill spawns immediately");

        // reset empties the pad
        p.team = "Red";
        r.run(200);
        r.engine.reset(p);
        check(r.be.bots.isEmpty() && p.slots().isEmpty(), "reset removes bots and slots");
        check(r.be.teams.isEmpty(), "reset takes bots out of the team");
    }


    static void sanitize() {
        System.out.println("Loading hand-edited pads");
        Settings cfg = new Settings();
        Pad bad = new Pad();
        bad.name = "bad name";
        check(bad.sanitize(cfg) != null, "invalid name is dropped");

        Pad p = new Pad();
        p.name = "Arena";
        p.bots = 0;
        p.spots = -3;
        p.spacing = Double.NaN;
        p.delayTicks = -50;
        p.prefix = null;
        p.kits = null;
        p.kitMode = null;
        p.team = "  ";
        p.dimension = " ";
        check(p.sanitize(cfg) == null, "repairable pad is kept");
        check(p.bots == 1 && p.spots == 1, "counts clamped to at least 1");
        check(p.spacing == cfg.defaultSpacing, "NaN spacing replaced by the default");
        check(p.delayTicks == 0, "negative delay clamped to 0");
        check("Arena".equals(p.prefix), "missing prefix defaults to the name");
        check(p.kits != null && p.kits.isEmpty() && p.kitMode == Pad.KitMode.RANDOM, "null kits/mode repaired");
        check(p.team == null, "blank team becomes none");
        check("minecraft:overworld".equals(p.dimension), "blank dimension becomes overworld");

        Pad big = new Pad();
        big.name = "Big";
        big.bots = 5000;
        check(big.sanitize(cfg) == null && big.bots == cfg.maxBotsPerPad, "bot count clamped to maxBotsPerPad");

        Pad longPrefix = new Pad();
        longPrefix.name = "Arena";
        longPrefix.bots = 10;
        longPrefix.prefix = "ABCDEFGHIJKLMNO";
        check(longPrefix.sanitize(cfg) != null, "a prefix that makes names too long is rejected");

        Settings wild = new Settings();
        wild.checkIntervalTicks = 0;
        wild.maxSpawnsPerCycle = 100000;
        wild.maxBotsPerPad = 100000;
        wild.defaultSpacing = -1;
        wild.sanitize();
        check(wild.checkIntervalTicks == 1 && wild.maxSpawnsPerCycle == 50, "settings are clamped");
        check(wild.maxBotsPerPad == Settings.HARD_MAX_BOTS_PER_PAD && wild.defaultSpacing == 2.0, "settings are clamped (2)");
    }

    static void soak() {
        System.out.println("Randomised soak (5 pads, constant killing, then recovery)");
        Rig r = new Rig();
        r.cfg.maxSpawnsPerCycle = 3;
        Random rnd = new Random(7);
        Pad[] pads = {r.pad("P1", 20, 60), r.pad("P2", 10, 0), r.pad("P3", 7, 200), r.pad("P4", 3, 20), r.pad("P5", 15, 100)};
        pads[1].team = "Red";
        pads[2].kits = new ArrayList<>(List.of("x", "y"));
        boolean bound = true;
        for (int step = 0; step < 6000; step++) {
            r.be.queueDelay = 1 + rnd.nextInt(10);
            r.be.joinDelay = 5 + rnd.nextInt(60);
            if (step < 3500 && rnd.nextInt(4) == 0) {
                Pad p = pads[rnd.nextInt(pads.length)];
                r.be.kill(p.botName(rnd.nextInt(p.bots)), rnd.nextBoolean());
            }
            r.run(1);
            for (Pad p : pads) {
                int present = 0;
                for (String n : p.allBotNames()) if (r.be.bots.containsKey(n)) present++;
                bound &= present <= p.bots;
            }
        }
        check(bound, "a pad never has more bots than its target");
        check(r.be.doubleSpawnViolations == 0, "never spawned a name that was already online");
        boolean converged = true;
        for (Pad p : pads) converged &= r.be.count(p.prefix, FakeBackend.S.ALIVE) == p.bots;
        check(converged, "every pad is fully populated after the killing stops");
        check(r.maxPendingSeen <= r.cfg.maxPendingSpawns, "pending cap held under load (" + r.maxPendingSeen + ")");
        check(r.be.teams.size() == 10, "all 10 team bots are in the team");
    }

    public static void main(String[] args) {
        timeArg();
        names();
        layout();
        suppress();
        registry();
        initialFill();
        respawnDelay();
        zeroDelay();
        deadBotsStayOnline();
        resize();
        disableEnable();
        failureBackoff();
        timeouts();
        adoption();
        startupDelay();
        fairness();
        blockedNames();
        kitsAndTeams();
        positions();
        reset();
        sanitize();
        soak();
        System.out.println();
        if (failures.isEmpty()) {
            System.out.println("PadEngineSelfTest: PASS (" + checks + " checks)");
        } else {
            System.out.println("PadEngineSelfTest: FAIL (" + failures.size() + " of " + checks + " checks failed)");
            System.exit(1);
        }
    }
}
