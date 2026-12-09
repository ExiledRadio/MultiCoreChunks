/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.entities;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.entities.PathNodeCache;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.entity.EntityLiving;
import net.minecraft.pathfinding.NodeProcessor;
import net.minecraft.pathfinding.PathNodeType;
import net.minecraft.pathfinding.WalkNodeProcessor;
import net.minecraft.world.IBlockAccess;

/** entities.pathNodeCache: see {@link PathNodeCache}. */
@Mixin(WalkNodeProcessor.class)
public abstract class WalkNodeProcessorMixin extends NodeProcessor {

    @Unique
    private Long2ObjectOpenHashMap<PathNodeType> multicore$types;

    @Unique
    private boolean multicore$searching;

    @Inject(method = "init", at = @At("TAIL"))
    private void multicore$init(IBlockAccess source, EntityLiving mob, CallbackInfo ci) {
        this.multicore$searching = PathNodeCache.usable(this);
        if (this.multicore$searching) {
            if (this.multicore$types == null) {
                this.multicore$types = new Long2ObjectOpenHashMap<>();
            } else {
                this.multicore$types.clear();
            }
            PathNodeCache.SEARCHES.incrementAndGet();
        }
    }

    @Inject(method = "postProcess", at = @At("HEAD"))
    private void multicore$postProcess(CallbackInfo ci) {
        this.multicore$searching = false;
        if (this.multicore$types != null) {
            if (this.multicore$types.size() > 4096) {
                this.multicore$types = null; // a rare huge search: don't keep its table on the mob
            } else {
                this.multicore$types.clear();
            }
        }
    }

    @Redirect(method = "getPathNodeType(Lnet/minecraft/entity/EntityLiving;III)Lnet/minecraft/pathfinding/PathNodeType;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/pathfinding/WalkNodeProcessor;getPathNodeType(Lnet/minecraft/world/IBlockAccess;IIILnet/minecraft/entity/EntityLiving;IIIZZ)Lnet/minecraft/pathfinding/PathNodeType;"))
    private PathNodeType multicore$cached(WalkNodeProcessor self, IBlockAccess world, int x, int y, int z, EntityLiving mob,
            int sizeX, int sizeY, int sizeZ, boolean openDoors, boolean enterDoors) {
        Long2ObjectOpenHashMap<PathNodeType> types = this.multicore$types;
        if (!this.multicore$searching || types == null || mob != this.entity || world != this.blockaccess) {
            return self.getPathNodeType(world, x, y, z, mob, sizeX, sizeY, sizeZ, openDoors, enterDoors);
        }
        long key = ((long) x & 0x3FFFFFFL) << 38 | ((long) y & 0xFFFL) << 26 | ((long) z & 0x3FFFFFFL);
        PathNodeType type = types.get(key);
        if (type == null) {
            type = self.getPathNodeType(world, x, y, z, mob, sizeX, sizeY, sizeZ, openDoors, enterDoors);
            types.put(key, type);
            PathNodeCache.MISSES.incrementAndGet();
        } else {
            PathNodeCache.HITS.incrementAndGet();
            if (MultiCoreConfig.verifyPathNodeCache) {
                PathNodeType fresh = self.getPathNodeType(world, x, y, z, mob, sizeX, sizeY, sizeZ, openDoors, enterDoors);
                if (fresh != type) {
                    PathNodeCache.mismatch(x, y, z, type, fresh);
                }
            }
        }
        return type;
    }
}
