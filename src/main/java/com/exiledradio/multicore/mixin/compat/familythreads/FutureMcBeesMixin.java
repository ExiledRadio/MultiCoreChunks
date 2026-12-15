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
 * Buzzy Bees Backport FutureMcBees (1.4.2): loaded() adds to a list outside its map lock that the world tick takes and
 * walks. A call from the worldgen thread runs on the server thread at its next tick.
 */
@Mixin(targets = "com.exiledradio.buzzybeesbackport.migrate.FutureMcBees", remap = false)
public abstract class FutureMcBeesMixin {

    @Shadow
    public static void loaded(net.minecraftforge.event.world.ChunkDataEvent.Load event) {
        throw new AssertionError();
    }

    @Inject(method = "loaded", at = @At("HEAD"), cancellable = true)
    private static void multicore$loaded(net.minecraftforge.event.world.ChunkDataEvent.Load event, CallbackInfo ci) {
        if (OffThread.later(() -> loaded(event))) {
            ci.cancel();
        }
    }
}
