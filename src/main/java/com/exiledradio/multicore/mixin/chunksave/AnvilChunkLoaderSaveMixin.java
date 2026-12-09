/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.chunksave;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.chunksave.ChunkSaving;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * writeChunkToNBT runs as vanilla wrote it, except that its section loop is handed an empty array when
 * {@link ChunkSaving} takes the sections over; at return the "Sections" tag is replaced with the deferred list.
 * Plain injects and a ModifyVariable (no {@code @Redirect}: see AnvilChunkLoaderMixin).
 */
@Mixin(AnvilChunkLoader.class)
public abstract class AnvilChunkLoaderSaveMixin {

    @Inject(method = "writeChunkToNBT", at = @At("HEAD"))
    private void multicore$saveBegin(Chunk chunk, World world, NBTTagCompound level, CallbackInfo ci) {
        ChunkSaving.begin(world);
    }

    @ModifyVariable(method = "writeChunkToNBT", at = @At("STORE"), ordinal = 0)
    private ExtendedBlockStorage[] multicore$saveSections(ExtendedBlockStorage[] array) {
        return ChunkSaving.sections(array);
    }

    @Inject(method = "writeChunkToNBT", at = @At("RETURN"))
    private void multicore$saveFinish(Chunk chunk, World world, NBTTagCompound level, CallbackInfo ci) {
        ChunkSaving.finish(level);
    }
}
