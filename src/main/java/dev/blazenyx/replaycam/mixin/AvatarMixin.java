package dev.blazenyx.replaycam.mixin;

import dev.blazenyx.replaycam.Scene;
import net.minecraft.world.entity.Avatar;
import net.minecraft.world.entity.player.PlayerModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Avatar.class)
public class AvatarMixin {
    @Inject(method = "isModelPartShown", at = @At("HEAD"), cancellable = true)
    private void replaycam$layers(PlayerModelPart part, CallbackInfoReturnable<Boolean> cir) {
        Integer parts = Scene.parts(this);
        if (parts != null) cir.setReturnValue((parts & (1 << part.ordinal())) != 0);
    }
}
