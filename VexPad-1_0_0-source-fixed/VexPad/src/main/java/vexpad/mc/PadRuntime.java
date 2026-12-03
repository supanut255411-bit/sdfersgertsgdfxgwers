package vexpad.mc;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Random;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;

import vexpad.core.Pad;
import vexpad.core.PadEngine;
import vexpad.core.PadRegistry;
import vexpad.core.Settings;

/** Everything VexPad owns for one running server: settings, pads, the engine and the VexBot adapter. */
public final class PadRuntime {
    private static final int MAX_CONSECUTIVE_ERRORS = 5;

    public final MinecraftServer server;
    public final Settings settings;
    public final PadRegistry registry = new PadRegistry();
    public final VexBotBackend backend;
    public final PadEngine engine;

    private final Logger log;
    private final Path padsFile;
    private int consecutiveErrors;
    private boolean halted;
    private String haltReason;

    private PadRuntime(MinecraftServer server, Settings settings, Logger log) {
        this.server = server;
        this.settings = settings;
        this.log = log;
        this.padsFile = server.getWorldPath(LevelResource.ROOT).resolve("vexpad").resolve("pads.json").normalize();
        this.backend = new VexBotBackend(server, settings);
        this.engine = new PadEngine(settings, backend, new PadEngine.Log() {
            @Override
            public void info(String message) {
                log.info(message);
            }

            @Override
            public void warn(String message) {
                log.warn(message);
            }
        }, new Random());
    }

    /** @return the runtime, or null if VexBot isn't usable (the reason is logged). */
    public static PadRuntime start(MinecraftServer server, Logger log) {
        Path settingsFile = FabricLoader.getInstance().getConfigDir().resolve("vexpad.json");
        Settings settings = PadStorage.loadSettings(settingsFile, log);
        try {
            settings.botNameLimit = VexBotBackend.nameLimit();
        } catch (LinkageError e) {
            log.error("VexPad could not link against VexBot (is VexBot 3.2.x installed?). VexPad is disabled.", e);
            return null;
        }

        PadRuntime rt = new PadRuntime(server, settings, log);
        for (Pad p : PadStorage.loadPads(rt.padsFile, settings, log)) {
            String err = rt.registry.add(p);
            if (err != null) log.warn("Skipping pad '{}': {}", p.name, err);
        }
        rt.registry.consumeDirty();
        rt.engine.begin(server.getTickCount());
        log.info("VexPad ready: {} pad(s), pads start running in {} ticks.", rt.registry.size(), settings.startupDelayTicks);
        return rt;
    }

    public void tick() {
        if (halted) return;
        long now = server.getTickCount();
        try {
            engine.tick(now, registry);
            consecutiveErrors = 0;
        } catch (LinkageError e) {
            halt("VexBot's API doesn't match what VexPad was built for: " + e, e);
            return;
        } catch (RuntimeException e) {
            log.error("VexPad tick failed", e);
            if (++consecutiveErrors >= MAX_CONSECUTIVE_ERRORS) {
                halt("it failed " + MAX_CONSECUTIVE_ERRORS + " ticks in a row (see the errors above)", null);
                return;
            }
        }
        if (now % 100 == 0 && registry.consumeDirty()) save();
    }

    public boolean isHalted() {
        return halted;
    }

    public String haltReason() {
        return haltReason;
    }

    private void halt(String why, Throwable t) {
        halted = true;
        haltReason = why;
        if (t != null) log.error("VexPad stopped: {}", why, t);
        else log.error("VexPad stopped: {}", why);
        log.error("Pads are paused and nothing will be spawned until the server restarts. Saved pads are not affected.");
    }

    public void save() {
        try {
            PadStorage.savePads(padsFile, registry.all());
        } catch (IOException e) {
            log.error("Could not save pads to {}: {}", padsFile, e.getMessage());
        }
    }

    public void stop() {
        save();
    }
}
