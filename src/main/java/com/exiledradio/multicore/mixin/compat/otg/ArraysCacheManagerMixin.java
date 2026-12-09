/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.otg;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.pg85.otg.generator.biome.ArraysCache;

import com.exiledradio.multicore.compat.otg.OtgCompat;

/** Per-thread array caches for Multi-Core's shaping threads; OTG's 4-slot shared pool for everyone else. */
@Mixin(targets = "com.pg85.otg.generator.biome.ArraysCacheManager", remap = false)
public abstract class ArraysCacheManagerMixin {

    @Inject(method = "getCache", at = @At("HEAD"), cancellable = true)
    private static void multicore$ownCache(CallbackInfoReturnable<ArraysCache> cir) {
        if (OtgCompat.ownCaches()) {
            cir.setReturnValue(OtgCompat.takeCache());
        }
    }

    @Inject(method = "releaseCache", at = @At("HEAD"), cancellable = true)
    private static void multicore$releaseOwn(ArraysCache cache, CallbackInfo ci) {
        if (OtgCompat.releaseCache(cache)) {
            ci.cancel();
        }
    }
}
