/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.genahead;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerChunkMap;

/** chunks.genAhead: the players a world's chunk map serves (the bench's players are only there). */
@Mixin(PlayerChunkMap.class)
public interface PlayerChunkMapGenAheadAccessor {

    @Accessor("players")
    List<EntityPlayerMP> multicore$players();
}
