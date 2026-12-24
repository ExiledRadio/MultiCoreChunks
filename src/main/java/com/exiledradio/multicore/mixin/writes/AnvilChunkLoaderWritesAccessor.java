/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.writes;

import java.util.Map;
import java.util.Set;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;

@Mixin(AnvilChunkLoader.class)
public interface AnvilChunkLoaderWritesAccessor {

    @Accessor("chunksToSave")
    Map<ChunkPos, NBTTagCompound> multicore$waitingWrites();

    @Accessor("chunksBeingSaved")
    Set<ChunkPos> multicore$runningWrites();

    @Invoker("writeChunkData")
    void multicore$writeChunkData(ChunkPos pos, NBTTagCompound compound) throws java.io.IOException;
}
