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

import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeProvider;

/** On a terrain worker, the generator's world answers with the chunk's precomputed biome grids. */
@Mixin(World.class)
public abstract class WorldBiomeProviderMixin {

    @Inject(method = "getBiomeProvider", at = @At("HEAD"), cancellable = true)
    private void multicore$workerBiomes(CallbackInfoReturnable<BiomeProvider> cir) {
        BiomeProvider p = TerrainPipeline.workerBiomes();
        if (p != null) {
            cir.setReturnValue(p);
        }
    }
}
