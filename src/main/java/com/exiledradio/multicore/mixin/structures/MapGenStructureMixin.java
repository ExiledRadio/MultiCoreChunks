/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.structures;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.structures.StartCache;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.MapGenBase;
import net.minecraft.world.gen.structure.MapGenStructure;

/** structures.startCache: see {@link StartCache}. */
@Mixin(MapGenStructure.class)
public abstract class MapGenStructureMixin extends MapGenBase {

    @Unique
    private int multicore$listed;

    @Unique
    private LongOpenHashSet multicore$no;

    @Unique
    private World multicore$noWorld;


    @Redirect(method = "recursiveGenerate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/gen/structure/MapGenStructure;canSpawnStructureAtCoords(II)Z"))
    private boolean multicore$canSpawn(MapGenStructure self, int cx, int cz, World worldIn, int chunkX, int chunkZ,
            int originalX, int originalZ, ChunkPrimer primer) {
        if (this.multicore$listed == 0) {
            this.multicore$listed = StartCache.listed(self) ? 1 : -1;
        }
        if (this.multicore$listed < 0) {
            return StartCache.ask(self, cx, cz);
        }
        if (this.multicore$no == null || this.multicore$noWorld != worldIn || this.multicore$no.size() >= StartCache.MAX) {
            this.multicore$no = new LongOpenHashSet();
            this.multicore$noWorld = worldIn;
        }
        long key = ChunkPos.asLong(cx, cz);
        if (this.multicore$no.contains(key)) {
            StartCache.HITS.incrementAndGet();
            if (MultiCoreConfig.verifyStructureStartCache && StartCache.ask(self, cx, cz)) {
                StartCache.mismatch(self, cx, cz);
                this.multicore$no.remove(key);
                return true;
            }
            return false;
        }
        StartCache.MISSES.incrementAndGet();
        boolean yes = StartCache.ask(self, cx, cz);
        if (!yes) {
            this.multicore$no.add(key);
        }
        return yes;
    }
}
