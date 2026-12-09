/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.terrain;

import java.util.List;
import java.util.Random;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;

/**
 * What {@code world.getBiomeProvider()} answers on a terrain worker: the two biome grids the server thread already
 * computed for this chunk, from the world's own provider. Any other question means the generator does something the
 * pipeline does not know about, so it throws and the chunk is generated the normal way instead. Generators that read
 * no biomes while shaping (Nether, End) get no grids: every question throws.
 */
public final class FixedBiomeProvider extends BiomeProvider {

    /** Thrown for any request the grids cannot answer; the job then fails and the chunk falls back. */
    public static final class Unanswerable extends RuntimeException {
        public Unanswerable(String what) {
            super(what, null, false, false);
        }
    }

    private final int cx;
    private final int cz;
    private final Biome[] generation10;
    private final Biome[] blocks16;

    FixedBiomeProvider(int cx, int cz, Biome[] generation10, Biome[] blocks16) {
        this.cx = cx;
        this.cz = cz;
        this.generation10 = generation10;
        this.blocks16 = blocks16;
    }

    private static Biome[] copyInto(Biome[] target, Biome[] source) {
        if (source == null) {
            throw new Unanswerable("no biome grid for this generator");
        }
        if (target == null || target.length < source.length) {
            target = new Biome[source.length];
        }
        System.arraycopy(source, 0, target, 0, source.length);
        return target;
    }

    @Override
    public Biome[] getBiomesForGeneration(Biome[] biomes, int x, int z, int width, int height) {
        if (x == cx * 4 - 2 && z == cz * 4 - 2 && width == 10 && height == 10) {
            return copyInto(biomes, generation10);
        }
        throw new Unanswerable("getBiomesForGeneration " + x + "," + z + " " + width + "x" + height);
    }

    @Override
    public Biome[] getBiomes(Biome[] biomes, int x, int z, int width, int height) {
        return getBiomes(biomes, x, z, width, height, true);
    }

    @Override
    public Biome[] getBiomes(Biome[] biomes, int x, int z, int width, int height, boolean cache) {
        if (x == cx * 16 && z == cz * 16 && width == 16 && height == 16) {
            return copyInto(biomes, blocks16);
        }
        throw new Unanswerable("getBiomes " + x + "," + z + " " + width + "x" + height);
    }

    /** Inside this chunk: the block grid (the provider's own BiomeCache entry holds the same 16x16 values). */
    @Override
    public Biome getBiome(BlockPos pos) {
        return getBiome(pos, null);
    }

    @Override
    public Biome getBiome(BlockPos pos, Biome defaultBiome) {
        if (blocks16 != null && pos.getX() >> 4 == cx && pos.getZ() >> 4 == cz) {
            Biome b = blocks16[(pos.getX() & 15) | (pos.getZ() & 15) << 4];
            return b == null ? defaultBiome : b;
        }
        throw new Unanswerable("getBiome " + pos);
    }

    @Override
    public boolean areBiomesViable(int x, int z, int radius, List<Biome> allowed) {
        throw new Unanswerable("areBiomesViable");
    }

    @Override
    public BlockPos findBiomePosition(int x, int z, int range, List<Biome> biomes, Random random) {
        throw new Unanswerable("findBiomePosition");
    }

    @Override
    public float getTemperatureAtHeight(float biomeTemperature, int height) {
        throw new Unanswerable("getTemperatureAtHeight");
    }

    @Override
    public void cleanupCache() {
    }
}
