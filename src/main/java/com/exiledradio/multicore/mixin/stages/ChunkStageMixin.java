/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.stages;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.stages.Stages;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.IChunkGenerator;

/** worldgen.stages: see {@link Stages}. */
@Mixin(Chunk.class)
public abstract class ChunkStageMixin {

    @Inject(method = "populate(Lnet/minecraft/world/chunk/IChunkProvider;Lnet/minecraft/world/gen/IChunkGenerator;)V",
            at = @At("RETURN"))
    private void multicore$settle(IChunkProvider provider, IChunkGenerator generator, CallbackInfo ci) {
        Stages.afterPopulate((Chunk) (Object) this);
    }
}
