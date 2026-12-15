/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.writes;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

import com.exiledradio.multicore.chunksave.ChunkWrites;

import net.minecraft.world.storage.ThreadedFileIOBase;

/** chunkSaving.fastWrites: no 10 ms pause after a chunk write. */
@Mixin(ThreadedFileIOBase.class)
public abstract class ThreadedFileIOBaseMixin {

    @ModifyArg(method = "processQueue", at = @At(value = "INVOKE", target = "Ljava/lang/Thread;sleep(J)V", ordinal = 0, remap = false))
    private long multicore$pause(long millis) {
        return ChunkWrites.pause(millis);
    }
}
