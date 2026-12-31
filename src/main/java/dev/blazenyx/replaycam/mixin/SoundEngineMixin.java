package dev.blazenyx.replaycam.mixin;

import dev.blazenyx.replaycam.Cinema;
import dev.blazenyx.replaycam.Exporter;
import dev.blazenyx.replaycam.Recorder;
import dev.blazenyx.replaycam.Scene;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.sounds.SoundSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SoundEngine.class)
public class SoundEngineMixin {
    // While a clip is shown, live world sounds are muted so only recorded ones are heard.
    @Inject(method = "play", at = @At("HEAD"), cancellable = true)
    private void replaycam$mute(SoundInstance sound, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
        if ((Cinema.active() || Exporter.running()) && !Scene.playingSound()
                && !sound.isRelative() && sound.getSource() != SoundSource.MUSIC) {
            cir.setReturnValue(SoundEngine.PlayResult.NOT_STARTED);
        }
    }

    @Inject(method = "play", at = @At("RETURN"))
    private void replaycam$record(SoundInstance sound, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
        if (cir.getReturnValue() != SoundEngine.PlayResult.NOT_STARTED) Recorder.sound(sound);
    }
}
