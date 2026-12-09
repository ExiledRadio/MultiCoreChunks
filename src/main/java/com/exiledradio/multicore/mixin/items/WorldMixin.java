/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.items;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.items.ItemRestCache;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** entities.itemRestCache: a block update (what block entities send when their data changes) counts as a change. */
@Mixin(World.class)
public abstract class WorldMixin {

    @Inject(method = "notifyBlockUpdate", at = @At("HEAD"))
    private void multicore$notifyBlockUpdate(BlockPos pos, IBlockState oldState, IBlockState newState, int flags, CallbackInfo ci) {
        ItemRestCache.blockUpdate((World) (Object) this, pos);
    }
}
