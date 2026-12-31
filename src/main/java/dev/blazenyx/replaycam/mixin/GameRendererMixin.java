package dev.blazenyx.replaycam.mixin;

import dev.blazenyx.replaycam.Cinema;
import dev.blazenyx.replaycam.Exporter;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
public class GameRendererMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private void replaycam$before(DeltaTracker delta, boolean tick, CallbackInfo ci) {
        Cinema.frame();
        Exporter.beforeFrame();
    }

    // The world only: capturing here keeps the HUD and the progress screen out of the video.
    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void replaycam$after(DeltaTracker delta, CallbackInfo ci) {
        Exporter.afterFrame();
    }
}
