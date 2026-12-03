package vexpad;

import java.util.concurrent.atomic.AtomicLong;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import vexpad.core.SuppressSnapshot;
import vexpad.mc.PadCommand;
import vexpad.mc.PadRuntime;

/** VexPad: spawn pads for VexBot. Server-side only; clients don't need it. */
public final class VexPadMod implements ModInitializer {
    public static final String MOD_ID = "vexpad";
    public static final Logger LOGGER = LoggerFactory.getLogger("VexPad");

    /** Broadcasts that passed through the chat hook / were dropped by it; shown by /vexbot vexpad status. */
    public static final AtomicLong MESSAGES_SEEN = new AtomicLong();
    public static final AtomicLong MESSAGES_HIDDEN = new AtomicLong();

    private static volatile PadRuntime runtime;

    public static PadRuntime runtime() {
        return runtime;
    }

    @Override
    public void onInitialize() {
        // Registered after VexBot's own callback (we depend on vexbot), so the "vexbot" node already exists.
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> PadCommand.register(dispatcher));

        ServerLifecycleEvents.SERVER_STARTED.register(server -> runtime = PadRuntime.start(server, LOGGER));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            PadRuntime rt = runtime;
            if (rt != null) rt.stop();
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> runtime = null);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            PadRuntime rt = runtime;
            if (rt != null) rt.tick();
        });
        LOGGER.info("VexPad loaded.");
    }

    /**
     * Called by the PlayerList mixin for every system broadcast.
     *
     * @return true if the message is a join/leave/death message of a bot that belongs to a pad with that message hidden
     */
    public static boolean shouldHide(Component message) {
        MESSAGES_SEEN.incrementAndGet();
        PadRuntime rt = runtime;
        if (rt == null) return false;
        SuppressSnapshot snap = rt.registry.snapshot();
        if (snap.isEmpty()) return false;
        if (!(message.getContents() instanceof TranslatableContents tc)) return false;
        Object[] args = tc.getArgs();
        if (args.length == 0) return false;
        Object first = args[0];
        String text = first instanceof Component c ? c.getString() : String.valueOf(first);
        boolean hide = snap.suppress(tc.getKey(), text);
        if (hide) MESSAGES_HIDDEN.incrementAndGet();
        return hide;
    }
}
