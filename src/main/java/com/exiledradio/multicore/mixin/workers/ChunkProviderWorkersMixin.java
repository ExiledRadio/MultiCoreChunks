/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.population.GeneratorGuard;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;

/** worldgen.parallel (P7 W1): a population job looking at a loaded chunk outside its lease stops. */
@Mixin(ChunkProviderServer.class)
public abstract class ChunkProviderWorkersMixin {

    @Inject(method = "getLoadedChunk", at = @At("HEAD"), cancellable = true)
    private void multicore$lease(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        Object c = GeneratorGuard.loadedLease((ChunkProviderServer) (Object) this, x, z);
        if (c != GeneratorGuard.GO_ON) {
            cir.setReturnValue((Chunk) c);
        }
    }
}
