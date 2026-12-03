package vexpad.core;

/** One bot "seat" of a pad. Slot i always owns bot name {@code <prefix>_<i+1>}. Runtime-only, never saved. */
public final class Slot {
    public enum State {
        /** No bot. Becomes SPAWNING once {@code readyAt} has passed and the spawn budget allows. */
        EMPTY,
        /** A spawn was accepted by VexBot; waiting for the bot to appear. */
        SPAWNING,
        /** The bot is online and alive. */
        ACTIVE,
        /** The bot is online but dead (waiting to be removed or respawned by VexBot). */
        DEAD
    }

    public final int index;
    public State state = State.EMPTY;
    /** EMPTY: earliest tick a (re)spawn may start. */
    public long readyAt;
    /** Tick the current state was entered (for DEAD: the moment of death). */
    public long since;
    /** Consecutive refused/timed-out spawns, drives the retry backoff. */
    public int failures;
    /** DEAD only: when the despawn request was sent, -1 if not yet. */
    public long despawnSent = -1;
    public BotBackend.Obs lastObs = BotBackend.Obs.ABSENT;

    public Slot(int index, long readyAt) {
        this.index = index;
        this.readyAt = readyAt;
    }
}
