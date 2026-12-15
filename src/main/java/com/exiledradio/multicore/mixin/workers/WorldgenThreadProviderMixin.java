/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.population.WorldgenThread;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;

/** worldgen.thread (P8.3): a chunk a population on the worldgen thread leases is not saved or unloaded yet. */
@Mixin(ChunkProviderServer.class)
public abstract class WorldgenThreadProviderMixin {

    @Inject(method = "saveChunkData", at = @At("HEAD"), cancellable = true)
    private void multicore$holdSave(Chunk chunk, CallbackInfo ci) {
        if (WorldgenThread.skipSave(chunk)) {
            ci.cancel();
        }
    }

    @Inject(method = "saveChunks", at = @At("HEAD"))
    private void multicore$beforeSave(boolean all, CallbackInfoReturnable<Boolean> cir) {
        if (all) {
            com.exiledradio.multicore.population.Workers.beforeSave();
        }
    }

    @Inject(method = "provideChunk", at = @At("RETURN"))
    private void multicore$provided(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        WorldgenThread.serverProvideReturn();
    }

    @Inject(method = "loadChunk(II)Lnet/minecraft/world/chunk/Chunk;", at = @At("RETURN"))
    private void multicore$loaded(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        WorldgenThread.serverProvideReturn();
    }

    @Inject(method = "isChunkGeneratedAt", at = @At("HEAD"), cancellable = true)
    private void multicore$generatedAt(int x, int z, CallbackInfoReturnable<Boolean> cir) {
        Boolean b = com.exiledradio.multicore.population.GeneratorGuard.generatedAt((ChunkProviderServer) (Object) this, x, z);
        if (b != null) {
            cir.setReturnValue(b);
        }
    }

    /** Debug (debug.stats): who takes a queued chunk back off the unload queue. */
    @Inject(method = "getLoadedChunk", at = @At("HEAD"))
    private void multicore$unqueued(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        if (com.exiledradio.multicore.MultiCoreConfig.stats) {
            Chunk c = ((ChunkProviderServer) (Object) this).loadedChunks.get(net.minecraft.util.math.ChunkPos.asLong(x, z));
            if (c != null && c.unloadQueued) {
                com.exiledradio.multicore.debug.OrphanChunks.unqueued(c);
            }
        }
    }

    @Inject(method = "queueUnload", at = @At("HEAD"), cancellable = true)
    private void multicore$holdUnload(Chunk chunk, CallbackInfo ci) {
        if (WorldgenThread.skipUnload(chunk)) {
            ci.cancel();
        }
    }
}
