/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import java.util.concurrent.Callable;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.google.common.util.concurrent.ListenableFuture;

import net.minecraft.server.MinecraftServer;

import com.exiledradio.multicore.population.WorldgenThread;

/**
 * worldgen.thread: 1.12 runs the server's tasks while it holds the lock of their queue. A task that waits for the running
 * population (it writes into a chunk that population writes) then waits for a thread that itself waits for that lock, as soon
 * as the population hands the server a task: both stood still until worldgen.stuckSeconds. Tasks from the worldgen thread go
 * to a queue without such a lock, run at the start of the next tick.
 */
@Mixin(MinecraftServer.class)
public abstract class WorldgenThreadTasksMixin {

    @Inject(method = "callFromMainThread", at = @At("HEAD"), cancellable = true)
    private <V> void multicore$ownQueue(Callable<V> call, CallbackInfoReturnable<ListenableFuture<V>> cir) {
        if (call != null && WorldgenThread.onWorldgenThread()) {
            cir.setReturnValue(WorldgenThread.task(call));
        }
    }
}
