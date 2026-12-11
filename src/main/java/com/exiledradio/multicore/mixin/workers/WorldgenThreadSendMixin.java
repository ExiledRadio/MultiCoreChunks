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

import net.minecraft.server.management.PlayerChunkMapEntry;

/**
 * worldgen.thread: a whole-chunk packet is not built from a chunk a population leases. The lease includes a margin
 * ring of chunks players may already see, and the worldgen thread writes them while the server would read them for
 * the packet (Dregora: "writerIndex exceeds maxCapacity" in SPacketChunkData, the chunk grew while it was written).
 * Leases are taken on the server thread, so a chunk not leased when the packet starts stays unwritten until it ends.
 */
@Mixin(PlayerChunkMapEntry.class)
public abstract class WorldgenThreadSendMixin {

    /** The first send waits (sendToPlayers returning false is retried each tick). */
    @Inject(method = "sendToPlayers", at = @At("HEAD"), cancellable = true)
    private void multicore$holdLeasedSend(CallbackInfoReturnable<Boolean> cir) {
        PlayerChunkMapEntry e = (PlayerChunkMapEntry) (Object) this;
        if (!e.isSentToPlayers() && WorldgenThread.holdPacket(e.getChunk())) {
            cir.setReturnValue(false);
        }
    }

    /** Enough changes to resend the whole chunk: the update waits for the next tick, its changes kept. */
    @Inject(method = "update", at = @At("HEAD"), cancellable = true)
    private void multicore$holdLeasedResend(CallbackInfo ci) {
        PlayerChunkMapEntry e = (PlayerChunkMapEntry) (Object) this;
        WorldgenThreadEntryAccessor a = (WorldgenThreadEntryAccessor) this;
        if (e.isSentToPlayers() && a.multicore$changes() >= net.minecraftforge.common.ForgeModContainer.clumpingThreshold
                && WorldgenThread.holdPacket(e.getChunk())) {
            WorldgenThread.heldUpdate(a.multicore$playerChunkMap(), e);
            ci.cancel();
        }
    }
}
