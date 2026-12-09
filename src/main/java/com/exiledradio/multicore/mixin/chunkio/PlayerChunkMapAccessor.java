/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.chunkio;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerChunkMap;

@Mixin(PlayerChunkMap.class)
public interface PlayerChunkMapAccessor {

    @Accessor("players")
    List<EntityPlayerMP> multicore$players();

    @Accessor("playerViewRadius")
    int multicore$viewRadius();
}
