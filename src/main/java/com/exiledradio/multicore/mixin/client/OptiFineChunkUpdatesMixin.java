/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.client;

import com.exiledradio.multicore.client.ChunkUpdates;
import net.minecraft.client.renderer.RenderGlobal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * client.optifineChunkUpdates: OptiFine's RenderGlobal.updateChunks stops queueing render chunk builds once a frame's
 * weight passes its Chunk Updates setting (about two average chunks per frame at 5). Its build queue is unbounded and
 * nearest-first, so the limit only starves nearby chunks while the player moves. Here the limit is lifted: every dirty
 * chunk is queued, as vanilla does, and the queue's distance order decides what is built first. Without OptiFine the
 * call is not there and nothing applies.
 */
@Mixin(RenderGlobal.class)
public abstract class OptiFineChunkUpdatesMixin {

    @Redirect(method = "updateChunks", at = @At(value = "INVOKE", target = "LConfig;getUpdatesPerFrame()I", remap = false),
            require = 0, expect = 0)
    private int multicore$liftUpdateCap() {
        return ChunkUpdates.perFrame();
    }
}
