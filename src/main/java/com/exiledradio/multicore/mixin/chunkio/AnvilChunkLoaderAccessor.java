/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.chunkio;

import java.util.Map;
import java.util.Set;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.datafix.DataFixer;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;

@Mixin(AnvilChunkLoader.class)
public interface AnvilChunkLoaderAccessor {

    @Accessor("chunksToSave")
    Map<ChunkPos, NBTTagCompound> multicore$chunksToSave();

    @Accessor("fixer")
    DataFixer multicore$fixer();

    @Accessor("chunksBeingSaved")
    Set<ChunkPos> multicore$chunksBeingSaved();
}
