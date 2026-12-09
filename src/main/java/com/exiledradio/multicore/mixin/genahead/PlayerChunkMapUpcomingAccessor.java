/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.genahead;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.server.management.PlayerChunkMapEntry;

/** chunks.announceUpcoming: the chunk map's waiting list, in the order it generates them. */
@Mixin(PlayerChunkMap.class)
public interface PlayerChunkMapUpcomingAccessor {

    @Accessor("entriesWithoutChunks")
    List<PlayerChunkMapEntry> multicore$entriesWithoutChunks();
}
