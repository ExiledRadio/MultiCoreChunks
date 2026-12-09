/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.items;

/** A chunk's change counter (entities.itemRestCache): bumped on every block, block entity or block update in it. */
public interface ChunkChanges {

    int multicore$changes();

    void multicore$changed();
}
