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

import net.minecraft.entity.Entity;

/**
 * Tricky Trials 1.4.0 and older, FarmAnimals.tell: tells players a farm animal's variant from whatever thread set it. From
 * the worldgen thread it runs on the server thread at its next tick, with the variant it has by then, as 1.4.1 does itself.
 */
@Mixin(targets = "com.exiledradio.trickytrialsbackport.animals.FarmAnimals", remap = false)
public abstract class FarmAnimalsMixin {

    @Shadow
    private static void tell(Entity e, String id) {
        throw new AssertionError();
    }

    @Shadow
    public static String variantId(Entity e) {
        throw new AssertionError();
    }

    @Inject(method = "tell", at = @At("HEAD"), cancellable = true)
    private static void multicore$tell(Entity e, String id, CallbackInfo ci) {
        if (OffThread.later(() -> tell(e, variantId(e)))) {
            ci.cancel();
        }
    }
}
