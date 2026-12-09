/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.terrain;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.terrain.ShapingHooks;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;

/** On a shaping thread, World.getBiome answers from that thread's chunk (see ShapingHooks). */
@Mixin(World.class)
public abstract class WorldGetBiomeMixin {

    @Inject(method = "getBiome", at = @At("HEAD"), cancellable = true)
    private void multicore$shapingBiome(BlockPos pos, CallbackInfoReturnable<Biome> cir) {
        Biome b = ShapingHooks.biome((World) (Object) this, pos);
        if (b != null) {
            cir.setReturnValue(b);
        }
    }
}
