/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.otg;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.pg85.otg.forge.world.ForgeWorld;
import com.pg85.otg.generator.biome.BiomeGenerator;

import com.exiledradio.multicore.compat.otg.OtgWorkerView;

/**
 * While a chunk is shaped (worker, or inline), OTG's world answers with that thread's own biome layer copy and its
 * own ChunkProviderOTG's surface noise, instead of the world's shared, memoizing ones.
 */
@Mixin(value = ForgeWorld.class, remap = false)
public abstract class ForgeWorldMixin {

    @Inject(method = "getBiomeGenerator", at = @At("HEAD"), cancellable = true)
    private void multicore$workerBiomes(CallbackInfoReturnable<BiomeGenerator> cir) {
        BiomeGenerator b = OtgWorkerView.biomes((ForgeWorld) (Object) this);
        if (b != null) {
            cir.setReturnValue(b);
        }
    }

    @Inject(method = "getBiomeBlocksNoiseValue", at = @At("HEAD"), cancellable = true)
    private void multicore$workerNoise(int x, int z, CallbackInfoReturnable<Double> cir) {
        if (OtgWorkerView.active((ForgeWorld) (Object) this)) {
            cir.setReturnValue(OtgWorkerView.biomeBlocksNoise(x, z));
        }
    }
}
