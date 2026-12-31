package dev.blazenyx.replaycam.mixin;

import dev.blazenyx.replaycam.Recorder;
import dev.blazenyx.replaycam.Scene;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
public class LevelMixin {
    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"))
    private void replaycam$record(BlockPos pos, BlockState state, int flags, int depth, CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof ClientLevel level) {
            Scene.realChange(level, pos, state);
            Recorder.blockChanged(level, pos, level.getBlockState(pos), state);
        }
    }
}
