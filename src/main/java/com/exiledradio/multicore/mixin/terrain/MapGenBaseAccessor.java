/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.terrain;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.World;
import net.minecraft.world.gen.MapGenBase;

@Mixin(MapGenBase.class)
public interface MapGenBaseAccessor {

    /** Set by the generator's first generate call; carvers that set themselves up lazily are ready once it is. */
    @Accessor("world")
    World multicore$world();
}
