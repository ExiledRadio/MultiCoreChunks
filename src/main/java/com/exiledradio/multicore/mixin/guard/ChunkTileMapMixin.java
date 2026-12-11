/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.guard;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

/**
 * A guarded population on the worldgen thread or a worker puts tile entities straight into the chunk it holds, and
 * that chunk is loaded: mods read its tile entity map on the server thread meanwhile (SimpleDifficulty's temperature
 * walks the chunks around each player every tick: a ConcurrentModificationException, or an
 * ArrayIndexOutOfBoundsException when the HashMap resizes under it; both crashed Dregora). A ConcurrentHashMap reads
 * safely while it is written. Only vanilla's HashMap (or a LinkedHashMap) is swapped; another mod's own map stays.
 */
@Mixin(Chunk.class)
public abstract class ChunkTileMapMixin {

    @Inject(method = "<init>(Lnet/minecraft/world/World;II)V", at = @At("RETURN"))
    private void multicore$concurrentTileMap(World world, int x, int z, CallbackInfo ci) {
        ChunkTileMapAccessor self = (ChunkTileMapAccessor) (Object) this;
        Map<BlockPos, TileEntity> map = self.multicore$tileMap();
        if (map != null && (map.getClass() == HashMap.class || map.getClass() == LinkedHashMap.class)) {
            self.multicore$setTileMap(new ConcurrentHashMap<>(map));
        }
    }
}
