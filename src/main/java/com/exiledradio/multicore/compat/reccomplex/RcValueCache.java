/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.reccomplex;

import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;

/**
 * P4 step 1 (docs/P4.md): IvToolkit's {@code BlurredValueField.getValue(int...)} remembered per field and position.
 * Recurrent Complex asks one field for the same position up to six times while it grows a structure's Natural and
 * Natural-air clouds (each position once from every neighbor that reaches it, and again when its density rises); that
 * is most of Recurrent Complex's world generation time. The value is a pure function of the field's values, so the
 * cache returns exactly what the call would; it is cleared whenever the field changes ({@code addValue},
 * {@code readFromNBT}) and dies with the field. Server thread only, as Recurrent Complex runs; a field used from
 * another thread gets no cache.
 */
public final class RcValueCache {

    /** Entries kept per field at most; past it, new positions are computed and not kept. */
    public static final int MAX_ENTRIES = 1 << 18;

    private static final int BITS = 20;
    private static final int BIAS = 1 << (BITS - 1);

    public static boolean verify;
    private static Thread owner;

    private static long hits;
    private static long misses;
    private static long uncached;
    private static long mismatches;

    private RcValueCache() {
    }

    public static void init(boolean verifyEveryHit) {
        verify = verifyEveryHit;
    }

    /** The server thread, once it is known; before that (and on any other thread) no cache. */
    public static void serverStarted() {
        owner = Thread.currentThread();
    }

    public static boolean usable() {
        return Thread.currentThread() == owner;
    }

    /** A position packed into one key, or {@link Long#MIN_VALUE} if it does not fit (more than 3 axes, too far). */
    public static long key(int[] position) {
        if (position == null || position.length == 0 || position.length > 3) {
            return Long.MIN_VALUE;
        }
        long k = position.length;
        for (int p : position) {
            int v = p + BIAS;
            if (v < 0 || v >= (1 << BITS)) {
                return Long.MIN_VALUE;
            }
            k = (k << BITS) | v;
        }
        // 2 bits of length + up to 60 bits of position: 1-, 2- and 3-axis keys never collide.
        return k;
    }

    public static Long2DoubleOpenHashMap newMap() {
        Long2DoubleOpenHashMap m = new Long2DoubleOpenHashMap();
        m.defaultReturnValue(Double.NaN);
        return m;
    }

    public static void hit() {
        hits++;
    }

    public static void miss() {
        misses++;
    }

    public static void uncached() {
        uncached++;
    }

    public static void mismatch(double cached, double fresh) {
        if (mismatches++ < 5) {
            com.exiledradio.multicore.Log.LOGGER.error("Recurrent Complex value cache: cached {} but computed {}", cached, fresh);
        }
    }

    public static String stats() {
        long all = hits + misses;
        return String.format("rcValueCache hits=%d misses=%d (%.0f%% hits) uncached=%d%s", hits, misses,
                all == 0 ? 0.0 : 100.0 * hits / all, uncached, verify ? " mismatches=" + mismatches : "") + RcFieldCells.stats();
    }
}
