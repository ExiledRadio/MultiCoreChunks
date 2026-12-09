/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package com.exiledradio.multicore.mixin.workers;

import java.util.List;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerChunkMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** worldgen.threadGenerate: the players a world's chunk map serves (the nearest-first pick's positions). */
@Mixin(PlayerChunkMap.class)
public interface WorldgenThreadMapAccessor {

    @Accessor("players")
    List<EntityPlayerMP> multicore$players();
}
