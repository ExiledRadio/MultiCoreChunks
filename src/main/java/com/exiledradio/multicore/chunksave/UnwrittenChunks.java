/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunksave;

import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import com.exiledradio.multicore.Log;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;

/**
 * Chunk saves not in the region file yet, where another mod has its own chunk saving.
 *
 * <p>The MC-119971 patch in FermiumMixins (RLCraft Dregora) and RLMixins (RLCraft 2.9) makes chunksToSave a plain HashMap
 * under its own lock. A put from {@link WriteQueue} without that lock made the File IO thread throw and end: nothing was
 * saved from then on, and the server hung at its stop. So fastWrites leaves such chunk saving alone, and read-ahead asks this
 * instead of the map.
 */
public final class UnwrittenChunks {

    private static final boolean PATCHED = patched();
    private static volatile boolean told;

    private final ConcurrentHashMap<ChunkPos, NBTTagCompound> tags = new ConcurrentHashMap<>();

    /** Whether another mod does the chunk saving. Its map can still be vanilla's: not every Mixin version swaps it. */
    public static boolean foreign(Map<ChunkPos, NBTTagCompound> chunksToSave) {
        if (!PATCHED && chunksToSave instanceof ConcurrentMap) {
            return false;
        }
        if (!told) {
            told = true;
            Log.LOGGER.info("Multi-Core: another mod has its own chunk saving ({}, {}); chunkSaving.fastWrites stays out of it",
                    PATCHED ? "the MC-119971 patch of FermiumMixins, RLMixins or Universal Tweaks" : "unknown", chunksToSave.getClass().getSimpleName());
        }
        return true;
    }

    /** The patch's own list of chunks being written, which only it knows. */
    private static boolean patched() {
        for (Field f : AnvilChunkLoader.class.getDeclaredFields()) {
            if (f.getName().equals("chunksInWrite")) {
                return true;
            }
        }
        return false;
    }

    public void saved(ChunkPos pos, NBTTagCompound tag) {
        tags.put(pos, tag);
    }

    /** By identity (equals would compare the whole chunk): a newer save still waits. After a failed write it stays. */
    public void written(ChunkPos pos, NBTTagCompound tag) {
        tags.computeIfPresent(pos, (p, t) -> t == tag ? null : t);
    }

    public boolean waits(ChunkPos pos) {
        return tags.containsKey(pos);
    }
}
