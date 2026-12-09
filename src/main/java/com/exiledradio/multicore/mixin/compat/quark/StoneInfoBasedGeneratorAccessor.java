/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.quark;

import net.minecraft.block.state.IBlockState;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The block state a Quark stone cluster places (a private field). */
@Mixin(targets = "vazkii.quark.world.world.StoneInfoBasedGenerator", remap = false)
public interface StoneInfoBasedGeneratorAccessor {

    @Accessor(value = "state", remap = false)
    IBlockState multicore$getState();
}
