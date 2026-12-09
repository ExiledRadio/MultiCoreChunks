/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.alfheim;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.debug.LightStats;

import net.minecraft.world.EnumSkyBlock;

/** debug.lightStats only (P3 measurement): times each queue drain of Alfheim's engine and records who asked. */
@Mixin(targets = "dev.redstudio.alfheim.lighting.LightingEngine", remap = false)
public abstract class LightingEngineMixin {

    @Inject(method = "processLightUpdatesForType", at = @At("HEAD"))
    private void multicore$drainBegin(EnumSkyBlock type, CallbackInfo ci) {
        LightStats.begin(this, type);
    }

    @Inject(method = "processLightUpdatesForType", at = @At("RETURN"))
    private void multicore$drainEnd(EnumSkyBlock type, CallbackInfo ci) {
        LightStats.end();
    }
}
