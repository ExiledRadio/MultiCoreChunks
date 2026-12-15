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
 * Caves and Cliffs Backport WorldUpgrade (1.4.6): markDone writes a plain HashMap that the synchronized save() walks;
 * it is reached from chunk loads on the worldgen thread. Such a call runs on the server thread at its next tick.
 */
@Mixin(targets = "com.exiledradio.cavesandcliffsbackport.upgrade.WorldUpgrade", remap = false)
public abstract class WorldUpgradeMixin {

    @Shadow
    public abstract void markDone(int x, int z);

    @Inject(method = "markDone", at = @At("HEAD"), cancellable = true)
    private void multicore$markDone(int x, int z, CallbackInfo ci) {
        if (OffThread.later(() -> markDone(x, z))) {
            ci.cancel();
        }
    }
}
