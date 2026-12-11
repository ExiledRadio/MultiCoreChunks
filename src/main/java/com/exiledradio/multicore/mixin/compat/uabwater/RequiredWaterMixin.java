/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.uabwater;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/**
 * Update Aquatic's RequiredWater keeps a plain per-world set that check() fills and the server's world tick empties
 * ("server thread only"). Kelp and seagrass placed while a chunk is populated on the worldgen thread or a population
 * worker call check() too, and the set raced the server's flush (ArrayIndexOutOfBoundsException in the tick loop,
 * backport family pregen). A check from another thread waits in a concurrent queue and is made on the server thread
 * at the start of that world's next flush, so it is still done once its tick is over.
 */
@Mixin(targets = "com.exiledradio.updateaquaticbackport.common.RequiredWater", remap = false)
public abstract class RequiredWaterMixin {

    private static final Map<World, ConcurrentLinkedQueue<BlockPos>> MULTICORE$OFF_THREAD = new WeakHashMap<>();

    private static boolean multicore$serverThread(World world) {
        MinecraftServer server = world.getMinecraftServer();
        return server == null || server.isCallingFromMinecraftThread();
    }

    @Inject(method = "check", at = @At("HEAD"), cancellable = true)
    private static void multicore$queueOffThread(World world, BlockPos pos, CallbackInfo ci) {
        if (multicore$serverThread(world)) {
            return;
        }
        ConcurrentLinkedQueue<BlockPos> queue;
        synchronized (MULTICORE$OFF_THREAD) {
            queue = MULTICORE$OFF_THREAD.computeIfAbsent(world, w -> new ConcurrentLinkedQueue<>());
        }
        queue.add(pos.toImmutable());
        ci.cancel();
    }

    @Inject(method = "flush", at = @At("HEAD"))
    private static void multicore$takeQueued(World world, CallbackInfoReturnable<Integer> cir) {
        ConcurrentLinkedQueue<BlockPos> queue;
        synchronized (MULTICORE$OFF_THREAD) {
            queue = MULTICORE$OFF_THREAD.get(world);
        }
        if (queue == null || !multicore$serverThread(world)) {
            return;
        }
        for (BlockPos pos; (pos = queue.poll()) != null;) {
            com.exiledradio.updateaquaticbackport.common.RequiredWater.check(world, pos);
        }
    }
}
