/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.terrain;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.terrain.TerrainPipeline;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkGeneratorHell;

/** The world's generator hands chunks the workers already shaped to the pipeline's finish step. */
@Mixin(ChunkGeneratorHell.class)
public abstract class ChunkGeneratorHellMixin {

    @Inject(method = "generateChunk", at = @At("HEAD"), cancellable = true)
    private void multicore$fromWorkers(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        Chunk c = TerrainPipeline.finish((ChunkGeneratorHell) (Object) this, x, z);
        if (c != null) {
            cir.setReturnValue(c);
        }
    }
}
