package vexpad.mc;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.CommandNode;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec3;

import vexpad.VexPadMod;
import vexpad.core.Pad;
import vexpad.core.PadEngine;
import vexpad.core.PadNames;
import vexpad.core.Settings;
import vexpad.core.TimeArg;

/**
 * {@code /vexbot vexpad ...}. The subtree is attached to VexBot's existing {@code vexbot} node, so it shows
 * up next to VexBot's own subcommands. Everything requires game-master permission.
 */
public final class PadCommand {
    private PadCommand() {
    }

    private static final SuggestionProvider<CommandSourceStack> PADS =
            (c, b) -> SharedSuggestionProvider.suggest(padNames(), b);
    private static final SuggestionProvider<CommandSourceStack> TEAMS =
            (c, b) -> SharedSuggestionProvider.suggest(teamSuggestions(), b);
    private static final SuggestionProvider<CommandSourceStack> DELAYS =
            (c, b) -> SharedSuggestionProvider.suggest(List.of("0s", "2s", "5s", "10s", "30s", "1m", "5m"), b);
    private static final SuggestionProvider<CommandSourceStack> KITS = PadCommand::suggestKits;

    // =================================================================== registration

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        LiteralArgumentBuilder<CommandSourceStack> vexpad = Commands.literal("vexpad")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .executes(PadCommand::help)
                .then(Commands.literal("help").executes(PadCommand::help))
                .then(setNode())
                .then(Commands.literal("list").executes(PadCommand::list))
                .then(Commands.literal("status").executes(PadCommand::status))
                .then(onPad("info", PadCommand::info))
                .then(onPad("enable", c -> enable(c, true)))
                .then(onPad("disable", c -> enable(c, false)))
                .then(onPad("remove", PadCommand::remove))
                .then(onPad("kill", PadCommand::kill))
                .then(onPad("refill", PadCommand::refill))
                .then(onPad("tp", PadCommand::tp))
                .then(Commands.literal("rename").then(padArg()
                        .then(Commands.argument("newName", StringArgumentType.word()).executes(PadCommand::rename))))
                .then(Commands.literal("prefix").then(padArg()
                        .then(Commands.argument("prefix", StringArgumentType.word()).executes(PadCommand::prefix))))
                .then(Commands.literal("bots").then(padArg()
                        .then(Commands.argument("count", IntegerArgumentType.integer(1)).executes(PadCommand::bots))))
                .then(Commands.literal("pads").then(padArg()
                        .then(Commands.argument("count", IntegerArgumentType.integer(1)).executes(PadCommand::spots))))
                .then(Commands.literal("delay").then(padArg()
                        .then(Commands.argument("time", StringArgumentType.word()).suggests(DELAYS).executes(PadCommand::delay))))
                .then(Commands.literal("spacing").then(padArg()
                        .then(Commands.argument("blocks", DoubleArgumentType.doubleArg(0.5, 64)).executes(PadCommand::spacing))))
                .then(Commands.literal("team").then(padArg()
                        .then(Commands.argument("team", StringArgumentType.word()).suggests(TEAMS).executes(PadCommand::team))))
                .then(Commands.literal("kits").then(padArg()
                        .then(Commands.argument("kits", StringArgumentType.greedyString()).suggests(KITS).executes(PadCommand::kits))))
                .then(Commands.literal("kitmode").then(padArg()
                        .then(Commands.literal("random").executes(c -> kitMode(c, Pad.KitMode.RANDOM)))
                        .then(Commands.literal("rotate").executes(c -> kitMode(c, Pad.KitMode.ROTATE)))))
                .then(Commands.literal("removedead").then(padArg()
                        .then(Commands.argument("value", BoolArgumentType.bool()).executes(PadCommand::removeDead))))
                .then(messageToggle("join"))
                .then(messageToggle("leave"))
                .then(messageToggle("death"))
                .then(Commands.literal("move").then(padArg()
                        .executes(c -> move(c, false))
                        .then(Commands.argument("pos", Vec3Argument.vec3()).executes(c -> move(c, true)))));

        // Attach to VexBot's existing /vexbot node. Going through dispatcher.register(literal("vexbot")) instead
        // could replace VexBot's own root requirement if our callback ran first, so only do that as a fallback.
        CommandNode<CommandSourceStack> vexbot = dispatcher.getRoot().getChild("vexbot");
        if (vexbot != null) {
            vexbot.addChild(vexpad.build());
        } else {
            VexPadMod.LOGGER.warn("/vexbot was not registered yet; registering a minimal /vexbot root for VexPad.");
            dispatcher.register(Commands.literal("vexbot").then(vexpad));
        }
    }

    /** {@code /vexbot vexpad set <pad> <pads> <bots> [delay] [team] [kits...]} */
    private static LiteralArgumentBuilder<CommandSourceStack> setNode() {
        return Commands.literal("set").then(Commands.argument("pad", StringArgumentType.word()).suggests(PADS)
                .then(Commands.argument("pads", IntegerArgumentType.integer(1))
                        .then(Commands.argument("bots", IntegerArgumentType.integer(1))
                                .executes(PadCommand::set)
                                .then(Commands.argument("delay", StringArgumentType.word()).suggests(DELAYS)
                                        .executes(PadCommand::set)
                                        .then(Commands.argument("team", StringArgumentType.word()).suggests(TEAMS)
                                                .executes(PadCommand::set)
                                                .then(Commands.argument("kits", StringArgumentType.greedyString()).suggests(KITS)
                                                        .executes(PadCommand::set)))))));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> padArg() {
        return Commands.argument("pad", StringArgumentType.word()).suggests(PADS);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> onPad(String literal, Command<CommandSourceStack> run) {
        return Commands.literal(literal).then(padArg().executes(run));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> messageToggle(String what) {
        return Commands.literal(what).then(padArg()
                .then(Commands.literal("hide").executes(c -> setHidden(c, what, true)))
                .then(Commands.literal("show").executes(c -> setHidden(c, what, false))));
    }

    // =================================================================== set

    private static int set(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Settings cfg = rt.settings;
        CommandSourceStack src = c.getSource();

        String name = StringArgumentType.getString(c, "pad");
        int spots = IntegerArgumentType.getInteger(c, "pads");
        int bots = IntegerArgumentType.getInteger(c, "bots");
        String delayText = optString(c, "delay");
        String teamText = optString(c, "team");
        String kitText = optString(c, "kits");

        Pad existing = rt.registry.get(name);
        boolean isNew = existing == null;

        // ---- validate everything first so a bad argument never half-applies
        if (isNew) {
            String bad = PadNames.validatePad(name, cfg.botNameLimit);
            if (bad != null) throw err(bad);
            if (rt.registry.size() >= cfg.maxPads) throw err("There are already " + cfg.maxPads + " pads (maxPads in config/vexpad.json).");
        }
        if (spots > cfg.maxSpotsPerPad) throw err("A pad can have at most " + cfg.maxSpotsPerPad + " spawn spots.");
        checkBots(rt, existing, bots);
        Long delay = delayText == null ? null : parseTime(delayText);
        boolean teamGiven = teamText != null;
        String team = teamGiven ? parseTeamName(teamText) : null;
        if (team != null) checkTeam(rt, team);
        List<String> kits = kitText == null ? null : parseKits(rt, kitText);

        // ---- apply
        Pad pad = isNew ? new Pad() : existing;
        if (isNew) {
            pad.name = name;
            pad.prefix = name;
            pad.spacing = cfg.defaultSpacing;
            pad.delayTicks = cfg.defaultDelayTicks;
        }
        placeAt(pad, src, src.getPosition());
        pad.spots = spots;
        pad.bots = bots;
        if (delay != null) pad.delayTicks = delay;
        boolean teamChanged = teamGiven && !sameTeam(pad.team, team);
        if (teamGiven) pad.team = team;
        if (kits != null) pad.kits = kits;

        if (isNew) {
            String e = rt.registry.add(pad);
            if (e != null) throw err(e);
        } else {
            rt.registry.touch();
        }
        if (teamChanged) rt.engine.applyTeam(pad);

        ok(c, (isNew ? "Created" : "Updated") + " pad '" + pad.name + "' at your position: " + describeSetup(pad)
                + (isNew ? ". It starts filling within a few seconds." : ". Existing bots keep their old spot; new spawns use the new settings."));
        if (team != null && !rt.backend.teamExists(team)) {
            reply(c, "Team '" + team + "' doesn't exist yet and will be created when the first bot spawns.");
        }
        return 1;
    }

    // =================================================================== simple setters

    private static int bots(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        int n = IntegerArgumentType.getInteger(c, "count");
        checkBots(rt, pad, n);
        pad.bots = n;
        rt.registry.touch();
        ok(c, "Pad '" + pad.name + "' now keeps " + n + " bots alive.");
        return 1;
    }

    private static int spots(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        int n = IntegerArgumentType.getInteger(c, "count");
        if (n > rt.settings.maxSpotsPerPad) throw err("A pad can have at most " + rt.settings.maxSpotsPerPad + " spawn spots.");
        pad.spots = n;
        rt.registry.touch();
        ok(c, "Pad '" + pad.name + "' now has " + n + " spawn spot(s). New spawns use the new layout.");
        return 1;
    }

    private static int spacing(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        pad.spacing = DoubleArgumentType.getDouble(c, "blocks");
        rt.registry.touch();
        ok(c, "Pad '" + pad.name + "' spot spacing is now " + pad.spacing + " blocks.");
        return 1;
    }

    private static int delay(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        pad.delayTicks = parseTime(StringArgumentType.getString(c, "time"));
        rt.registry.touch();
        ok(c, "Pad '" + pad.name + "' respawn delay is now " + TimeArg.format(pad.delayTicks) + ".");
        return 1;
    }

    private static int team(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        String team = parseTeamName(StringArgumentType.getString(c, "team"));
        if (team != null) checkTeam(rt, team);
        pad.team = team;
        rt.registry.touch();
        rt.engine.applyTeam(pad);
        ok(c, team == null
                ? "Pad '" + pad.name + "' bots are no longer put in a team."
                : "Pad '" + pad.name + "' bots now join VexBot team '" + team + "' (current bots were moved too).");
        return 1;
    }

    private static int kits(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        pad.kits = parseKits(rt, StringArgumentType.getString(c, "kits"));
        rt.registry.touch();
        ok(c, "Pad '" + pad.name + "' kits: " + kitText(pad) + ". Bots already online keep their gear; new spawns use these.");
        return 1;
    }

    private static int kitMode(CommandContext<CommandSourceStack> c, Pad.KitMode mode) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        pad.kitMode = mode;
        rt.registry.touch();
        ok(c, "Pad '" + pad.name + "' kit mode: " + mode.name().toLowerCase(Locale.ROOT)
                + (mode == Pad.KitMode.ROTATE ? " (bot N always gets kit N mod kit count)." : " (random kit per spawn)."));
        return 1;
    }

    private static int removeDead(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        pad.removeDead = BoolArgumentType.getBool(c, "value");
        rt.registry.touch();
        ok(c, "Pad '" + pad.name + "' " + (pad.removeDead
                ? "removes dead bots that stay online so they respawn on schedule."
                : "leaves dead bots to VexBot's own respawn handling."));
        return 1;
    }

    private static int setHidden(CommandContext<CommandSourceStack> c, String what, boolean hide) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        switch (what) {
            case "join" -> pad.hideJoin = hide;
            case "leave" -> pad.hideLeave = hide;
            default -> pad.hideDeath = hide;
        }
        rt.registry.touch();
        ok(c, "Pad '" + pad.name + "': " + what + " messages are now " + (hide ? "hidden." : "shown."));
        return 1;
    }

    // =================================================================== pad lifecycle

    private static int enable(CommandContext<CommandSourceStack> c, boolean on) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        pad.enabled = on;
        rt.registry.touch();
        ok(c, "Pad '" + pad.name + "' " + (on ? "enabled: it will refill." : "disabled: no new bots will spawn (existing bots stay)."));
        return 1;
    }

    private static int remove(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        rt.engine.reset(pad);
        rt.registry.retire(pad, now(rt) + rt.settings.suppressGraceTicks);
        rt.registry.remove(pad.name);
        ok(c, "Removed pad '" + pad.name + "' and despawned its bots.");
        return 1;
    }

    private static int rename(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        String newName = StringArgumentType.getString(c, "newName");
        String bad = PadNames.validatePad(newName, rt.settings.botNameLimit);
        if (bad != null) throw err(bad);
        String old = pad.name;
        String e = rt.registry.rename(pad, newName);
        if (e != null) throw err(e);
        ok(c, "Renamed pad '" + old + "' to '" + newName + "'. Its bots are still called " + pad.prefix + "_N "
                + "(use /vexbot vexpad prefix to change that, which respawns them).");
        return 1;
    }

    private static int prefix(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        String prefix = StringArgumentType.getString(c, "prefix");
        String bad = PadNames.validatePrefix(prefix, pad.bots, rt.settings.botNameLimit);
        if (bad != null) throw err(bad);
        if (rt.registry.prefixTaken(prefix, pad)) throw err("Another pad already uses the bot prefix '" + prefix + "'.");
        if (prefix.equals(pad.prefix)) throw err("That is already the prefix.");
        rt.engine.reset(pad); // old-named bots are despawned and leave their team
        rt.registry.retire(pad, now(rt) + rt.settings.suppressGraceTicks);
        pad.prefix = prefix;
        rt.registry.touch();
        ok(c, "Pad '" + pad.name + "' bots are now called " + prefix + "_N. The old bots were despawned and the pad refills.");
        return 1;
    }

    private static int move(CommandContext<CommandSourceStack> c, boolean explicit) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        CommandSourceStack src = c.getSource();
        Vec3 pos = explicit ? Vec3Argument.getVec3(c, "pos") : src.getPosition();
        placeAt(pad, src, pos);
        rt.registry.touch();
        ok(c, "Pad '" + pad.name + "' moved to " + where(pad) + ". Bots already online stay put; use '/vexbot vexpad kill "
                + pad.name + "' to bring them all to the new spot.");
        return 1;
    }

    private static int tp(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        CommandSourceStack src = c.getSource();
        src.getPlayerOrException(); // only players can be teleported
        String cmd = String.format(Locale.ROOT, "execute in %s run tp @s %.2f %.2f %.2f", pad.dimension, pad.x, pad.y, pad.z);
        src.getServer().getCommands().performPrefixedCommand(src, cmd);
        return 1;
    }

    private static int kill(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        int n = rt.engine.killAll(pad, now(rt));
        ok(c, "Despawned " + n + " bot(s) of pad '" + pad.name + "'."
                + (pad.enabled ? " They respawn after " + TimeArg.format(pad.delayTicks) + "." : " The pad is disabled, so they stay gone."));
        return Math.max(1, n);
    }

    private static int refill(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad pad = padOf(c, rt);
        rt.engine.refill(pad, now(rt));
        ok(c, "Pad '" + pad.name + "': skipped the respawn delay for every empty slot.");
        return 1;
    }

    // =================================================================== read-only

    private static int help(CommandContext<CommandSourceStack> c) {
        String[] lines = {
                "VexPad - spawn pads that keep VexBot bots alive",
                "/vexbot vexpad set <pad> <pads> <bots> [delay] [team|none] [kits|none]",
                "    creates or updates a pad at your position. <pads> = spawn spots, <bots> = bots kept alive,",
                "    delay = wait before a killed bot respawns (10, 10s, 1m30s, 20t), kits = a,b,c or random",
                "/vexbot vexpad list | info <pad> | status | help",
                "/vexbot vexpad enable|disable|remove|kill|refill|tp <pad>",
                "/vexbot vexpad bots|pads|delay|spacing <pad> <value>",
                "/vexbot vexpad team <pad> <team|none>",
                "/vexbot vexpad kits <pad> <kit,kit,...|random|none>    kitmode <pad> random|rotate",
                "/vexbot vexpad join|leave|death <pad> show|hide    (hide bot join / leave / death chat messages)",
                "/vexbot vexpad rename <pad> <new>    prefix <pad> <botNamePrefix>",
                "/vexbot vexpad move <pad> [x y z]    removedead <pad> <true|false>",
        };
        for (String l : lines) {
            c.getSource().sendSuccess(() -> Component.literal(l).withStyle(l.startsWith("/") || l.startsWith(" ") ? ChatFormatting.GRAY : ChatFormatting.GREEN), false);
        }
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        List<Pad> pads = rt.registry.all();
        if (pads.isEmpty()) {
            reply(c, "No pads yet. Stand where you want one and run /vexbot vexpad set <name> <pads> <bots> [delay] [team] [kits].");
            return 0;
        }
        reply(c, pads.size() + " pad(s):");
        long now = now(rt);
        for (Pad p : pads) {
            PadEngine.Summary s = rt.engine.summary(p, now);
            reply(c, " " + p.name + (p.enabled ? "" : " [OFF]") + "  " + s.active() + "/" + p.bots + " active"
                    + (s.spawning() > 0 ? ", " + s.spawning() + " joining" : "")
                    + "  team " + (p.team == null ? "-" : p.team)
                    + "  delay " + TimeArg.format(p.delayTicks) + "  " + where(p));
        }
        return pads.size();
    }

    private static int info(CommandContext<CommandSourceStack> c) throws CommandSyntaxException {
        PadRuntime rt = rt();
        Pad p = padOf(c, rt);
        PadEngine.Summary s = rt.engine.summary(p, now(rt));
        reply(c, "Pad " + p.name + (p.enabled ? " [enabled]" : " [DISABLED]"));
        reply(c, "  bots: " + s.active() + " active, " + s.spawning() + " joining, " + s.dead() + " dead, "
                + s.waiting() + " waiting to respawn (target " + p.bots + ")");
        reply(c, "  location: " + where(p) + ", " + p.spots + " spot(s), spacing " + p.spacing);
        reply(c, "  respawn delay: " + TimeArg.format(p.delayTicks) + "   team: " + (p.team == null ? "none" : p.team));
        reply(c, "  kits: " + kitText(p) + (p.kits.size() > 1 ? " (" + p.kitMode.name().toLowerCase(Locale.ROOT) + ")" : ""));
        reply(c, "  messages: join " + (p.hideJoin ? "hidden" : "shown") + ", leave " + (p.hideLeave ? "hidden" : "shown")
                + ", death " + (p.hideDeath ? "hidden" : "shown"));
        reply(c, "  bot names: " + p.botName(0) + " .. " + p.botName(p.bots - 1) + "   remove dead bots: " + (p.removeDead ? "yes" : "no"));
        if (p.lastError != null) reply(c, "  last problem: " + p.lastError);
        return 1;
    }

    private static int status(CommandContext<CommandSourceStack> c) {
        PadRuntime rt = VexPadMod.runtime();
        if (rt == null) {
            reply(c, "VexPad is not running: VexBot is missing/incompatible or the server is still starting. Check the server log.");
            return 0;
        }
        long now = now(rt);
        int wanted = 0, active = 0;
        List<Pad> pads = rt.registry.all();
        for (Pad p : pads) {
            wanted += p.enabled ? p.bots : 0;
            active += rt.engine.summary(p, now).active();
        }
        Settings s = rt.settings;
        reply(c, "VexPad: " + (rt.isHalted() ? "PAUSED - " + rt.haltReason() : "running"));
        reply(c, "  " + pads.size() + " pad(s), " + active + " of " + wanted + " bots active");
        reply(c, "  throttle: up to " + s.maxSpawnsPerCycle + " spawn(s) every " + s.checkIntervalTicks + " ticks, at most "
                + s.maxPendingSpawns + " joins in flight");
        long seen = VexPadMod.MESSAGES_SEEN.get();
        reply(c, "  chat filter: " + (seen > 0 ? "hooked (" + seen + " broadcasts seen, " + VexPadMod.MESSAGES_HIDDEN.get() + " hidden)"
                : "no broadcasts seen yet (it will show as hooked after the first join/leave message)"));
        return 1;
    }

    // =================================================================== helpers

    private static PadRuntime rt() throws CommandSyntaxException {
        PadRuntime rt = VexPadMod.runtime();
        if (rt == null) {
            throw err("VexPad isn't running (VexBot missing or incompatible, or the server is still starting). See the server log.");
        }
        if (rt.isHalted()) throw err("VexPad is paused: " + rt.haltReason());
        return rt;
    }

    private static Pad padOf(CommandContext<CommandSourceStack> c, PadRuntime rt) throws CommandSyntaxException {
        String name = StringArgumentType.getString(c, "pad");
        Pad p = rt.registry.get(name);
        if (p == null) throw err("No pad named '" + name + "'. Use /vexbot vexpad list.");
        return p;
    }

    private static long now(PadRuntime rt) {
        return rt.server.getTickCount();
    }

    private static void placeAt(Pad pad, CommandSourceStack src, Vec3 pos) {
        pad.x = pos.x;
        pad.y = pos.y;
        pad.z = pos.z;
        pad.yaw = src.getRotation().y;
        pad.dimension = src.getLevel().dimension().identifier().toString();
    }

    private static void checkBots(PadRuntime rt, Pad pad, int bots) throws CommandSyntaxException {
        Settings cfg = rt.settings;
        if (bots < 1 || bots > cfg.maxBotsPerPad) {
            throw err("Bots per pad must be 1-" + cfg.maxBotsPerPad + " (raise maxBotsPerPad in config/vexpad.json; the hard limit is "
                    + Settings.HARD_MAX_BOTS_PER_PAD + ").");
        }
        int total = rt.registry.totalBots(pad) + bots;
        if (total > cfg.maxTotalBots) {
            throw err("That would make " + total + " pad bots in total; the limit is " + cfg.maxTotalBots + " (maxTotalBots in config/vexpad.json).");
        }
        if (pad != null) {
            String bad = PadNames.validatePrefix(pad.prefix, bots, cfg.botNameLimit);
            if (bad != null) throw err(bad);
        }
    }

    private static long parseTime(String text) throws CommandSyntaxException {
        try {
            return TimeArg.parse(text);
        } catch (IllegalArgumentException e) {
            throw err(e.getMessage());
        }
    }

    /** "none" / "-" / "off" mean no team. */
    private static String parseTeamName(String text) {
        return isNone(text) ? null : text;
    }

    private static void checkTeam(PadRuntime rt, String team) throws CommandSyntaxException {
        if (!rt.backend.teamExists(team) && !rt.settings.createMissingTeams) {
            throw err("VexBot team '" + team + "' doesn't exist. Create it first, or set createMissingTeams in config/vexpad.json.");
        }
    }

    private static boolean sameTeam(String a, String b) {
        return a == null ? b == null : a.equalsIgnoreCase(b);
    }

    private static List<String> parseKits(PadRuntime rt, String text) throws CommandSyntaxException {
        Set<String> seen = new LinkedHashSet<>();
        List<String> out = new ArrayList<>();
        boolean none = false;
        for (String tok : text.trim().split("[,;\\s]+")) {
            if (tok.isEmpty()) continue;
            if (isNone(tok)) {
                none = true;
                continue;
            }
            String resolved = rt.backend.resolveKit(tok);
            if (resolved == null) {
                List<String> known = rt.backend.kitNames();
                throw err("Unknown kit '" + tok + "'. Saved kits: " + (known.isEmpty() ? "(none)" : String.join(", ", known))
                        + ". You can also use 'random' or a shared kit code.");
            }
            if (seen.add(resolved.toLowerCase(Locale.ROOT))) out.add(resolved);
        }
        if (none && !out.isEmpty()) throw err("Use either 'none' or a list of kits, not both.");
        return out;
    }

    private static boolean isNone(String s) {
        return s.equalsIgnoreCase("none") || s.equals("-") || s.equalsIgnoreCase("off");
    }

    private static String kitText(Pad p) {
        return p.kits.isEmpty() ? "none" : String.join(", ", p.kits);
    }

    private static String where(Pad p) {
        return p.dimension + " " + String.format(Locale.ROOT, "%.1f, %.1f, %.1f", p.x, p.y, p.z);
    }

    private static String describeSetup(Pad p) {
        return p.bots + " bot(s) on " + p.spots + " spot(s), respawn delay " + TimeArg.format(p.delayTicks)
                + ", team " + (p.team == null ? "none" : p.team) + ", kits " + kitText(p);
    }

    private static String optString(CommandContext<CommandSourceStack> c, String name) {
        try {
            return StringArgumentType.getString(c, name);
        } catch (IllegalArgumentException e) {
            return null; // argument not given
        }
    }

    private static CommandSyntaxException err(String message) {
        return new SimpleCommandExceptionType(Component.literal(message)).create();
    }

    /** Feedback for changes: green, also shown to other operators like vanilla commands. */
    private static void ok(CommandContext<CommandSourceStack> c, String message) {
        c.getSource().sendSuccess(() -> Component.literal(message).withStyle(ChatFormatting.GREEN), true);
    }

    private static void reply(CommandContext<CommandSourceStack> c, String message) {
        c.getSource().sendSuccess(() -> Component.literal(message), false);
    }

    // =================================================================== suggestions

    private static List<String> padNames() {
        PadRuntime rt = VexPadMod.runtime();
        List<String> out = new ArrayList<>();
        if (rt != null) for (Pad p : rt.registry.all()) out.add(p.name);
        return out;
    }

    private static List<String> teamSuggestions() {
        List<String> out = new ArrayList<>();
        PadRuntime rt = VexPadMod.runtime();
        if (rt != null && !rt.isHalted()) out.addAll(rt.backend.teamNames());
        out.add("none");
        return out;
    }

    /** Completes the last item of a "kitA,kitB" style list. */
    private static CompletableFuture<Suggestions> suggestKits(CommandContext<CommandSourceStack> c, SuggestionsBuilder b) {
        String remaining = b.getRemaining();
        int cut = 0;
        for (int i = 0; i < remaining.length(); i++) {
            char ch = remaining.charAt(i);
            if (ch == ',' || ch == ';' || ch == ' ') cut = i + 1;
        }
        String token = remaining.substring(cut).toLowerCase(Locale.ROOT);
        SuggestionsBuilder sb = b.createOffset(b.getStart() + cut);

        List<String> options = new ArrayList<>();
        PadRuntime rt = VexPadMod.runtime();
        if (rt != null && !rt.isHalted()) options.addAll(rt.backend.kitNames());
        options.add(VexBotBackend.RANDOM_KIT);
        options.add("none");
        for (String o : options) if (o.toLowerCase(Locale.ROOT).startsWith(token)) sb.suggest(o);
        return sb.buildFuture();
    }
}
