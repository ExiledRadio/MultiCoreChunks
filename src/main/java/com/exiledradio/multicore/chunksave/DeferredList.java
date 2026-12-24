/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunksave;

/** Added to NBTTagList by TagListTransformer: a list whose entries a worker is still building. */
public interface DeferredList {

    /** The unfinished job, or null. */
    DeferredSections multicore$pending();

    void multicore$pending(DeferredSections pending);
}
