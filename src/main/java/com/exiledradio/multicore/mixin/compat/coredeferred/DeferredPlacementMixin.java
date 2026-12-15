/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.coredeferred;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

/**
 * Backport Core's DeferredPlacement (1.8.1, and 1.9.0 as of 835008b1) fills its queue without a lock, and the server's flush walks the same
 * set at the end of each tick. Generators run by Multi-Core's worldgen thread or population workers queue from there,
 * which crashed the tick loop (ConcurrentModificationException in DeferredPlacement.flush, Dregora). Work queued off the
 * server thread waits here and is queued on the server thread at the start of that world's next flush.
 */
@Mixin(targets = "com.exiledradio.backportcore.worldgen.DeferredPlacement", remap = false)
public abstract class DeferredPlacementMixin {

    private static final Map<World, ConcurrentLinkedQueue<Object[]>> MULTICORE$OFF_THREAD = new WeakHashMap<>();

    @Shadow
    public static void queue(World world, ResourceLocation id, BlockPos min, BlockPos max, NBTTagCompound data) {
        throw new AssertionError();
    }

    @Shadow
    private static void touch(World world, int cx, int cz) {
        throw new AssertionError();
    }

    /** touch() from its generator and chunk loads writes the same plain sets: off the server thread it waits a tick. */
    @Inject(method = "touch", at = @At("HEAD"), cancellable = true)
    private static void multicore$touchOffThread(World world, int cx, int cz, CallbackInfo ci) {
        if (com.exiledradio.multicore.compat.OffThread.later(() -> touch(world, cx, cz))) {
            ci.cancel();
        }
    }

    private static boolean multicore$serverThread(World world) {
        MinecraftServer server = world.getMinecraftServer();
        return server == null || server.isCallingFromMinecraftThread();
    }

    @Inject(method = "queue(Lnet/minecraft/world/World;Lnet/minecraft/util/ResourceLocation;Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/nbt/NBTTagCompound;)V",
            at = @At("HEAD"), cancellable = true)
    private static void multicore$queueOffThread(World world, ResourceLocation id, BlockPos min, BlockPos max,
                                                 NBTTagCompound data, CallbackInfo ci) {
        if (!(world instanceof WorldServer) || multicore$serverThread(world)) {
            return;
        }
        ConcurrentLinkedQueue<Object[]> queue;
        synchronized (MULTICORE$OFF_THREAD) {
            queue = MULTICORE$OFF_THREAD.computeIfAbsent(world, w -> new ConcurrentLinkedQueue<>());
        }
        queue.add(new Object[] {id, min.toImmutable(), max.toImmutable(), data.copy()});
        ci.cancel();
    }

    @Inject(method = "flush(Lnet/minecraft/world/WorldServer;)I", at = @At("HEAD"))
    private static void multicore$takeQueued(WorldServer world, CallbackInfoReturnable<Integer> cir) {
        ConcurrentLinkedQueue<Object[]> queue;
        synchronized (MULTICORE$OFF_THREAD) {
            queue = MULTICORE$OFF_THREAD.get(world);
        }
        if (queue == null || !multicore$serverThread(world)) {
            return;
        }
        for (Object[] e; (e = queue.poll()) != null;) {
            queue(world, (ResourceLocation) e[0], (BlockPos) e[1], (BlockPos) e[2], (NBTTagCompound) e[3]);
        }
    }
}
