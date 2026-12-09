/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.api;

/** The kinds of work Multi-Core can move off the server thread. A class is declared safe per job. */
public enum Job {
    /** Reading and parsing saved chunks. */
    CHUNK_LOADING,
    /** Chunk terrain shaping: an IChunkGenerator's generateChunk, its biome layers and carvers. */
    TERRAIN,
    /** Light updates. */
    LIGHTING,
    /** Population: decorators, WorldGenerators and IWorldGenerators. */
    DECORATION,
    /** Path searches: entity classes, AI tasks, and blocks whose path node type is asked. */
    PATHFINDING,
    /** Ticking a dimension on its own thread: event listeners and anything reached during a world tick. */
    DIMENSION_TICK,
    /** Building a saved chunk's block arrays on workers: mixins on the classes chunk saving reads. */
    CHUNK_SAVING
}
