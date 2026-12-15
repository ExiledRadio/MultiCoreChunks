/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.nublight;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * Nether Update Backport's NetherLightRepair (1.4.2) keeps a plain per-world set of nether chunks to relight: its
 * PopulateChunkEvent.Post and ChunkEvent.Load handlers add to it and the server's world tick walks it. With the
 * worldgen thread those events fire off the server thread, and the set raced the tick (ConcurrentModificationException
 * in the tick loop, family soak in the Nether). A chunk queued from another thread waits in a concurrent queue and is
 * added on the server thread at the start of that world's next tick, so it is still relit.
 */
@Mixin(targets = "com.exiledradio.netherupdatebackport.biome.NetherLightRepair", remap = false)
public abstract class NetherLightRepairMixin {

    private static final Map<World, ConcurrentLinkedQueue<ChunkPos>> MULTICORE$OFF_THREAD = new WeakHashMap<>();

    @Shadow
    static void queue(World world, ChunkPos pos) {
        throw new AssertionError();
    }

    private static boolean multicore$serverThread(World world) {
        MinecraftServer server = world.getMinecraftServer();
        return server == null || server.isCallingFromMinecraftThread();
    }

    @Inject(method = "queue", at = @At("HEAD"), cancellable = true)
    private static void multicore$queueOffThread(World world, ChunkPos pos, CallbackInfo ci) {
        if (multicore$serverThread(world)) {
            return;
        }
        ConcurrentLinkedQueue<ChunkPos> queue;
        synchronized (MULTICORE$OFF_THREAD) {
            queue = MULTICORE$OFF_THREAD.computeIfAbsent(world, w -> new ConcurrentLinkedQueue<>());
        }
        queue.add(pos);
        ci.cancel();
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private static void multicore$takeQueued(TickEvent.WorldTickEvent event, CallbackInfo ci) {
        ConcurrentLinkedQueue<ChunkPos> queue;
        synchronized (MULTICORE$OFF_THREAD) {
            queue = MULTICORE$OFF_THREAD.get(event.world);
        }
        if (queue == null || !multicore$serverThread(event.world)) {
            return;
        }
        for (ChunkPos pos; (pos = queue.poll()) != null;) {
            queue(event.world, pos);
        }
    }
}
