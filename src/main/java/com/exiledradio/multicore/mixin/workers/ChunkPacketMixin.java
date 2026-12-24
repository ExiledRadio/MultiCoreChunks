/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.population.WorldgenThread;

import net.minecraft.network.play.server.SPacketChunkData;
import net.minecraft.world.chunk.Chunk;

/** worldgen.thread: no population writes in a chunk while a packet of it is built, whichever mod builds it. */
@Mixin(SPacketChunkData.class)
public abstract class ChunkPacketMixin {

    /** The first thing the constructor does with the chunk (a constructor's head can't be hooked). */
    @Inject(method = "calculateChunkSize", at = @At("HEAD"))
    private void multicore$start(Chunk chunk, boolean sky, int sections, CallbackInfoReturnable<Integer> cir) {
        WorldgenThread.packetStart(chunk);
    }

    @Inject(method = "<init>(Lnet/minecraft/world/chunk/Chunk;I)V", at = @At("RETURN"))
    private void multicore$done(Chunk chunk, int sections, CallbackInfo ci) {
        WorldgenThread.packetDone();
    }
}
