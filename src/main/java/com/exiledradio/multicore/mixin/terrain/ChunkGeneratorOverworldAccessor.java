/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.terrain;

import java.util.Random;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.block.state.IBlockState;
import net.minecraft.world.World;
import net.minecraft.world.WorldType;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkGeneratorSettings;
import net.minecraft.world.gen.MapGenBase;
import net.minecraft.world.gen.NoiseGeneratorOctaves;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import net.minecraft.world.gen.structure.MapGenMineshaft;
import net.minecraft.world.gen.structure.MapGenScatteredFeature;
import net.minecraft.world.gen.structure.MapGenStronghold;
import net.minecraft.world.gen.structure.MapGenVillage;
import net.minecraft.world.gen.structure.StructureOceanMonument;
import net.minecraft.world.gen.structure.WoodlandMansion;

/**
 * Every field of the overworld generator, so a worker copy can be assembled without running the constructor (which
 * would fire InitNoiseGensEvent and eight InitMapGenEvents again, with whatever mods do in them).
 */
@Mixin(ChunkGeneratorOverworld.class)
public interface ChunkGeneratorOverworldAccessor {

    @Accessor("rand") Random multicore$rand();
    @Accessor("rand") @Mutable void multicore$setRand(Random v);

    @Accessor("minLimitPerlinNoise") NoiseGeneratorOctaves multicore$minLimit();
    @Accessor("minLimitPerlinNoise") void multicore$setMinLimit(NoiseGeneratorOctaves v);
    @Accessor("maxLimitPerlinNoise") NoiseGeneratorOctaves multicore$maxLimit();
    @Accessor("maxLimitPerlinNoise") void multicore$setMaxLimit(NoiseGeneratorOctaves v);
    @Accessor("mainPerlinNoise") NoiseGeneratorOctaves multicore$main();
    @Accessor("mainPerlinNoise") void multicore$setMain(NoiseGeneratorOctaves v);
    @Accessor("surfaceNoise") NoiseGeneratorPerlin multicore$surface();
    @Accessor("surfaceNoise") void multicore$setSurface(NoiseGeneratorPerlin v);

    @Accessor("world") World multicore$world();
    @Accessor("world") @Mutable void multicore$setWorld(World v);
    @Accessor("mapFeaturesEnabled") boolean multicore$mapFeatures();
    @Accessor("mapFeaturesEnabled") @Mutable void multicore$setMapFeatures(boolean v);
    @Accessor("terrainType") WorldType multicore$terrainType();
    @Accessor("terrainType") @Mutable void multicore$setTerrainType(WorldType v);
    @Accessor("heightMap") @Mutable void multicore$setHeightMap(double[] v);
    @Accessor("biomeWeights") float[] multicore$biomeWeights();
    @Accessor("biomeWeights") @Mutable void multicore$setBiomeWeights(float[] v);

    @Accessor("settings") ChunkGeneratorSettings multicore$settings();
    @Accessor("settings") void multicore$setSettings(ChunkGeneratorSettings v);
    @Accessor("oceanBlock") IBlockState multicore$oceanBlock();
    @Accessor("oceanBlock") void multicore$setOceanBlock(IBlockState v);
    @Accessor("depthBuffer") void multicore$setDepthBuffer(double[] v);

    @Accessor("caveGenerator") MapGenBase multicore$caves();
    @Accessor("caveGenerator") void multicore$setCaves(MapGenBase v);
    @Accessor("ravineGenerator") MapGenBase multicore$ravines();
    @Accessor("ravineGenerator") void multicore$setRavines(MapGenBase v);

    @Accessor("strongholdGenerator") MapGenStronghold multicore$strongholds();
    @Accessor("villageGenerator") MapGenVillage multicore$villages();
    @Accessor("mineshaftGenerator") MapGenMineshaft multicore$mineshafts();
    @Accessor("scatteredFeatureGenerator") MapGenScatteredFeature multicore$temples();
    @Accessor("oceanMonumentGenerator") StructureOceanMonument multicore$monuments();
    @Accessor("woodlandMansionGenerator") WoodlandMansion multicore$mansions();
}
