package dev.blazenyx.replaycam.mixin;

import dev.blazenyx.replaycam.Scene;
import net.minecraft.world.entity.WalkAnimationState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Moves the legs of ghosts, which are placed each frame and so never "walk" by themselves. */
@Mixin(WalkAnimationState.class)
public class WalkAnimationMixin {
    @Inject(method = "position(F)F", at = @At("HEAD"), cancellable = true)
    private void replaycam$position(float partial, CallbackInfoReturnable<Float> cir) {
        float[] legs = Scene.legs(this);
        if (legs != null) cir.setReturnValue(legs[0]);
    }

    @Inject(method = "speed(F)F", at = @At("HEAD"), cancellable = true)
    private void replaycam$speed(float partial, CallbackInfoReturnable<Float> cir) {
        float[] legs = Scene.legs(this);
        if (legs != null) cir.setReturnValue(Math.min(1, legs[1]));
    }
}
