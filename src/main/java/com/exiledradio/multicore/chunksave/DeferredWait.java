/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunksave;

/** Called at the start of every NBTTagList method (put there by TagListTransformer). */
public final class DeferredWait {

    private DeferredWait() {
    }

    /** Waits for the list's pending worker job, when it has one. */
    public static void ensure(DeferredList list) {
        DeferredSections p = list.multicore$pending();
        if (p != null) {
            p.ensure();
        }
    }
}
