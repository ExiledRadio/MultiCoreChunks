/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.checker;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.debug.WriteChecker;

import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;

/** Chunk requests that may load or generate: both mutate the provider's loaded-chunk map. */
@Mixin(ChunkProviderServer.class)
public abstract class ChunkProviderServerMixin {

    @Inject(method = "provideChunk", at = @At("HEAD"))
    private void multicore$checkProvide(int x, int z, CallbackInfoReturnable<Chunk> cir) {
        WriteChecker.checkServer(((ChunkProviderServer) (Object) this).world.getMinecraftServer(), "ChunkProviderServer.provideChunk");
    }

    @Inject(method = "loadChunk(IILjava/lang/Runnable;)Lnet/minecraft/world/chunk/Chunk;", at = @At("HEAD"), remap = false)
    private void multicore$checkLoad(int x, int z, Runnable runnable, CallbackInfoReturnable<Chunk> cir) {
        WriteChecker.checkServer(((ChunkProviderServer) (Object) this).world.getMinecraftServer(), "ChunkProviderServer.loadChunk");
    }
}
