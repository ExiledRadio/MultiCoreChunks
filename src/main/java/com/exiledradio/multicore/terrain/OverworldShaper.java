/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.terrain;

import java.util.Random;

import com.exiledradio.multicore.mixin.terrain.ChunkGeneratorOverworldAccessor;

import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkGeneratorSettings;
import net.minecraft.world.gen.MapGenBase;

/**
 * ChunkGeneratorOverworld: workers do noise fill, biome surface, caves, ravines; the server thread records structure
 * starts, builds the Chunk, sets biome bytes and skylight. Biome grids are computed on the server thread at submit.
 */
final class OverworldShaper extends Shaper<ChunkGeneratorOverworld> {

    static final OverworldShaper INSTANCE = new OverworldShaper();

    @Override
    String name() {
        return "overworld";
    }

    @Override
    World world(ChunkGeneratorOverworld gen) {
        return ((ChunkGeneratorOverworldAccessor) gen).multicore$world();
    }

    @Override
    TerrainSafety check(WorldServer world, ChunkGeneratorOverworld gen) {
        return TerrainSafety.check(world, gen);
    }

    @Override
    void warmUp(WorldServer world, TerrainSafety safety) {
        safety.warmUp(world);
    }

    /**
     * Same world, settings, noise generators (read-only during shaping) and biome weights; its own Random, scratch
     * arrays, cave and ravine carvers. Built without the constructor, so no terrain events fire.
     */
    @Override
    ChunkGeneratorOverworld copy(ChunkGeneratorOverworld real) {
        ChunkGeneratorOverworld c = TerrainPipeline.Allocation.allocate(ChunkGeneratorOverworld.class);
        ChunkGeneratorOverworldAccessor r = (ChunkGeneratorOverworldAccessor) real;
        ChunkGeneratorOverworldAccessor a = (ChunkGeneratorOverworldAccessor) c;
        a.multicore$setRand(new Random());
        a.multicore$setMinLimit(r.multicore$minLimit());
        a.multicore$setMaxLimit(r.multicore$maxLimit());
        a.multicore$setMain(r.multicore$main());
        a.multicore$setSurface(r.multicore$surface());
        c.scaleNoise = real.scaleNoise;
        c.depthNoise = real.depthNoise;
        c.forestNoise = real.forestNoise;
        a.multicore$setWorld(r.multicore$world());
        a.multicore$setMapFeatures(false);
        a.multicore$setTerrainType(r.multicore$terrainType());
        a.multicore$setHeightMap(new double[825]);
        a.multicore$setBiomeWeights(r.multicore$biomeWeights());
        a.multicore$setSettings(r.multicore$settings());
        a.multicore$setOceanBlock(r.multicore$oceanBlock());
        a.multicore$setDepthBuffer(new double[256]);
        a.multicore$setCaves(TerrainCarvers.copy(r.multicore$caves()));
        a.multicore$setRavines(TerrainCarvers.copy(r.multicore$ravines()));
        return c;
    }

    @Override
    boolean prepare(TerrainPipeline.Job job, WorldServer world, TerrainSafety safety) {
        int x = job.x;
        int z = job.z;
        BiomeProvider biomes = world.getBiomeProvider();
        Biome[] generation10 = biomes.getBiomesForGeneration(null, x * 4 - 2, z * 4 - 2, 10, 10);
        Biome[] blocks16 = biomes.getBiomes(null, x * 16, z * 16, 16, 16);
        if (!safety.biomesSafe(generation10, 100) || !safety.biomesSafe(blocks16, 256)) {
            return false;
        }
        job.generation10 = generation10.clone();
        job.blocks16 = blocks16.clone();
        return true;
    }

    @Override
    void shape(TerrainPipeline.Job job, ChunkGeneratorOverworld copy) {
        ChunkGeneratorOverworldAccessor a = (ChunkGeneratorOverworldAccessor) copy;
        int x = job.x;
        int z = job.z;
        a.multicore$rand().setSeed((long) x * 341873128712L + (long) z * 132897987541L);
        ChunkPrimer primer = new ChunkPrimer();
        copy.setBlocksInChunk(x, z, primer);
        World w = a.multicore$world();
        Biome[] biomes = w.getBiomeProvider().getBiomes(null, x * 16, z * 16, 16, 16);
        copy.replaceBiomeBlocks(x, z, primer, biomes);
        ChunkGeneratorSettings s = a.multicore$settings();
        MapGenBase caves = a.multicore$caves();
        MapGenBase ravines = a.multicore$ravines();
        if (s.useCaves) {
            caves.generate(w, x, z, primer);
        }
        if (s.useRavines) {
            ravines.generate(w, x, z, primer);
        }
        job.primer = primer;
    }

    @Override
    Chunk install(TerrainPipeline.Job job, ChunkGeneratorOverworld real, WorldServer world) {
        int x = job.x;
        int z = job.z;
        ChunkPrimer primer = job.primer;
        ChunkGeneratorOverworldAccessor r = (ChunkGeneratorOverworldAccessor) real;
        if (r.multicore$mapFeatures()) {
            ChunkGeneratorSettings s = r.multicore$settings();
            if (s.useMineShafts) {
                r.multicore$mineshafts().generate(world, x, z, primer);
            }
            if (s.useVillages) {
                r.multicore$villages().generate(world, x, z, primer);
            }
            if (s.useStrongholds) {
                r.multicore$strongholds().generate(world, x, z, primer);
            }
            if (s.useTemples) {
                r.multicore$temples().generate(world, x, z, primer);
            }
            if (s.useMonuments) {
                r.multicore$monuments().generate(world, x, z, primer);
            }
            if (s.useMansions) {
                r.multicore$mansions().generate(world, x, z, primer);
            }
        }
        Chunk chunk = new Chunk(world, primer, x, z);
        byte[] ids = chunk.getBiomeArray();
        for (int i = 0; i < ids.length; i++) {
            ids[i] = (byte) Biome.getIdForBiome(job.blocks16[i]);
        }
        chunk.generateSkylightMap();
        return chunk;
    }
}
