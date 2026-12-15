/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.familythreads;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.compat.OffThread;

/**
 * Caves and Cliffs Backport DeepslateLayer (1.4.6): STATES is a plain WeakHashMap ("server thread only") that chunk data
 * loads, chunk loads and its world generator write and a sweep every 200 ticks walks. Calls from the worldgen thread
 * run on the server thread at its next tick.
 */
@Mixin(targets = "com.exiledradio.cavesandcliffsbackport.deepslate.DeepslateLayer", remap = false)
public abstract class DeepslateLayerMixin {

    @Shadow
    public static void dataLoad(net.minecraftforge.event.world.ChunkDataEvent.Load event) {
        throw new AssertionError();
    }

    @Shadow
    public static void load(net.minecraftforge.event.world.ChunkEvent.Load event) {
        throw new AssertionError();
    }

    @Shadow
    public abstract void generate(java.util.Random random, int chunkX, int chunkZ, net.minecraft.world.World world,
            net.minecraft.world.gen.IChunkGenerator generator, net.minecraft.world.chunk.IChunkProvider provider);

    @Inject(method = "dataLoad", at = @At("HEAD"), cancellable = true)
    private static void multicore$dataLoad(net.minecraftforge.event.world.ChunkDataEvent.Load event, CallbackInfo ci) {
        if (OffThread.later(() -> dataLoad(event))) {
            ci.cancel();
        }
    }

    @Inject(method = "load", at = @At("HEAD"), cancellable = true)
    private static void multicore$load(net.minecraftforge.event.world.ChunkEvent.Load event, CallbackInfo ci) {
        if (OffThread.later(() -> load(event))) {
            ci.cancel();
        }
    }

    @Inject(method = "generate", at = @At("HEAD"), cancellable = true)
    private void multicore$generate(java.util.Random random, int chunkX, int chunkZ, net.minecraft.world.World world,
            net.minecraft.world.gen.IChunkGenerator generator, net.minecraft.world.chunk.IChunkProvider provider, CallbackInfo ci) {
        if (OffThread.later(() -> generate(random, chunkX, chunkZ, world, generator, provider))) {
            ci.cancel();
        }
    }
}
