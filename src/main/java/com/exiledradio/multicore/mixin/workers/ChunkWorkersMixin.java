/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.population.Workers;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.IChunkGenerator;

/** worldgen.parallel (P7 W1): populations queue for the workers; see {@link Workers}. */
@Mixin(Chunk.class)
public abstract class ChunkWorkersMixin {

    @Inject(method = "populate(Lnet/minecraft/world/gen/IChunkGenerator;)V", at = @At("HEAD"), cancellable = true)
    private void multicore$queue(IChunkGenerator generator, CallbackInfo ci) {
        if (Workers.defer((Chunk) (Object) this, generator)) {
            ci.cancel();
        }
    }

    @Inject(method = "populate(Lnet/minecraft/world/chunk/IChunkProvider;Lnet/minecraft/world/gen/IChunkGenerator;)V",
            at = @At("RETURN"))
    private void multicore$full(IChunkProvider provider, IChunkGenerator generator, CallbackInfo ci) {
        Workers.afterLoad(((Chunk) (Object) this).getWorld());
    }
}
