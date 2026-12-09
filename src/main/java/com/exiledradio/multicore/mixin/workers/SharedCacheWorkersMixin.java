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

import net.minecraft.world.biome.BiomeCache;

/** worldgen.parallel (P7 W1): the biome cache is shared; a job using it outside the populate lock stops. */
@Mixin(BiomeCache.class)
public abstract class SharedCacheWorkersMixin {

    @Inject(method = "getEntry", at = @At("HEAD"))
    private void multicore$shared(int x, int z, CallbackInfoReturnable<?> cir) {
        GeneratorGuard.shared("biome cache");
    }
}
