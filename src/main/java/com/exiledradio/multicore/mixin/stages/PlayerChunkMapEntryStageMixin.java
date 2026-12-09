/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.stages;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.stages.Stages;

import net.minecraft.server.management.PlayerChunkMapEntry;

/** worldgen.stages: a chunk's first send waits until it is settled. */
@Mixin(PlayerChunkMapEntry.class)
public abstract class PlayerChunkMapEntryStageMixin {

    @Inject(method = "sendToPlayers", at = @At("HEAD"), cancellable = true)
    private void multicore$holdUnsettled(CallbackInfoReturnable<Boolean> cir) {
        if (Stages.holdSend((PlayerChunkMapEntry) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
