/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.client;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.client.ChunkRateClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.network.play.server.SPacketChunkData;

/** client.chunkRateReport: the main thread's time per received chunk (the network thread only hands it over). */
@Mixin(NetHandlerPlayClient.class)
public abstract class ChunkDataTimingMixin {

    @Unique
    private long multicore$chunkStart;

    @Inject(method = "handleChunkData", at = @At("HEAD"))
    private void multicore$chunkStart(SPacketChunkData packet, CallbackInfo ci) {
        if (Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            multicore$chunkStart = System.nanoTime();
        }
    }

    @Inject(method = "handleChunkData", at = @At("RETURN"))
    private void multicore$chunkEnd(SPacketChunkData packet, CallbackInfo ci) {
        if (multicore$chunkStart != 0 && Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            ChunkRateClient.chunkHandled(System.nanoTime() - multicore$chunkStart);
            multicore$chunkStart = 0;
        }
    }
}
