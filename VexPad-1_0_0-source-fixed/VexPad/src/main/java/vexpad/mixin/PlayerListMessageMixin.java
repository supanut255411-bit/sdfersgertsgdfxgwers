package vexpad.mixin;

import net.minecraft.network.chat.Component;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import vexpad.VexPadMod;

/**
 * Drops join / leave / death broadcasts of pad bots whose pad has that message hidden.
 *
 * <p>Same target VexBot's own silent-join mixin uses ({@code broadcastSystemMessage(Component, boolean)}). A plain
 * HEAD injection is used (no redirect), so the two mods can't conflict over the call site.
 */
@Mixin(PlayerList.class)
public abstract class PlayerListMessageMixin {
    @Inject(method = "broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V", at = @At("HEAD"), cancellable = true)
    private void vexpad$hidePadBotMessages(Component message, boolean overlay, CallbackInfo ci) {
        if (VexPadMod.shouldHide(message)) ci.cancel();
    }
}
