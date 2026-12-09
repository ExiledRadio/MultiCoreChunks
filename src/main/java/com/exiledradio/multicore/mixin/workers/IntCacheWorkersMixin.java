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

import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.population.GeneratorGuard;
import com.exiledradio.multicore.population.WorldgenBiomes;
import com.exiledradio.multicore.population.WorldgenThread;

import net.minecraft.world.gen.layer.IntCache;

/**
 * worldgen.parallel (P7 W1): GenLayer's int cache is one for every thread; a job using it outside the populate lock
 * stops. worldgen.threadBiomes: once past that check, the worldgen thread takes arrays from its own pool.
 */
@Mixin(IntCache.class)
public abstract class IntCacheWorkersMixin {

    @Inject(method = "getIntCache", at = @At("HEAD"), cancellable = true)
    private static void multicore$shared(int size, CallbackInfoReturnable<int[]> cir) {
        GeneratorGuard.shared("GenLayer int cache");
        if (MultiCoreConfig.worldgenThreadBiomes && WorldgenThread.onWorldgenThread()) {
            cir.setReturnValue(WorldgenBiomes.intCache(size));
        }
    }

    @Inject(method = "resetIntCache", at = @At("HEAD"), cancellable = true)
    private static void multicore$reset(CallbackInfo ci) {
        if (MultiCoreConfig.worldgenThreadBiomes && WorldgenThread.onWorldgenThread()) {
            WorldgenBiomes.resetIntCache();
            ci.cancel();
        }
    }
}
