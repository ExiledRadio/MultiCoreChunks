package com.exiledradio.multicore.mixin.population;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.population.NotifyGate;

import net.minecraft.block.Block;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** population.skipUngeneratedNotify: see {@link NotifyGate}. */
@Mixin(World.class)
public abstract class WorldNotifyMixin {

    @Inject(method = "neighborChanged", at = @At("HEAD"), cancellable = true)
    private void multicore$skipUngenerated(BlockPos pos, Block block, BlockPos fromPos, CallbackInfo ci) {
        if (NotifyGate.skip((World) (Object) this, pos)) {
            ci.cancel();
        }
    }

    @Inject(method = "observedNeighborChanged", at = @At("HEAD"), cancellable = true)
    private void multicore$skipUngeneratedObserver(BlockPos pos, Block block, BlockPos fromPos, CallbackInfo ci) {
        if (NotifyGate.skip((World) (Object) this, pos)) {
            ci.cancel();
        }
    }
}
