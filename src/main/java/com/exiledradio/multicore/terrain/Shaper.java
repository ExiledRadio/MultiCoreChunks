/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.terrain;

import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.IChunkGenerator;

/**
 * One vanilla generator's split of {@code generateChunk}: what the workers shape on a copy, what the server thread
 * installs with the world's own generator. {@link TerrainPipeline} does the scheduling for all of them.
 */
abstract class Shaper<G extends IChunkGenerator> {

    /** For the log: "overworld", "nether", "end". */
    abstract String name();

    abstract World world(G gen);

    /** Once per world: whether this generator may shape on workers at all. */
    abstract TerrainSafety check(WorldServer world, G gen);

    /** Server thread, once the world qualifies: lazy state workers would otherwise build. */
    void warmUp(WorldServer world, TerrainSafety safety) {
    }

    /** A worker copy: shares the read-only noise generators, owns its Random, scratch arrays and carvers. */
    abstract G copy(G real);

    /**
     * Server thread, when the job is made: the biome grids the worker may ask for. False keeps the chunk on the
     * vanilla path (a biome not known to be safe).
     */
    abstract boolean prepare(TerrainPipeline.Job job, WorldServer world, TerrainSafety safety);

    /** Worker (or the server thread on a private copy): vanilla's steps up to the structures; sets job.primer. */
    abstract void shape(TerrainPipeline.Job job, G copy);

    /** Server thread: the rest of vanilla's generateChunk, with the world's own generator. */
    abstract Chunk install(TerrainPipeline.Job job, G real, WorldServer world);
}
