/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.writes;

import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.chunksave.ChunkWrites;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;

/**
 * chunkSaving.fastWrites: saved chunks are written in the order they were saved (1.12 takes any), and a chunk saved
 * again while its last save is being written is written again (1.12 drops the newer save).
 */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderWritesMixin {

    @Unique
    private final Queue<ChunkPos> multicore$order = new ConcurrentLinkedQueue<>();

    @Inject(method = "addChunkToPending", at = @At("HEAD"))
    private void multicore$queue(ChunkPos pos, NBTTagCompound compound, CallbackInfo ci) {
        AnvilChunkLoaderWritesAccessor self = (AnvilChunkLoaderWritesAccessor) this;
        Map<ChunkPos, NBTTagCompound> waiting = self.multicore$waitingWrites();
        if (waiting.put(pos, compound) == null) {
            multicore$order.add(pos);
        }
        ChunkWrites.queued(waiting.size(), self.multicore$runningWrites().contains(pos));
    }

    @ModifyVariable(method = "writeNextIO", at = @At("STORE"), ordinal = 0)
    private ChunkPos multicore$oldest(ChunkPos any) {
        ChunkWrites.writing();
        Map<ChunkPos, NBTTagCompound> waiting = ((AnvilChunkLoaderWritesAccessor) this).multicore$waitingWrites();
        ChunkPos p;
        while ((p = multicore$order.poll()) != null) {
            if (waiting.containsKey(p)) {
                return p;
            }
        }
        return any;
    }
}
