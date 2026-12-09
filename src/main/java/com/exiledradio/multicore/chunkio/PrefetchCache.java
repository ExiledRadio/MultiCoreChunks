/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunkio;

import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.mixin.chunkio.AnvilChunkLoaderAccessor;

import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.chunk.storage.RegionFileCache;

/**
 * Chunks read from one dimension's region files ahead of need, as the raw NBT tag 1.12 would read (before the
 * data fixer, which stays on the normal load path).
 *
 * <p>Correctness: a cached tag must be exactly what the region file holds when the real load happens.
 * <ul>
 * <li>A read is not started while the chunk waits to be saved (chunksToSave / chunksBeingSaved): the file is about
 * to change, and vanilla's load takes the pending tag in that case anyway.</li>
 * <li>Every save of a chunk ({@code addChunkToPending}) calls {@link #invalidate}: it drops the cached tag and the
 * ticket of any read in flight, so a read that raced a save is thrown away when it finishes.</li>
 * <li>A cached tag is used once ({@link #take}) and expires after a while.</li>
 * </ul>
 * All state is guarded by this object's monitor; workers hold it only to publish a result.
 */
public final class PrefetchCache {

    static final AtomicLong HITS = new AtomicLong();
    static final AtomicLong MISSES = new AtomicLong();
    static final AtomicLong READS = new AtomicLong();
    static final AtomicLong EMPTY = new AtomicLong();
    static final AtomicLong DISCARDED = new AtomicLong();
    static final AtomicLong EXPIRED = new AtomicLong();
    static final AtomicLong VERIFIED = new AtomicLong();
    static final AtomicLong MISMATCHED = new AtomicLong();

    private static final long TTL_NANOS = 30_000_000_000L;

    private final AnvilChunkLoader loader;
    private final File dir;
    /** Position -> cached tag (or {@link #ABSENT} for "not on disk"); insertion order for expiry and eviction. */
    private final LinkedHashMap<Long, Entry> entries = new LinkedHashMap<>();
    /** Position -> ticket of the read in flight. */
    private final Map<Long, Object> inFlight = new java.util.HashMap<>();

    private static final NBTTagCompound ABSENT = new NBTTagCompound();

    private static final class Entry {
        final NBTTagCompound tag;
        final long time;

        Entry(NBTTagCompound tag, long time) {
            this.tag = tag;
            this.time = time;
        }
    }

    public PrefetchCache(AnvilChunkLoader loader) {
        this.loader = loader;
        this.dir = loader.chunkSaveLocation;
    }

    /** True if a read for this position is cached or in flight (main thread, to avoid resubmitting). */
    public synchronized boolean known(long pos) {
        return entries.containsKey(pos) || inFlight.containsKey(pos);
    }

    public synchronized int size() {
        return entries.size();
    }

    /**
     * Claims a read: returns a ticket, or null when it should not be read now (already known, or waiting to be
     * saved). Called on the server thread.
     */
    public synchronized Object claim(int x, int z) {
        long pos = ChunkPos.asLong(x, z);
        if (entries.containsKey(pos) || inFlight.containsKey(pos) || pendingSave(x, z)) {
            return null;
        }
        Object ticket = new Object();
        inFlight.put(pos, ticket);
        return ticket;
    }

    private boolean pendingSave(int x, int z) {
        ChunkPos cp = new ChunkPos(x, z);
        AnvilChunkLoaderAccessor a = (AnvilChunkLoaderAccessor) loader;
        return a.multicore$chunksToSave().containsKey(cp) || a.multicore$chunksBeingSaved().contains(cp);
    }

    /** Worker side: reads the chunk's tag from its region file and publishes it if no save happened meanwhile. */
    void read(int x, int z, Object ticket) {
        long pos = ChunkPos.asLong(x, z);
        NBTTagCompound tag = ABSENT;
        try {
            DataInputStream in = RegionFileCache.getChunkInputStream(dir, x, z);
            if (in != null) {
                try {
                    tag = CompressedStreamTools.read(in);
                } finally {
                    in.close();
                }
            }
        } catch (IOException | RuntimeException e) {
            // Leave it to the normal load path, which reports errors as vanilla does.
            synchronized (this) {
                inFlight.remove(pos, ticket);
            }
            DISCARDED.incrementAndGet();
            return;
        }
        READS.incrementAndGet();
        if (tag == ABSENT) {
            EMPTY.incrementAndGet();
        }
        synchronized (this) {
            if (!inFlight.remove(pos, ticket)) {
                DISCARDED.incrementAndGet();
                return;
            }
            entries.put(pos, new Entry(tag, System.nanoTime()));
            int cap = Math.max(16, MultiCoreConfig.cacheSize);
            Iterator<Entry> it = entries.values().iterator();
            while (entries.size() > cap && it.hasNext()) {
                it.next();
                it.remove();
                EXPIRED.incrementAndGet();
            }
        }
    }

    /**
     * Load side, any thread: the cached tag for this chunk, removed from the cache; null when there is none, or when
     * the cache only knows the chunk was missing (the normal path then reads the file and finds the same).
     */
    public synchronized NBTTagCompound take(int x, int z) {
        Entry e = entries.remove(ChunkPos.asLong(x, z));
        if (e == null || e.tag == ABSENT) {
            MISSES.incrementAndGet();
            return null;
        }
        HITS.incrementAndGet();
        return e.tag;
    }

    /** The chunk is being saved: forget what was read and void any read in flight. */
    public synchronized void invalidate(int x, int z) {
        long pos = ChunkPos.asLong(x, z);
        entries.remove(pos);
        inFlight.remove(pos);
    }

    public synchronized void clear() {
        entries.clear();
        inFlight.clear();
    }

    /** Drops entries older than the time-to-live (server thread, every few seconds). */
    public synchronized void expire() {
        long now = System.nanoTime();
        Iterator<Entry> it = entries.values().iterator();
        while (it.hasNext()) {
            if (now - it.next().time > TTL_NANOS) {
                it.remove();
                EXPIRED.incrementAndGet();
            } else {
                break;
            }
        }
    }

    /** debug.verifyReadAhead: reads the region file again and checks the cached tag equals it. */
    public static void verify(NBTTagCompound cached, File dir, int x, int z) {
        try {
            DataInputStream in = RegionFileCache.getChunkInputStream(dir, x, z);
            NBTTagCompound fresh = null;
            if (in != null) {
                try {
                    fresh = CompressedStreamTools.read(in);
                } finally {
                    in.close();
                }
            }
            VERIFIED.incrementAndGet();
            if (!cached.equals(fresh)) {
                if (MISMATCHED.getAndIncrement() < 20) {
                    com.exiledradio.multicore.MultiCore.LOGGER.error(
                            "[verifyReadAhead] read-ahead tag differs from the region file at chunk {}, {} in {}", x, z, dir);
                }
            }
        } catch (IOException e) {
            com.exiledradio.multicore.MultiCore.LOGGER.warn("[verifyReadAhead] could not re-read chunk {}, {}", x, z, e);
        }
    }

    public static String stats() {
        return String.format("hits=%d misses=%d reads=%d empty=%d discarded=%d expired=%d verified=%d mismatched=%d",
                HITS.get(), MISSES.get(), READS.get(), EMPTY.get(), DISCARDED.get(), EXPIRED.get(), VERIFIED.get(),
                MISMATCHED.get());
    }
}
