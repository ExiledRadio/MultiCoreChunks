/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.familythreads;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.population.WorldgenThread;

/**
 * Caves and Cliffs Backport ModernGenerator (1.5.2): in an old world, upgradeChunk makes the part below y 0 of a chunk as
 * the server loads it, with the same section writer and pipeline the worldgen thread makes new chunks with. Both at once
 * mixed up their blocks or crashed the server ("The value 50 is not in the specified inclusive range of 0 to 15").
 */
@Mixin(targets = "com.exiledradio.cavesandcliffsbackport.terrain.ModernGenerator", remap = false)
public abstract class ModernGeneratorMixin {

    @Inject(method = "upgradeChunk", at = @At("HEAD"), require = 0)
    private void multicore$upgradeStart(CallbackInfoReturnable<Boolean> cir) {
        WorldgenThread.generatorStart();
    }

    @Inject(method = "upgradeChunk", at = @At("RETURN"), require = 0)
    private void multicore$upgradeDone(CallbackInfoReturnable<Boolean> cir) {
        WorldgenThread.generatorDone();
    }
}
