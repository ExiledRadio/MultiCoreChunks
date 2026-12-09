/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.chunksave;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.util.BitArray;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.IBlockStatePalette;

@Mixin(BlockStateContainer.class)
public interface BlockStateContainerAccessor {

    @Accessor("storage")
    BitArray multicore$storage();

    @Accessor("palette")
    IBlockStatePalette multicore$palette();

    @Accessor("bits")
    int multicore$bits();

    @Accessor("REGISTRY_BASED_PALETTE")
    static IBlockStatePalette multicore$registryPalette() {
        throw new AssertionError();
    }
}
