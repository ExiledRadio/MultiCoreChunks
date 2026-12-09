/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.population.WorldgenThread;

import net.minecraft.server.management.PlayerChunkMapEntry;

/**
 * worldgen.threadGenerate (P8): a player's chunk that must be generated is queued on the worldgen thread and the
 * entry waits (as it does for an async disk load); once generated, vanilla's provideChunk takes it.
 */
@Mixin(PlayerChunkMapEntry.class)
public abstract class WorldgenThreadEntryMixin {

    @Inject(method = "providePlayerChunk", at = @At("HEAD"), cancellable = true)
    private void multicore$generateAhead(boolean canGenerate, CallbackInfoReturnable<Boolean> cir) {
        if (!canGenerate || !WorldgenThread.generating()) {
            return;
        }
        PlayerChunkMapEntry e = (PlayerChunkMapEntry) (Object) this;
        WorldgenThreadEntryAccessor a = (WorldgenThreadEntryAccessor) this;
        if (!a.multicore$loading() && e.getChunk() == null
                && WorldgenThread.holdForGeneration(a.multicore$playerChunkMap().getWorldServer(), e.getPos().x, e.getPos().z)) {
            cir.setReturnValue(false);
        }
    }
}
