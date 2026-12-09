/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.ticks;

import java.util.List;

import com.exiledradio.multicore.Log;

import net.minecraft.world.NextTickListEntry;

/** chunkSaving.fastTicks counters, and the compare mode (debug.verifyFastTicks). */
public final class FastTicks {

    public static final boolean verify = com.exiledradio.multicore.MultiCoreConfig.verifyFastTicks;

    private static long indexed;
    private static long scanned;
    private static long checked;
    private static long mismatches;
    private static long indexNanos;
    private static long vanillaNanos;
    private static long maxPending;

    private FastTicks() {
    }

    public static void indexed() {
        indexed++;
    }

    public static void indexNanos(long ns) {
        indexNanos += ns;
    }

    /** Compare mode: time of vanilla's walk, and the largest tick set it walked. */
    public static void vanillaNanos(long ns, int pending) {
        vanillaNanos += ns;
        maxPending = Math.max(maxPending, pending);
    }

    public static void scanned() {
        scanned++;
    }

    /** Compare mode: the index's answer against vanilla's scan (same entries, same order, identity). */
    public static void compare(List<NextTickListEntry> vanilla, List<NextTickListEntry> fast, String where) {
        checked++;
        boolean same;
        if (vanilla == null || fast == null) {
            same = vanilla == null && fast == null;
        } else {
            same = vanilla.size() == fast.size();
            for (int i = 0; same && i < vanilla.size(); i++) {
                same = vanilla.get(i) == fast.get(i);
            }
        }
        if (!same && mismatches++ < 5) {
            Log.LOGGER.error("Pending tick index differs from vanilla's scan at {}: vanilla {} entries, index {}", where,
                    vanilla == null ? 0 : vanilla.size(), fast == null ? 0 : fast.size());
        }
    }

    public static String stats() {
        return "fastTicks indexed=" + indexed + " scanned=" + scanned + String.format(" index=%.1fms", indexNanos / 1e6)
                + (verify ? String.format(" vanillaWalk=%.1fms maxPending=%d checked=%d mismatches=%d", vanillaNanos / 1e6, maxPending, checked, mismatches) : "");
    }
}
