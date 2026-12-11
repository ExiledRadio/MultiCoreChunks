/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.client;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;

/**
 * client.optifineChunkUpdateScale: the per-frame chunk update weight OptiFine's updateChunks is given, OptiFine's own
 * (its Chunk Updates setting, raised by its dynamic updates) times the scale; 0 lifts the limit. Lifting it filled
 * nearby chunks faster but cost about 20% of client fps while flying: every extra build finished is uploaded on the
 * main thread.
 */
public final class ChunkUpdates {

    private static boolean logged;
    private static java.lang.reflect.Method original;
    private static boolean failed;

    private ChunkUpdates() {
    }

    public static int perFrame() {
        int scale = MultiCoreConfig.optifineChunkUpdateScale;
        int own = optiFines();
        if (!logged && scale != 1) {
            logged = true;
            Log.LOGGER.info("Multi-Core: OptiFine's per-frame chunk update limit {} (client.optifineChunkUpdateScale)",
                    scale == 0 ? "lifted" : "times " + scale);
        }
        if (scale == 0) {
            return 1_000_000;
        }
        return (int) Math.min(1_000_000L, (long) own * Math.max(1, scale));
    }

    /**
     * True when OptiFine's per-frame limit applies (OptiFine is loaded and the scale is not 0). It already keeps the
     * builders' queue short, so NeighborWait's build queue window, which moves every waiting section out of
     * chunksToUpdate and back each frame (thousands while flying), is not needed.
     */
    public static boolean optiFineLimits() {
        if (MultiCoreConfig.optifineChunkUpdateScale == 0) {
            return false;
        }
        if (optiFinePresent == null) {
            try {
                Class.forName("Config", false, ChunkUpdates.class.getClassLoader()).getMethod("getUpdatesPerFrame");
                optiFinePresent = true;
            } catch (ReflectiveOperationException | LinkageError ex) {
                optiFinePresent = false;
            }
        }
        return optiFinePresent;
    }

    private static Boolean optiFinePresent;

    /** OptiFine's own value (Config is in the default package, so reflection). */
    private static int optiFines() {
        if (failed) {
            return 1;
        }
        try {
            if (original == null) {
                original = Class.forName("Config").getMethod("getUpdatesPerFrame");
            }
            return (Integer) original.invoke(null);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            failed = true;
            return 1;
        }
    }
}
