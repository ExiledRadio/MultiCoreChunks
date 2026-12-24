/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunksave;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * chunkSaving.fastWrites: what the File IO thread did. 1.12 writes saved chunks one at a time in random order and
 * sleeps 10 ms after each; a crash loses all that still wait. See {@link WriteQueue} and the mixins in mixin.writes.
 */
public final class ChunkWrites {

    private static final AtomicLong WRITTEN = new AtomicLong();
    private static final AtomicInteger MOST = new AtomicInteger();
    private static final AtomicLong KEPT = new AtomicLong();
    private static final AtomicLong LOADED = new AtomicLong();
    private static final AtomicLong RETRIED = new AtomicLong();
    /** Set by a chunk write, cleared by the pause after it: only then is the pause skipped. File IO thread. */
    private static volatile boolean wrote;

    private ChunkWrites() {
    }

    public static void queued(int waiting, boolean whileWritten) {
        MOST.accumulateAndGet(waiting, Math::max);
        if (whileWritten) {
            KEPT.incrementAndGet();
        }
    }

    static void retried() {
        RETRIED.incrementAndGet();
    }

    public static void loadedWaiting() {
        LOADED.incrementAndGet();
    }

    public static void writing() {
        WRITTEN.incrementAndGet();
        wrote = true;
    }

    public static long pause(long vanilla) {
        if (!wrote) {
            return vanilla;
        }
        wrote = false;
        return 0;
    }

    public static String stats() {
        return "chunk writes " + WRITTEN.get() + ", most waiting " + MOST.get() + ", saved again while being written " + KEPT.get()
                + ", loaded before they were written " + LOADED.get() + ", tried again " + RETRIED.get();
    }
}
