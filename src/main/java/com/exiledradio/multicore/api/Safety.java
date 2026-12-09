/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.api;

/** How a class may be run for a {@link Job}. Anything not declared is {@link #UNKNOWN}, which means the server thread. */
public enum Safety {
    /** May run on a worker thread as it is. */
    SAFE,
    /** May run on a worker thread only through an adapter a compat module registers (a per-thread copy, a snapshot). */
    SAFE_WITH_ADAPTER,
    /** Must stay on the server thread. */
    UNSAFE,
    /** Not declared anywhere: treated as {@link #UNSAFE}. */
    UNKNOWN;

    public boolean offThread() {
        return this == SAFE || this == SAFE_WITH_ADAPTER;
    }
}
