/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.familythreads;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.compat.OffThread;

/**
 * Village and Pillage Backport WorkstationIndex (2.9.2): onPopulated changes nested plain HashMaps that villager AI reads
 * on the server thread. A call from the worldgen thread runs on the server thread at its next tick.
 */
@Mixin(targets = "com.exiledradio.villagerbackport.job.WorkstationIndex", remap = false)
public abstract class WorkstationIndexMixin {

    @Shadow
    public static void onPopulated(net.minecraftforge.event.terraingen.PopulateChunkEvent.Post event) {
        throw new AssertionError();
    }

    @Inject(method = "onPopulated", at = @At("HEAD"), cancellable = true)
    private static void multicore$onPopulated(net.minecraftforge.event.terraingen.PopulateChunkEvent.Post event, CallbackInfo ci) {
        if (OffThread.later(() -> onPopulated(event))) {
            ci.cancel();
        }
    }
}
