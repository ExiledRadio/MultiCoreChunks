/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.population.GeneratorGuard;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;

/** worldgen.parallel (P7 W1): a population job's light checks are held for the server. */
@Mixin(World.class)
public abstract class WorldWorkersMixin {

    @Inject(method = "checkLightFor", at = @At("HEAD"), cancellable = true)
    private void multicore$holdLight(EnumSkyBlock type, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (GeneratorGuard.light((World) (Object) this, type, pos)) {
            cir.setReturnValue(true);
        }
    }
}
