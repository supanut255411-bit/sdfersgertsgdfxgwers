package vexpad.core;

/**
 * Global VexPad tuning knobs. Stored in config/vexpad.json (Gson fills the public fields).
 * Every value is clamped by {@link #sanitize()} after loading, so a bad edit can never
 * produce a runaway spawner.
 */
public final class Settings {
    /** Hard limit imposed by the bot naming scheme: {@code <prefix>_<1..999>}. */
    public static final int HARD_MAX_BOTS_PER_PAD = 999;

    /** How often (ticks) pads are re-evaluated. 5 ticks = 4 times per second. */
    public int checkIntervalTicks = 5;
    /** Max bots started per evaluation, across all pads. Keeps a 100-bot pad from lagging the server. */
    public int maxSpawnsPerCycle = 2;
    /** Don't start more spawns while VexBot already has this many joins in flight. */
    public int maxPendingSpawns = 6;
    /** A spawn that never produces a live bot within this many ticks is treated as failed. */
    public int spawnTimeoutTicks = 600;
    /** A dead bot that is still online is removed after this many ticks (if the pad has removeDead on). */
    public int deadGraceTicks = 40;
    /** Base retry delay after a refused spawn; multiplied by the consecutive failure count. */
    public int failureBackoffTicks = 100;
    /** Wait this long after server start before pads run, so VexBot can restore its own bots first. */
    public int startupDelayTicks = 200;
    /** How long a removed pad's bot names stay in the message filter (so their leave messages are hidden too). */
    public int suppressGraceTicks = 200;

    public int maxPads = 50;
    public int maxBotsPerPad = 300;
    public int maxTotalBots = 500;
    public int maxSpotsPerPad = 64;

    public long defaultDelayTicks = 100;
    public double defaultSpacing = 2.0;

    /** Create the VexBot team automatically if a pad references one that doesn't exist yet. */
    public boolean createMissingTeams = true;
    /** Use VexBot's staggered spawn queue (what mass-spawn uses) instead of spawning immediately. */
    public boolean useSpawnQueue = true;

    /** Filled in at runtime from VexBot (BotManager.MAX_BOT_NAME_LENGTH); not read from disk. */
    public transient int botNameLimit = 16;

    public void sanitize() {
        checkIntervalTicks = clamp(checkIntervalTicks, 1, 200);
        maxSpawnsPerCycle = clamp(maxSpawnsPerCycle, 1, 50);
        maxPendingSpawns = clamp(maxPendingSpawns, 1, 200);
        spawnTimeoutTicks = clamp(spawnTimeoutTicks, 40, 12_000);
        deadGraceTicks = clamp(deadGraceTicks, 0, 6_000);
        failureBackoffTicks = clamp(failureBackoffTicks, 5, 6_000);
        startupDelayTicks = clamp(startupDelayTicks, 0, 12_000);
        suppressGraceTicks = clamp(suppressGraceTicks, 0, 6_000);
        maxPads = clamp(maxPads, 1, 1_000);
        maxBotsPerPad = clamp(maxBotsPerPad, 1, HARD_MAX_BOTS_PER_PAD);
        maxTotalBots = clamp(maxTotalBots, 1, 20_000);
        maxSpotsPerPad = clamp(maxSpotsPerPad, 1, 256);
        defaultDelayTicks = Math.max(0, Math.min(defaultDelayTicks, TimeArg.MAX_TICKS));
        if (!(defaultSpacing >= 0.5 && defaultSpacing <= 64)) defaultSpacing = 2.0;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
