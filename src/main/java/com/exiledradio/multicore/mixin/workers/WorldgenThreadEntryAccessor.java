/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.server.management.PlayerChunkMapEntry;

/** worldgen.threadGenerate: PlayerChunkMapEntry's private fields (accessors are refmapped; @Shadow fields are not). */
@Mixin(PlayerChunkMapEntry.class)
public interface WorldgenThreadEntryAccessor {

    @Accessor("playerChunkMap")
    PlayerChunkMap multicore$playerChunkMap();

    @Accessor("changes")
    int multicore$changes();

    @Accessor("loading")
    boolean multicore$loading();
}
