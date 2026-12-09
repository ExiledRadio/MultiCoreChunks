/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.iceandfire;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.Log;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * population.iceAndFireCaveNoUpdates (off by default; Ice and Fire 2.0.9): a dragon cave's blocks (the stone shell,
 * the carved air, the ores, the gold piles) are placed without telling their neighbors (flag 2 instead of 3), as
 * modern Minecraft's generation places blocks. Neighbors such as gravel or water do not react to the cave.
 */
@Mixin(targets = "com.github.alexthe666.iceandfire.structures.WorldGenDragonCave", remap = false)
public abstract class WorldGenDragonCaveMixin {

    private static int multicore$logged;

    /** The first caves' spots, for checking what the cave looks like (tests). */
    @Inject(method = "func_180709_b", at = @At("HEAD"))
    private void multicore$where(World world, java.util.Random rand, BlockPos pos, CallbackInfoReturnable<Boolean> ci) {
        if (multicore$logged < 8) {
            multicore$logged++;
            Log.LOGGER.info("Multi-Core: Ice and Fire dragon cave placed without neighbor updates at {}", pos);
        }
    }

    @Redirect(method = {"func_180709_b", "setOres", "setGoldPile"}, require = 3, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/World;func_180501_a(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/state/IBlockState;I)Z"))
    private boolean multicore$noUpdates(World world, BlockPos pos, IBlockState state, int flags) {
        return world.setBlockState(pos, state, flags == 3 ? 2 : flags);
    }
}
