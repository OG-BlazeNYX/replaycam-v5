package dev.blazenyx.replaycam.mixin;

import dev.blazenyx.replaycam.Scene;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractClientPlayer.class)
public class PlayerSkinMixin {
    @Inject(method = "getPlayerInfo", at = @At("HEAD"), cancellable = true)
    private void replaycam$skin(CallbackInfoReturnable<PlayerInfo> cir) {
        PlayerInfo info = Scene.info(this);
        if (info != null) cir.setReturnValue(info);
    }

    // Object avoids naming the skin class; Java erases the type here.
    @Inject(method = "getSkin", at = @At("HEAD"), cancellable = true)
    private void replaycam$sameSkin(CallbackInfoReturnable<Object> cir) {
        AbstractClientPlayer real = Scene.original(this);
        if (real != null) cir.setReturnValue(real.getSkin());
    }
}
