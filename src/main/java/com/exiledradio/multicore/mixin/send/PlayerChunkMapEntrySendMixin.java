/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.send;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.send.ChunkSendPacer;
import net.minecraft.server.management.PlayerChunkMapEntry;

/**
 * chunks.sendPacing: just before a chunk is marked sent (it exists, is populated and any stage hold has passed), the
 * pacer may hold it; the entry stays pending and is tried again next tick.
 */
@Mixin(PlayerChunkMapEntry.class)
public abstract class PlayerChunkMapEntrySendMixin {

    @Inject(method = "sendToPlayers", at = @At(value = "FIELD",
            target = "Lnet/minecraft/server/management/PlayerChunkMapEntry;sentToPlayers:Z", opcode = org.objectweb.asm.Opcodes.PUTFIELD),
            cancellable = true)
    private void multicore$pace(CallbackInfoReturnable<Boolean> cir) {
        if (ChunkSendPacer.holdFirstSend(((PlayerChunkMapEntrySendAccessor) this).multicore$players())) {
            cir.setReturnValue(false);
        }
    }
}
