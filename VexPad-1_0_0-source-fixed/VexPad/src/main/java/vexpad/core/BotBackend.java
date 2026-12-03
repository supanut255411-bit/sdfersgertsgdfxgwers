package vexpad.core;

import java.util.Collection;

/**
 * Everything VexPad needs from the bot system. The real implementation (vexpad.mc.VexBotBackend)
 * talks to VexBot; the tests use an in-memory fake. All calls happen on the server thread.
 */
public interface BotBackend {
    enum Obs {
        /** No such player online. */
        ABSENT,
        /** VexBot is currently joining a bot with this name. */
        JOINING,
        /** A live bot. */
        ALIVE,
        /** A bot that is online but dead. */
        DEAD,
        /** A non-bot player is using this name, so a bot cannot be spawned. */
        BLOCKED
    }

    record SpawnRequest(String name, String dimension, double x, double y, double z, float yaw,
                        String team, String kit) {
    }

    Obs observe(String botName);

    /** Spawns accepted by VexBot but not yet online. */
    int pendingSpawns();

    /** @return null if the spawn was accepted, otherwise a human-readable reason. */
    String spawn(SpawnRequest request);

    void despawn(String botName);

    /** Put these bots in {@code team}, or remove them from every team when {@code team} is null. */
    void setTeam(Collection<String> botNames, String team);
}
