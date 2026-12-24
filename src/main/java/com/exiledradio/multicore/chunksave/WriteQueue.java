/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunksave;

import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import com.exiledradio.multicore.Log;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;

/**
 * chunkSaving.fastWrites: one dimension's saved chunks on their way to the region files, oldest first.
 *
 * <p>1.12 takes a chunk out of chunksToSave before it writes it. Until the write ends, nobody can see that save: a load
 * then reads the older copy from the region file (what was placed since is lost), a chunk never written before counts as
 * not generated and is generated a second time, and a newer save of it is dropped. At a stop the server thread writes
 * too (flush), so an older copy the IO thread is still writing can land after a newer one. Here a save stays in
 * chunksToSave until it is in the region file, one thread at a time writes a chunk, and a newer save is written after it.
 */
public final class WriteQueue {

    /** Writes a chunk's tag into its region file. */
    public interface Writer {
        void write(ChunkPos pos, NBTTagCompound tag) throws java.io.IOException;
    }

    private static final int TRIES = 3;

    private final Map<ChunkPos, NBTTagCompound> waiting;
    private final Set<ChunkPos> running;
    /** Guarded by itself, like every change of running and every removal from waiting. */
    private final LinkedHashSet<ChunkPos> order = new LinkedHashSet<>();

    public WriteQueue(Map<ChunkPos, NBTTagCompound> waiting, Set<ChunkPos> running) {
        this.waiting = waiting;
        this.running = running;
    }

    /** A chunk was saved; its older save, if that still waits, is replaced and keeps its place. */
    public void add(ChunkPos pos, NBTTagCompound tag) {
        boolean again;
        synchronized (order) {
            again = running.contains(pos);
            waiting.put(pos, tag);
            order.add(pos);
        }
        ChunkWrites.queued(waiting.size(), again);
    }

    /** One write, or a short wait when every chunk left is being written by the other thread. Call while any waits. */
    public void next(Writer writer) {
        ChunkPos pos = null;
        NBTTagCompound tag = null;
        synchronized (order) {
            for (Iterator<ChunkPos> it = order.iterator(); it.hasNext(); ) {
                ChunkPos p = it.next();
                if (running.contains(p)) {
                    continue;
                }
                it.remove();
                tag = waiting.get(p);
                if (tag != null) {
                    pos = p;
                    break;
                }
            }
            if (pos == null) {
                // Put there past add(): vanilla's own put, another mod.
                for (Map.Entry<ChunkPos, NBTTagCompound> e : waiting.entrySet()) {
                    if (!running.contains(e.getKey())) {
                        pos = e.getKey();
                        tag = e.getValue();
                        break;
                    }
                }
            }
            if (pos == null) {
                try {
                    order.wait(5);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return;
            }
            running.add(pos);
        }
        ChunkWrites.writing();
        try {
            write(writer, pos, tag);
        } finally {
            synchronized (order) {
                // By identity: equals would compare the whole chunk.
                if (waiting.get(pos) == tag) {
                    waiting.remove(pos);
                } else if (waiting.containsKey(pos)) {
                    order.add(pos);
                }
                running.remove(pos);
                order.notifyAll();
            }
        }
    }

    /** The region file changes only once the whole tag is encoded, so a failed try leaves the old copy whole. */
    private static void write(Writer writer, ChunkPos pos, NBTTagCompound tag) {
        for (int n = 1; ; n++) {
            try {
                writer.write(pos, tag);
                return;
            } catch (Exception e) {
                // Mostly a ConcurrentModificationException: a tile entity's or a mod's tag still in use on the server.
                if (n == TRIES) {
                    Log.LOGGER.error("Failed to save chunk {},{}", pos.x, pos.z, e);
                    return;
                }
                ChunkWrites.retried();
            }
        }
    }

    /** A copy for a load; a mod's tag may change meanwhile, as in write. Failing that the tag itself, as 1.12 does. */
    public static NBTTagCompound copy(NBTTagCompound tag) {
        for (int n = 0; n < TRIES; n++) {
            try {
                return tag.copy();
            } catch (RuntimeException e) {
                ChunkWrites.retried();
            }
        }
        return tag;
    }
}
