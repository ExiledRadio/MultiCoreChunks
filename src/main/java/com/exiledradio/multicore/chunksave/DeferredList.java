/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunksave;

/** Added to NBTTagList by NBTTagListMixin: a list whose entries a worker is still building. */
public interface DeferredList {

    void multicore$pending(DeferredSections pending);
}
