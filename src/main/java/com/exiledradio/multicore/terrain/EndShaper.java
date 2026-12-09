/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.terrain;

import java.util.Random;

import com.exiledradio.multicore.mixin.terrain.ChunkGeneratorEndAccessor;

import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorEnd;

/**
 * ChunkGeneratorEnd: workers do the island heights and end stone surface; the server thread records end city starts,
 * builds the Chunk, sets biome bytes and skylight. No biome is read while shaping.
 *
 * <p>Shaping draws nothing from the generator's Random, so after vanilla's generateChunk it holds the chunk seed,
 * which populate goes on from: install sets the same.
 */
final class EndShaper extends Shaper<ChunkGeneratorEnd> {

    static final EndShaper INSTANCE = new EndShaper();

    @Override
    String name() {
        return "end";
    }

    @Override
    World world(ChunkGeneratorEnd gen) {
        return ((ChunkGeneratorEndAccessor) gen).multicore$world();
    }

    @Override
    TerrainSafety check(WorldServer world, ChunkGeneratorEnd gen) {
        return TerrainSafety.checkEnd(world, gen);
    }

    /** Shared noise generators, world and spawn point; own Random; scratch arrays start empty. */
    @Override
    ChunkGeneratorEnd copy(ChunkGeneratorEnd real) {
        ChunkGeneratorEnd c = TerrainPipeline.Allocation.allocate(ChunkGeneratorEnd.class);
        ChunkGeneratorEndAccessor r = (ChunkGeneratorEndAccessor) real;
        ChunkGeneratorEndAccessor a = (ChunkGeneratorEndAccessor) c;
        a.multicore$setWorld(r.multicore$world());
        a.multicore$setMapFeatures(false);
        a.multicore$setSpawnPoint(r.multicore$spawnPoint());
        a.multicore$setRand(new Random());
        a.multicore$setLPerlin1(r.multicore$lPerlin1());
        a.multicore$setLPerlin2(r.multicore$lPerlin2());
        a.multicore$setPerlin1(r.multicore$perlin1());
        c.noiseGen5 = real.noiseGen5;
        c.noiseGen6 = real.noiseGen6;
        a.multicore$setIslandNoise(r.multicore$islandNoise());
        return c;
    }

    @Override
    boolean prepare(TerrainPipeline.Job job, WorldServer world, TerrainSafety safety) {
        return true;
    }

    @Override
    void shape(TerrainPipeline.Job job, ChunkGeneratorEnd copy) {
        ChunkGeneratorEndAccessor a = (ChunkGeneratorEndAccessor) copy;
        int x = job.x;
        int z = job.z;
        a.multicore$setChunkX(x);
        a.multicore$setChunkZ(z);
        a.multicore$rand().setSeed(chunkSeed(x, z));
        ChunkPrimer primer = new ChunkPrimer();
        copy.setBlocksInChunk(x, z, primer);
        copy.buildSurfaces(primer);
        job.primer = primer;
    }

    @Override
    Chunk install(TerrainPipeline.Job job, ChunkGeneratorEnd real, WorldServer world) {
        int x = job.x;
        int z = job.z;
        ChunkPrimer primer = job.primer;
        ChunkGeneratorEndAccessor r = (ChunkGeneratorEndAccessor) real;
        r.multicore$setChunkX(x);
        r.multicore$setChunkZ(z);
        r.multicore$rand().setSeed(chunkSeed(x, z));
        Biome[] biomes = world.getBiomeProvider().getBiomes(r.multicore$biomes(), x * 16, z * 16, 16, 16);
        r.multicore$setBiomes(biomes);
        if (r.multicore$mapFeatures()) {
            r.multicore$endCities().generate(world, x, z, primer);
        }
        Chunk chunk = new Chunk(world, primer, x, z);
        byte[] ids = chunk.getBiomeArray();
        for (int i = 0; i < ids.length; i++) {
            ids[i] = (byte) Biome.getIdForBiome(biomes[i]);
        }
        chunk.generateSkylightMap();
        return chunk;
    }

    private static long chunkSeed(int x, int z) {
        return (long) x * 341873128712L + (long) z * 132897987541L;
    }
}
