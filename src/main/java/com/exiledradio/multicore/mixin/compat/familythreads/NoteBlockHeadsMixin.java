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
 * Trails and Tales Backport NoteBlockHeads (1.2.2): onChunkLoad fills a plain per-world set that the world tick walks
 * and clears. A call from the worldgen thread runs on the server thread at its next tick.
 */
@Mixin(targets = "com.exiledradio.trailsandtalesbackport.heads.NoteBlockHeads", remap = false)
public abstract class NoteBlockHeadsMixin {

    @Shadow
    public static void onChunkLoad(net.minecraftforge.event.world.ChunkEvent.Load event) {
        throw new AssertionError();
    }

    @Inject(method = "onChunkLoad", at = @At("HEAD"), cancellable = true)
    private static void multicore$onChunkLoad(net.minecraftforge.event.world.ChunkEvent.Load event, CallbackInfo ci) {
        if (OffThread.later(() -> onChunkLoad(event))) {
            ci.cancel();
        }
    }
}
