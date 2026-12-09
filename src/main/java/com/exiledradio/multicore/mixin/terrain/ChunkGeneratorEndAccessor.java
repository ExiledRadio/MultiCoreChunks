/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.terrain;

import java.util.Random;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.gen.ChunkGeneratorEnd;
import net.minecraft.world.gen.NoiseGeneratorOctaves;
import net.minecraft.world.gen.NoiseGeneratorSimplex;
import net.minecraft.world.gen.structure.MapGenEndCity;

/** The End generator's fields a worker copy needs, assembled without the constructor (no terrain events). */
@Mixin(ChunkGeneratorEnd.class)
public interface ChunkGeneratorEndAccessor {

    @Accessor("world") World multicore$world();
    @Accessor("world") @Mutable void multicore$setWorld(World v);
    @Accessor("mapFeaturesEnabled") boolean multicore$mapFeatures();
    @Accessor("mapFeaturesEnabled") @Mutable void multicore$setMapFeatures(boolean v);
    @Accessor("spawnPoint") BlockPos multicore$spawnPoint();
    @Accessor("spawnPoint") @Mutable void multicore$setSpawnPoint(BlockPos v);
    @Accessor("rand") Random multicore$rand();
    @Accessor("rand") @Mutable void multicore$setRand(Random v);

    @Accessor("lperlinNoise1") NoiseGeneratorOctaves multicore$lPerlin1();
    @Accessor("lperlinNoise1") void multicore$setLPerlin1(NoiseGeneratorOctaves v);
    @Accessor("lperlinNoise2") NoiseGeneratorOctaves multicore$lPerlin2();
    @Accessor("lperlinNoise2") void multicore$setLPerlin2(NoiseGeneratorOctaves v);
    @Accessor("perlinNoise1") NoiseGeneratorOctaves multicore$perlin1();
    @Accessor("perlinNoise1") void multicore$setPerlin1(NoiseGeneratorOctaves v);
    @Accessor("islandNoise") NoiseGeneratorSimplex multicore$islandNoise();
    @Accessor("islandNoise") void multicore$setIslandNoise(NoiseGeneratorSimplex v);

    @Accessor("biomesForGeneration") Biome[] multicore$biomes();
    @Accessor("biomesForGeneration") void multicore$setBiomes(Biome[] v);
    @Accessor("endCityGen") MapGenEndCity multicore$endCities();

    /** Forge's: the chunk ReplaceBiomeBlocks reports from buildSurfaces. */
    @Accessor(value = "chunkX", remap = false) void multicore$setChunkX(int v);
    @Accessor(value = "chunkZ", remap = false) void multicore$setChunkZ(int v);
}
