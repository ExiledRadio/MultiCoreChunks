/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.send;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerChunkMapEntry;

/** chunks.sendPacing: the entry's players (accessors are refmapped; @Shadow fields are not). */
@Mixin(PlayerChunkMapEntry.class)
public interface PlayerChunkMapEntrySendAccessor {

    @Accessor("players")
    List<EntityPlayerMP> multicore$players();
}
