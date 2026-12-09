/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.terrain;

import com.exiledradio.multicore.mixin.terrain.ChunkGeneratorHellAccessor;

import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorHell;

/**
 * ChunkGeneratorHell: workers do heights, surfaces (soul sand, gravel, bedrock) and nether caves; the server thread
 * records fortress starts and builds the Chunk. No biome is read while shaping.
 *
 * <p>Vanilla's populate keeps using the generator's Random where generateChunk left it (it never reseeds), so install
 * puts the world's generator in the state the worker's copy ended in.
 */
final class NetherShaper extends Shaper<ChunkGeneratorHell> {

    static final NetherShaper INSTANCE = new NetherShaper();

    @Override
    String name() {
        return "nether";
    }

    @Override
    World world(ChunkGeneratorHell gen) {
        return ((ChunkGeneratorHellAccessor) gen).multicore$world();
    }

    @Override
    TerrainSafety check(WorldServer world, ChunkGeneratorHell gen) {
        return TerrainSafety.checkNether(world, gen);
    }

    /** Shared noise generators and world; own Random and nether cave carver; scratch arrays start empty. */
    @Override
    ChunkGeneratorHell copy(ChunkGeneratorHell real) {
        ChunkGeneratorHell c = TerrainPipeline.Allocation.allocate(ChunkGeneratorHell.class);
        ChunkGeneratorHellAccessor r = (ChunkGeneratorHellAccessor) real;
        ChunkGeneratorHellAccessor a = (ChunkGeneratorHellAccessor) c;
        a.multicore$setWorld(r.multicore$world());
        a.multicore$setGenerateStructures(false);
        a.multicore$setRand(new SeedTrackingRandom());
        a.multicore$setLPerlin1(r.multicore$lPerlin1());
        a.multicore$setLPerlin2(r.multicore$lPerlin2());
        a.multicore$setPerlin1(r.multicore$perlin1());
        a.multicore$setSlowsandGravel(r.multicore$slowsandGravel());
        a.multicore$setNetherrackExclusivity(r.multicore$netherrackExclusivity());
        c.scaleNoise = real.scaleNoise;
        c.depthNoise = real.depthNoise;
        a.multicore$setCaves(TerrainCarvers.copy(r.multicore$caves()));
        return c;
    }

    @Override
    boolean prepare(TerrainPipeline.Job job, WorldServer world, TerrainSafety safety) {
        return true;
    }

    @Override
    void shape(TerrainPipeline.Job job, ChunkGeneratorHell copy) {
        ChunkGeneratorHellAccessor a = (ChunkGeneratorHellAccessor) copy;
        int x = job.x;
        int z = job.z;
        SeedTrackingRandom rand = (SeedTrackingRandom) a.multicore$rand();
        rand.setSeed((long) x * 341873128712L + (long) z * 132897987541L);
        ChunkPrimer primer = new ChunkPrimer();
        copy.prepareHeights(x, z, primer);
        copy.buildSurfaces(x, z, primer);
        a.multicore$caves().generate(a.multicore$world(), x, z, primer);
        job.randSeed = rand.seedForCopy();
        job.primer = primer;
    }

    @Override
    Chunk install(TerrainPipeline.Job job, ChunkGeneratorHell real, WorldServer world) {
        int x = job.x;
        int z = job.z;
        ChunkPrimer primer = job.primer;
        ChunkGeneratorHellAccessor r = (ChunkGeneratorHellAccessor) real;
        r.multicore$rand().setSeed(job.randSeed);
        if (r.multicore$generateStructures()) {
            r.multicore$bridge().generate(world, x, z, primer);
        }
        Chunk chunk = new Chunk(world, primer, x, z);
        Biome[] biomes = world.getBiomeProvider().getBiomes(null, x * 16, z * 16, 16, 16);
        byte[] ids = chunk.getBiomeArray();
        for (int i = 0; i < ids.length; i++) {
            ids[i] = (byte) Biome.getIdForBiome(biomes[i]);
        }
        chunk.resetRelightChecks();
        return chunk;
    }
}
