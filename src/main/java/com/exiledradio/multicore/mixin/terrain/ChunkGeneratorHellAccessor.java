/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.terrain;

import java.util.Random;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.World;
import net.minecraft.world.gen.ChunkGeneratorHell;
import net.minecraft.world.gen.MapGenBase;
import net.minecraft.world.gen.NoiseGeneratorOctaves;
import net.minecraft.world.gen.structure.MapGenNetherBridge;

/** The Nether generator's fields a worker copy needs, assembled without the constructor (no terrain events). */
@Mixin(ChunkGeneratorHell.class)
public interface ChunkGeneratorHellAccessor {

    @Accessor("world") World multicore$world();
    @Accessor("world") @Mutable void multicore$setWorld(World v);
    @Accessor("generateStructures") boolean multicore$generateStructures();
    @Accessor("generateStructures") @Mutable void multicore$setGenerateStructures(boolean v);
    @Accessor("rand") Random multicore$rand();
    @Accessor("rand") @Mutable void multicore$setRand(Random v);

    @Accessor("lperlinNoise1") NoiseGeneratorOctaves multicore$lPerlin1();
    @Accessor("lperlinNoise1") void multicore$setLPerlin1(NoiseGeneratorOctaves v);
    @Accessor("lperlinNoise2") NoiseGeneratorOctaves multicore$lPerlin2();
    @Accessor("lperlinNoise2") void multicore$setLPerlin2(NoiseGeneratorOctaves v);
    @Accessor("perlinNoise1") NoiseGeneratorOctaves multicore$perlin1();
    @Accessor("perlinNoise1") void multicore$setPerlin1(NoiseGeneratorOctaves v);
    @Accessor("slowsandGravelNoiseGen") NoiseGeneratorOctaves multicore$slowsandGravel();
    @Accessor("slowsandGravelNoiseGen") void multicore$setSlowsandGravel(NoiseGeneratorOctaves v);
    @Accessor("netherrackExculsivityNoiseGen") NoiseGeneratorOctaves multicore$netherrackExclusivity();
    @Accessor("netherrackExculsivityNoiseGen") void multicore$setNetherrackExclusivity(NoiseGeneratorOctaves v);

    @Accessor("genNetherCaves") MapGenBase multicore$caves();
    @Accessor("genNetherCaves") void multicore$setCaves(MapGenBase v);
    @Accessor("genNetherBridge") MapGenNetherBridge multicore$bridge();
}
