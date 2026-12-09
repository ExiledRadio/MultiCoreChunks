/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.uab;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.compat.uab.UpdateAquaticCompat;
import com.exiledradio.multicore.terrain.TerrainPipeline;

import net.minecraft.world.World;

/** Holds Update Aquatic's flowing-water note made while shaping, and makes it when the chunk is installed. */
@Mixin(targets = "com.exiledradio.updateaquaticbackport.ocean.OceanTerrain", remap = false)
public abstract class OceanTerrainMixin {

    @Inject(method = "noteFlowing", at = @At("HEAD"), cancellable = true)
    private static void multicore$holdWhileShaping(World world, int chunkX, int chunkZ, int[] positions, int count,
                                                   CallbackInfo ci) {
        if (count == 0 || !TerrainPipeline.shaping()) {
            return;
        }
        int[] copy = new int[count];
        System.arraycopy(positions, 0, copy, 0, count);
        TerrainPipeline.deferToInstall(() -> UpdateAquaticCompat.noteFlowing(world, chunkX, chunkZ, copy, count));
        ci.cancel();
    }
}
