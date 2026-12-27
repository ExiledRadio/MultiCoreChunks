/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.writes;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.chunksave.ChunkWrites;
import com.exiledradio.multicore.chunksave.UnwrittenChunks;
import com.exiledradio.multicore.chunksave.WriteQueue;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;

/** chunkSaving.fastWrites: saved chunks are written through a {@link WriteQueue}. */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderWritesMixin {

    @Shadow(remap = false)
    protected abstract Object[] checkedReadChunkFromNBT__Async(World world, int x, int z, NBTTagCompound compound);

    @Unique
    private volatile WriteQueue multicore$writes;

    @Unique
    private WriteQueue multicore$writes() {
        WriteQueue q = multicore$writes;
        if (q == null) {
            synchronized (this) {
                q = multicore$writes;
                if (q == null) {
                    AnvilChunkLoaderWritesAccessor self = (AnvilChunkLoaderWritesAccessor) this;
                    q = new WriteQueue(self.multicore$waitingWrites(), self.multicore$runningWrites());
                    multicore$writes = q;
                }
            }
        }
        return q;
    }

    /** Another mod's chunk saving (see UnwrittenChunks.foreign): its map, its lock, its writes. */
    @Unique
    private boolean multicore$foreign() {
        return UnwrittenChunks.foreign(((AnvilChunkLoaderWritesAccessor) this).multicore$waitingWrites());
    }

    /** Vanilla goes on: it puts the same tag again unless the chunk is being written, and wakes the IO thread. */
    @Inject(method = "addChunkToPending", at = @At("HEAD"))
    private void multicore$queue(ChunkPos pos, NBTTagCompound compound, CallbackInfo ci) {
        if (!multicore$foreign()) {
            multicore$writes().add(pos, compound);
        }
    }

    /** With nothing waiting vanilla answers (and logs the end of a flush). */
    @Inject(method = "writeNextIO", at = @At("HEAD"), cancellable = true)
    private void multicore$write(CallbackInfoReturnable<Boolean> cir) {
        AnvilChunkLoaderWritesAccessor self = (AnvilChunkLoaderWritesAccessor) this;
        if (!multicore$foreign() && !self.multicore$waitingWrites().isEmpty()) {
            multicore$writes().next(self::multicore$writeChunkData);
            cir.setReturnValue(true);
        }
    }

    /**
     * A chunk loaded while its save still waits gets a copy of the tag: 1.12 hands out the waiting tag itself, whose
     * light arrays and tile entity data the loaded chunk then changes while the IO thread writes them.
     */
    @Inject(method = "loadChunk__Async", remap = false, at = @At("HEAD"), cancellable = true)
    private void multicore$loadWaiting(World world, int x, int z, CallbackInfoReturnable<Object[]> cir) {
        if (multicore$foreign()) {
            return;
        }
        NBTTagCompound tag = ((AnvilChunkLoaderWritesAccessor) this).multicore$waitingWrites().get(new ChunkPos(x, z));
        if (tag != null) {
            ChunkWrites.loadedWaiting();
            cir.setReturnValue(checkedReadChunkFromNBT__Async(world, x, z, WriteQueue.copy(tag)));
        }
    }
}
