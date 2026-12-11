/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.guard;

import java.util.Map;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;

/** Chunk.tileEntities, for ChunkTileMapMixin. */
@Mixin(Chunk.class)
public interface ChunkTileMapAccessor {

    @Accessor("tileEntities")
    Map<BlockPos, TileEntity> multicore$tileMap();

    @Accessor("tileEntities")
    @Mutable
    void multicore$setTileMap(Map<BlockPos, TileEntity> map);
}
