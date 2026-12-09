/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.otg;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.pg85.otg.forge.generator.OTGChunkGenerator;

import com.exiledradio.multicore.compat.otg.OtgPipeline;

import net.minecraft.world.chunk.Chunk;

/** OTG's generateChunk (shipped with its SRG name) takes chunks the workers shaped. */
@Mixin(value = OTGChunkGenerator.class, remap = false)
public abstract class OTGChunkGeneratorMixin {

    @Inject(method = "func_185932_a", at = @At("HEAD"), cancellable = true)
    private void multicore$fromWorkers(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        Chunk c = OtgPipeline.finish((OTGChunkGenerator) (Object) this, x, z);
        if (c != null) {
            cir.setReturnValue(c);
        }
    }
}
