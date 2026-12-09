/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.items;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.items.ChunkChanges;

import net.minecraft.block.state.IBlockState;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;

/** entities.itemRestCache: a chunk's change counter, see {@link com.exiledradio.multicore.items.ItemRestCache}. */
@Mixin(Chunk.class)
public abstract class ChunkMixin implements ChunkChanges {

    @Unique
    private int multicore$changes;

    @Override
    public int multicore$changes() {
        return this.multicore$changes;
    }

    @Override
    public void multicore$changed() {
        this.multicore$changes++;
    }

    @Inject(method = "setBlockState", at = @At("HEAD"))
    private void multicore$setBlockState(BlockPos pos, IBlockState state, CallbackInfoReturnable<IBlockState> cir) {
        this.multicore$changes++;
    }

    @Inject(method = "addTileEntity(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/tileentity/TileEntity;)V", at = @At("HEAD"))
    private void multicore$addTileEntity(BlockPos pos, TileEntity te, CallbackInfo ci) {
        this.multicore$changes++;
    }

    @Inject(method = "removeTileEntity", at = @At("HEAD"))
    private void multicore$removeTileEntity(BlockPos pos, CallbackInfo ci) {
        this.multicore$changes++;
    }
}
