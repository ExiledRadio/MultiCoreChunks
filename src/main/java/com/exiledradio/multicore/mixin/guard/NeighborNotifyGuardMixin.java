/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.guard;

import com.exiledradio.multicore.population.GeneratorGuard;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.world.BlockEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.EnumSet;

/** Neighbor notify events raised off the server thread are held and posted at commit (see GeneratorGuard.neighborNotify). */
@Mixin(value = ForgeEventFactory.class, remap = false)
public abstract class NeighborNotifyGuardMixin {

    @Inject(method = "onNeighborNotify", at = @At("HEAD"), cancellable = true, remap = false)
    private static void multicore$holdOffThread(World world, BlockPos pos, IBlockState state, EnumSet<EnumFacing> sides,
                                                boolean force, CallbackInfoReturnable<BlockEvent.NeighborNotifyEvent> cir) {
        if (GeneratorGuard.neighborNotify(world, pos, state, sides, force)) {
            cir.setReturnValue(new BlockEvent.NeighborNotifyEvent(world, pos, state, sides, force));
        }
    }
}
