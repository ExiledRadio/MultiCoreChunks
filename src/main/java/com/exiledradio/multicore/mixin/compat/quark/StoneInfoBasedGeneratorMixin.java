/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.quark;

import java.util.Random;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.compat.quark.QuarkStoneClusters;

import vazkii.quark.world.world.StoneInfoBasedGenerator;

/** population.quarkStoneClusters: see {@link QuarkStoneClusters}. Quark RotN r1.6-192. */
@Mixin(targets = "vazkii.quark.world.world.StoneInfoBasedGenerator", remap = false)
public abstract class StoneInfoBasedGeneratorMixin {

    @Inject(method = "generateChunkPart", at = @At("HEAD"), cancellable = true)
    private void multicore$boxLoop(BlockPos src, Random random, int chunkX, int chunkZ, World world, CallbackInfo ci) {
        if (QuarkStoneClusters.run((StoneInfoBasedGenerator) (Object) this, src, chunkX, chunkZ, world)) {
            ci.cancel();
        }
    }
}
