/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.chunkio;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.chunkio.PrefetchCache;
import com.exiledradio.multicore.chunkio.PrefetchHolder;
import com.exiledradio.multicore.chunksave.UnwrittenChunks;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.datafix.FixTypes;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;

/**
 * The load path ({@code loadChunk__Async}, used by both Forge's sync and async loads): when the chunk is not waiting
 * to be saved and the read-ahead cache has its tag, the tag goes through the same data fixer and the same
 * {@code checkedReadChunkFromNBT__Async} the region-file read would have; otherwise the method runs as it is.
 * Every save invalidates the chunk's cache entry first.
 *
 * <p>A cancellable inject rather than redirects: an older MixinExtras in some packs (seen on Cleanroom 0.5.17 with
 * Dregora) throws a ClassCastException while wrapping {@code @Redirect}s.
 */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderMixin implements PrefetchHolder {

    // No @Shadow fields: CleanroomGradle's reobf does not rename them, so they would keep MCP names at runtime.
    // Fields go through AnvilChunkLoaderAccessor (refmapped) or plain references (renamed by reobf).

    @Shadow(remap = false)
    protected abstract Object[] checkedReadChunkFromNBT__Async(World world, int x, int z, NBTTagCompound compound);

    @Unique
    private volatile PrefetchCache multicore$cache;

    @Override
    public PrefetchCache multicore$cache() {
        PrefetchCache c = multicore$cache;
        if (c == null) {
            synchronized (this) {
                c = multicore$cache;
                if (c == null) {
                    c = new PrefetchCache((AnvilChunkLoader) (Object) this);
                    multicore$cache = c;
                }
            }
        }
        return c;
    }

    @Unique
    private final UnwrittenChunks multicore$unwritten = new UnwrittenChunks();

    @Override
    public boolean multicore$waits(ChunkPos pos) {
        AnvilChunkLoaderAccessor self = (AnvilChunkLoaderAccessor) this;
        return UnwrittenChunks.foreign(self.multicore$chunksToSave()) ? multicore$unwritten.waits(pos)
                : self.multicore$chunksToSave().containsKey(pos) || self.multicore$chunksBeingSaved().contains(pos);
    }

    @Inject(method = "writeChunkData", at = @At("RETURN"))
    private void multicore$written(ChunkPos pos, NBTTagCompound tag, CallbackInfo ci) {
        if (UnwrittenChunks.foreign(((AnvilChunkLoaderAccessor) this).multicore$chunksToSave())) {
            multicore$unwritten.written(pos, tag);
        }
    }

    @Inject(method = "loadChunk__Async", remap = false, at = @At("HEAD"), cancellable = true)
    private void multicore$readAhead(World world, int x, int z, CallbackInfoReturnable<Object[]> cir) {
        PrefetchCache cache = multicore$cache;
        AnvilChunkLoaderAccessor self = (AnvilChunkLoaderAccessor) this;
        if (cache == null || multicore$waits(new ChunkPos(x, z))) {
            return;
        }
        NBTTagCompound tag = cache.take(x, z);
        if (tag == null) {
            return;
        }
        if (MultiCoreConfig.verifyReadAhead) {
            PrefetchCache.verify(tag, ((AnvilChunkLoader) (Object) this).chunkSaveLocation, x, z);
        }
        cir.setReturnValue(checkedReadChunkFromNBT__Async(world, x, z, self.multicore$fixer().process(FixTypes.CHUNK, tag)));
    }

    @Inject(method = "addChunkToPending", at = @At("HEAD"))
    private void multicore$invalidate(ChunkPos pos, NBTTagCompound tag, CallbackInfo ci) {
        if (UnwrittenChunks.foreign(((AnvilChunkLoaderAccessor) this).multicore$chunksToSave())) {
            multicore$unwritten.saved(pos, tag);
        }
        PrefetchCache c = multicore$cache;
        if (c != null) {
            c.invalidate(pos.x, pos.z);
        }
    }
}
