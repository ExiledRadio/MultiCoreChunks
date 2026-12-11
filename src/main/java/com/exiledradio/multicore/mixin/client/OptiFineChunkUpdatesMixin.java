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
 * client.optifineChunkUpdateScale: OptiFine's RenderGlobal.updateChunks stops queueing render chunk builds once a frame's
 * weight passes its Chunk Updates setting (about two average chunks per frame at 5). Its build queue is unbounded and
 * nearest-first, so the limit starves nearby chunks while the player moves; lifting it (every dirty chunk queued, as
 * vanilla does) costs fps, as every extra build is uploaded on the main thread. Here it is scaled (see ChunkUpdates). Without OptiFine the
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
