/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.items;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.exiledradio.multicore.items.ItemRestCache;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.world.World;

/** entities.itemRestCache: see {@link ItemRestCache}. */
@Mixin(EntityItem.class)
public abstract class EntityItemMixin extends Entity {

    @Unique
    private final ItemRestCache.State multicore$rest = new ItemRestCache.State();

    private EntityItemMixin(World world) {
        super(world);
    }

    @Redirect(method = "onUpdate", at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/item/EntityItem;pushOutOfBlocks(DDD)Z"))
    private boolean multicore$pushOutOfBlocks(EntityItem self, double x, double y, double z) {
        return ItemRestCache.pushOutOfBlocks(self, this.multicore$rest, x, y, z, () -> this.pushOutOfBlocks(x, y, z));
    }
}
