/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.terrain;

import java.util.function.BiFunction;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;

/**
 * Hooks vanilla classes call while a chunk is being shaped off the server thread. A compat module (OTG) installs the
 * answer for {@code World.getBiome}: the shaping thread's own value for positions in its chunk, never the world's
 * loaded-chunk map or shared biome caches.
 */
public final class ShapingHooks {

    /** Null when nothing is installed; otherwise returns a biome, or null for "not a shaping thread here". */
    public static volatile BiFunction<World, BlockPos, Biome> worldBiome;

    private ShapingHooks() {
    }

    public static Biome biome(World world, BlockPos pos) {
        BiFunction<World, BlockPos, Biome> h = worldBiome;
        return h == null ? null : h.apply(world, pos);
    }
}
