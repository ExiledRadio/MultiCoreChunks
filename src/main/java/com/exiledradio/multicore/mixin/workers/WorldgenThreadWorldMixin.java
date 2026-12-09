/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import java.util.List;

import com.google.common.base.Predicate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.population.GeneratorGuard;
import com.exiledradio.multicore.population.WorldgenThread;

import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;

/** worldgen.thread (P8.3): entity searches from the worldgen thread wait for a safe point. */
@Mixin(World.class)
public abstract class WorldgenThreadWorldMixin {

    @Inject(method = "getEntitiesWithinAABB(Ljava/lang/Class;Lnet/minecraft/util/math/AxisAlignedBB;Lcom/google/common/base/Predicate;)Ljava/util/List;",
            at = @At("HEAD"))
    private <T extends Entity> void multicore$entities(Class<? extends T> type, AxisAlignedBB box, Predicate<? super T> filter,
                                                       CallbackInfoReturnable<List<T>> cir) {
        GeneratorGuard.entities();
    }

    @Inject(method = "getEntitiesInAABBexcluding", at = @At("HEAD"))
    private void multicore$entitiesExcluding(Entity except, AxisAlignedBB box, Predicate<? super Entity> filter,
                                             CallbackInfoReturnable<List<Entity>> cir) {
        GeneratorGuard.entities();
    }

    /** Forge's block snapshot capture is one list per world, the server's: never from the worldgen thread. */
    @Redirect(method = "setBlockState(Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/state/IBlockState;I)Z",
            at = @At(value = "FIELD", target = "Lnet/minecraft/world/World;captureBlockSnapshots:Z", opcode = Opcodes.GETFIELD,
                    remap = false))
    private boolean multicore$capture(World world) {
        return world.captureBlockSnapshots && !WorldgenThread.onWorldgenThread();
    }
}
