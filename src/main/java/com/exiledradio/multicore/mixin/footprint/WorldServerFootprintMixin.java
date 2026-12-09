package com.exiledradio.multicore.mixin.footprint;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.debug.Footprint;

import net.minecraft.block.Block;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

/** debug.footprint: scheduled ticks asked for during population. */
@Mixin(WorldServer.class)
public abstract class WorldServerFootprintMixin {

    @Inject(method = "updateBlockTick", at = @At("HEAD"))
    private void multicore$footprintTick(BlockPos pos, Block block, int delay, int priority, CallbackInfo ci) {
        Footprint.tick((WorldServer) (Object) this);
    }

    @Inject(method = "scheduleBlockUpdate", at = @At("HEAD"))
    private void multicore$footprintBlockUpdate(BlockPos pos, Block block, int delay, int priority, CallbackInfo ci) {
        Footprint.tick((WorldServer) (Object) this);
    }
}
