/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunkio;

/** Mixed into AnvilChunkLoader: each dimension's loader owns its read-ahead cache. */
public interface PrefetchHolder {

    PrefetchCache multicore$cache();
}
