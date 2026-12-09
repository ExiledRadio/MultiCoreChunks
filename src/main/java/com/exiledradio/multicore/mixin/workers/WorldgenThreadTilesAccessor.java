/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package com.exiledradio.multicore.mixin.workers;

import java.util.List;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

/** worldgen.threadGenerate debug: the world's tile lists (swapped for checking ones) and its tile loop flag. */
@Mixin(World.class)
public interface WorldgenThreadTilesAccessor {

    @Accessor("tickableTileEntities")
    List<TileEntity> multicore$tickable();

    @Mutable
    @Accessor("tickableTileEntities")
    void multicore$setTickable(List<TileEntity> list);

    @Accessor("addedTileEntityList")
    List<TileEntity> multicore$added();

    @Mutable
    @Accessor("addedTileEntityList")
    void multicore$setAdded(List<TileEntity> list);

    @Accessor("tileEntitiesToBeRemoved")
    List<TileEntity> multicore$toRemove();

    @Mutable
    @Accessor("tileEntitiesToBeRemoved")
    void multicore$setToRemove(List<TileEntity> list);

    @Accessor("processingLoadedTiles")
    boolean multicore$processing();
}
