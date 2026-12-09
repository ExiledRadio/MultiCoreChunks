/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.entities;

import java.util.concurrent.atomic.AtomicLong;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;

import net.minecraft.pathfinding.WalkNodeProcessor;

/**
 * entities.pathNodeCache (docs/P5.md): during one path search vanilla 1.12's {@code WalkNodeProcessor} works out the
 * node type of the same position again and again (each node's neighbors overlap the last node's), reading the blocks
 * of the mob's whole box every time. 1.14 keeps each position's node type for the length of one search. This does
 * the same: the world (a ChunkCache built for the search), the mob, its size and door flags do not change between
 * {@code init} and {@code postProcess}, so the same position gives the same type. Only for plain
 * {@code WalkNodeProcessor}: a mod's subclass may answer differently and is left alone.
 */
public final class PathNodeCache {

    public static final AtomicLong HITS = new AtomicLong();
    public static final AtomicLong MISSES = new AtomicLong();
    public static final AtomicLong SEARCHES = new AtomicLong();
    public static final AtomicLong MISMATCHES = new AtomicLong();

    private PathNodeCache() {
    }

    public static boolean usable(Object processor) {
        return MultiCoreConfig.pathNodeCache && processor.getClass() == WalkNodeProcessor.class;
    }

    public static void mismatch(int x, int y, int z, Object cached, Object fresh) {
        if (MISMATCHES.incrementAndGet() <= 10) {
            Log.LOGGER.warn("Multi-Core pathNodeCache mismatch at {},{},{}: cached {} fresh {}", x, y, z, cached, fresh);
        }
    }

    public static String stats() {
        long h = HITS.get();
        long m = MISSES.get();
        return String.format("pathNodeCache searches=%d hits=%d misses=%d (%.0f%% hit) mismatched=%d%s", SEARCHES.get(), h, m,
                h + m == 0 ? 0.0 : 100.0 * h / (h + m), MISMATCHES.get(), MultiCoreConfig.verifyPathNodeCache ? " (verified)" : "");
    }
}
