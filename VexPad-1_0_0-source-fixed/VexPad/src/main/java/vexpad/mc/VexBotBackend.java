package vexpad.mc;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import vexbot.api.VexBotApi;
import vexbot.bot.BotManager;
import vexbot.fakeplayer.bot.BotPlayer;
import vexbot.kit.KitManager;
import vexbot.team.TeamManager;

import vexpad.core.BotBackend;
import vexpad.core.Settings;

/**
 * The only class that talks to VexBot. Everything here is checked against the member signatures of
 * VexBot 3.2.5 (reference/CLASS_MEMBER_SIGNATURES.txt in the reconstruction package). If a future
 * VexBot release changes one of these methods, this is the single file to adapt.
 *
 * <p>Public VexBot API ({@link VexBotApi}) is used wherever it covers the need (resolve/despawn/decode kits).
 * Teams, pending kits and the spawn queue are not part of that API, so those use VexBot's own managers,
 * exactly like VexBot's built-in team mass-spawn does.
 */
public final class VexBotBackend implements BotBackend {
    public static final String RANDOM_KIT = "random";

    private final MinecraftServer server;
    private final Settings cfg;

    public VexBotBackend(MinecraftServer server, Settings cfg) {
        this.server = server;
        this.cfg = cfg;
    }

    /** Reads VexBot's real name-length limit. Also proves at startup that VexBot's classes are linkable. */
    public static int nameLimit() {
        return BotManager.MAX_BOT_NAME_LENGTH;
    }

    // ------------------------------------------------------------------ observe

    @Override
    public Obs observe(String botName) {
        ServerPlayer p = server.getPlayerList().getPlayerByName(botName);
        if (p == null) return BotPlayer.isSpawningPlayer(botName) ? Obs.JOINING : Obs.ABSENT;
        boolean isBot = p instanceof BotPlayer || VexBotApi.isBot(server, botName);
        if (!isBot) return Obs.BLOCKED;
        return p.isAlive() && !p.isDeadOrDying() ? Obs.ALIVE : Obs.DEAD;
    }

    @Override
    public int pendingSpawns() {
        return BotManager.pendingPlacements() + (BotPlayer.isAnyBotJoining() ? 1 : 0);
    }

    // ------------------------------------------------------------------ spawn / despawn

    @Override
    public String spawn(SpawnRequest r) {
        String bad = BotManager.invalidBotNameReason(r.name());
        if (bad != null) return bad;

        // Team first, so VexBot applies the team's skin / name tag / settings while the bot joins.
        if (r.team() != null) {
            String err = moveToTeam(List.of(r.name()), r.team());
            if (err != null) return err;
        }

        if (r.kit() != null) {
            String err = prepareKit(r.name(), r.kit());
            if (err != null) return err;
        }

        boolean accepted = cfg.useSpawnQueue
                ? BotManager.queueSpawn(server, r.name(), r.x(), r.y(), r.z(), r.yaw(), 0.0f, r.dimension())
                : BotManager.spawn(server, r.name(), r.x(), r.y(), r.z(), r.yaw(), 0.0f, r.dimension());
        if (accepted) return null;

        String why = BotManager.lastSpawnFailure();
        return why == null || why.isBlank() ? "VexBot refused to spawn " + r.name() : why;
    }

    @Override
    public void despawn(String botName) {
        VexBotApi.despawnBot(server, botName);
    }

    // ------------------------------------------------------------------ teams

    @Override
    public void setTeam(Collection<String> botNames, String team) {
        if (botNames.isEmpty()) return;
        if (team == null) {
            for (String n : botNames) TeamManager.removeBotFromAllTeams(n);
            return;
        }
        moveToTeam(new ArrayList<>(botNames), team);
    }

    public boolean teamExists(String team) {
        return TeamManager.exists(team);
    }

    public List<String> teamNames() {
        return new ArrayList<>(TeamManager.teamNames());
    }

    /** @return null on success, otherwise why not */
    private String moveToTeam(List<String> names, String team) {
        if (!TeamManager.exists(team)) {
            if (!cfg.createMissingTeams) return "VexBot team '" + team + "' doesn't exist.";
            TeamManager.getOrCreate(team);
        }
        for (String n : names) {
            TeamManager.BotTeam current = TeamManager.getTeamForBot(n);
            if (current != null && !current.getName().equalsIgnoreCase(team)) TeamManager.removeBotFromAllTeams(n);
        }
        TeamManager.addBotsToTeam(team, names);
        return null;
    }

    // ------------------------------------------------------------------ kits

    /** Saved kit names, for tab-completion. */
    public List<String> kitNames() {
        return new ArrayList<>(KitManager.list(server));
    }

    /**
     * Resolves what the admin typed to something spawn() can use.
     *
     * @return {@link #RANDOM_KIT}, the canonical saved-kit name, the share code itself if it decodes, or null if unknown
     */
    public String resolveKit(String typed) {
        if (typed.equalsIgnoreCase(RANDOM_KIT) || typed.equalsIgnoreCase("randomgear")) return RANDOM_KIT;
        String saved = savedKit(typed);
        if (saved != null) return saved;
        try {
            ItemStack[] decoded = VexBotApi.decodeKitId(server, typed);
            return decoded != null && decoded.length > 0 ? typed : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private String savedKit(String typed) {
        for (String k : KitManager.list(server)) if (k.equalsIgnoreCase(typed)) return k;
        return null;
    }

    /** @return null on success, otherwise why the kit can't be used */
    private String prepareKit(String botName, String kit) {
        if (kit.equalsIgnoreCase(RANDOM_KIT)) {
            BotManager.setPendingRandomGear(botName);
            return null;
        }
        ItemStack[] stacks;
        ItemStack[] ender = null;
        String saved = savedKit(kit);
        if (saved != null) {
            stacks = KitManager.load(server, saved);
            if (KitManager.hasEnder(server, saved)) ender = KitManager.loadEnder(server, saved);
        } else {
            stacks = VexBotApi.decodeKitId(server, kit);
        }
        if (stacks == null || stacks.length == 0) return "kit '" + kit + "' is missing or empty.";
        if (ender != null) BotManager.setPendingKit(botName, stacks, ender);
        else BotManager.setPendingKit(botName, stacks);
        return null;
    }
}
