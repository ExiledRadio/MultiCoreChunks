/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.client;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;

/** client.optifineChunkUpdates: the per-frame chunk update weight OptiFine's updateChunks is given. */
public final class ChunkUpdates {

    private static boolean logged;
    private static java.lang.reflect.Method original;

    private ChunkUpdates() {
    }

    public static int perFrame() {
        if (!MultiCoreConfig.optifineChunkUpdates) {
            // The mixin also loads for the other client options; off, OptiFine's own value (Config is in the default
            // package, so reflection).
            try {
                if (original == null) {
                    original = Class.forName("Config").getMethod("getUpdatesPerFrame");
                }
                return (Integer) original.invoke(null);
            } catch (ReflectiveOperationException | RuntimeException ex) {
                return 1;
            }
        }
        if (!logged) {
            logged = true;
            Log.LOGGER.info("Multi-Core: OptiFine's per-frame chunk update limit is lifted (client.optifineChunkUpdates)");
        }
        return 1_000_000;
    }
}
