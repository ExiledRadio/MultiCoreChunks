/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.checker;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.debug.WriteChecker;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

@Mixin(World.class)
public abstract class WorldMixin {

    @Inject(method = "setBlockState(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/state/IBlockState;I)Z", at = @At("HEAD"))
    private void multicore$checkSetBlockState(BlockPos pos, IBlockState state, int flags, CallbackInfoReturnable<Boolean> cir) {
        WriteChecker.check((World) (Object) this, "World.setBlockState");
    }

    @Inject(method = "spawnEntity", at = @At("HEAD"))
    private void multicore$checkSpawnEntity(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        WriteChecker.check((World) (Object) this, "World.spawnEntity");
    }

    @Inject(method = "setTileEntity", at = @At("HEAD"))
    private void multicore$checkSetTileEntity(BlockPos pos, TileEntity te, CallbackInfo ci) {
        WriteChecker.check((World) (Object) this, "World.setTileEntity");
    }

    @Inject(method = "removeTileEntity", at = @At("HEAD"))
    private void multicore$checkRemoveTileEntity(BlockPos pos, CallbackInfo ci) {
        WriteChecker.check((World) (Object) this, "World.removeTileEntity");
    }
}
