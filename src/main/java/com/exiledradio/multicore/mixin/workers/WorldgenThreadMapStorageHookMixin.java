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

import com.exiledradio.multicore.population.GeneratorGuard;

import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldSavedData;

/** worldgen.thread (P8.3): loading or creating world data on the worldgen thread waits for a safe point. */
@Mixin(MapStorage.class)
public abstract class WorldgenThreadMapStorageHookMixin {

    @Inject(method = "getOrLoadData", at = @At("HEAD"))
    private void multicore$load(Class<? extends WorldSavedData> type, String key, CallbackInfoReturnable<WorldSavedData> cir) {
        GeneratorGuard.mapData(((WorldgenThreadMapStorageMixin) this).multicore$loaded().containsKey(key));
    }

    @Inject(method = "setData", at = @At("HEAD"))
    private void multicore$set(String key, WorldSavedData data, CallbackInfo ci) {
        GeneratorGuard.mapData(false);
    }

    /**
     * Saving world data writes each WorldSavedData's NBT, which the worldgen thread may be changing (structure data
     * keeps its tag live): a ConcurrentModificationException mid-write leaves a cut file. The thread pauses first.
     */
    @Inject(method = "saveAllData", at = @At("HEAD"))
    private void multicore$saveHead(CallbackInfo ci) {
        com.exiledradio.multicore.population.WorldgenThread.pauseForSave();
    }

    @Inject(method = "saveAllData", at = @At("RETURN"))
    private void multicore$saveReturn(CallbackInfo ci) {
        com.exiledradio.multicore.population.WorldgenThread.resumeAfterSave();
    }
}
