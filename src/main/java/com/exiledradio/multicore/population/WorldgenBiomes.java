/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.population;

import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraft.world.storage.WorldInfo;

/**
 * worldgen.threadBiomes: the worldgen thread's own copy of a world's vanilla biome provider.
 *
 * <p>Vanilla's provider runs GenLayers, whose int cache is one for every thread and whose layers keep per-call state,
 * and keeps a BiomeCache; the worldgen thread used to stop at a safe point (wait for the server to park) every time
 * it asked it for biomes, about once per chunk generated in a vanilla world type. The copy is built on the server
 * thread from the same seed, world type and generator settings (firing the same InitBiomeGens event), so it answers
 * with the same biomes; it has its own layers and cache, and on the worldgen thread the int cache hands out the
 * thread's own arrays ({@link #intCache}). Only an exact {@code BiomeProvider} is copied: a subclass (a mod's world
 * type) keeps the safe points.
 */
public final class WorldgenBiomes {

    private static final Object NONE = new Object();
    /** Per world: its copy, or NONE when it has none. */
    private static final Map<World, Object> COPIES = new ConcurrentHashMap<>();
    /** Depth of calls into a copy on this thread: the int cache and biome cache it reaches are its own. */
    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);
    static final AtomicLong CALLS = new AtomicLong();

    private WorldgenBiomes() {
    }

    /** Server thread, before the worldgen thread first works for this world. */
    static void prepare(WorldServer world) {
        if (!MultiCoreConfig.worldgenThreadBiomes || COPIES.containsKey(world)) {
            return;
        }
        Object copy = NONE;
        BiomeProvider p = world.getBiomeProvider();
        if (p.getClass() == BiomeProvider.class) {
            try {
                copy = new Copy(world.getWorldInfo());
                Log.LOGGER.info("Multi-Core: worldgen thread has its own biome provider for dimension {}",
                        world.provider.getDimension());
            } catch (Throwable t) {
                Log.LOGGER.warn("Multi-Core: no own biome provider for dimension {}; biomes stay safe points",
                        world.provider.getDimension(), t);
            }
        }
        COPIES.put(world, copy);
    }

    /** World.getBiomeProvider HEAD: on the worldgen thread, the world's copy; else null. */
    public static BiomeProvider forThread(World world) {
        if (!WorldgenThread.onWorldgenThread()) {
            return null;
        }
        Object c = COPIES.get(world);
        return c instanceof BiomeProvider ? (BiomeProvider) c : null;
    }

    /** True inside a copy's call on this thread: the GenLayers and biome cache in use are the copy's own. */
    static boolean inCopy() {
        return DEPTH.get()[0] > 0;
    }

    static void forget(World world) {
        COPIES.remove(world);
    }

    // ---- the worldgen thread's own int cache (IntCache's vanilla logic, one per thread) ----

    private static final ThreadLocal<Pool> POOL = ThreadLocal.withInitial(Pool::new);

    /** IntCache.getIntCache on the worldgen thread. */
    public static int[] intCache(int size) {
        return POOL.get().get(size);
    }

    /** IntCache.resetIntCache on the worldgen thread. */
    public static void resetIntCache() {
        POOL.get().reset();
    }

    private static final class Pool {
        int largeSize = 256;
        final java.util.ArrayList<int[]> freeSmall = new java.util.ArrayList<>();
        final java.util.ArrayList<int[]> inUseSmall = new java.util.ArrayList<>();
        final java.util.ArrayList<int[]> freeLarge = new java.util.ArrayList<>();
        final java.util.ArrayList<int[]> inUseLarge = new java.util.ArrayList<>();

        int[] get(int size) {
            if (size <= 256) {
                int[] a = freeSmall.isEmpty() ? new int[256] : freeSmall.remove(freeSmall.size() - 1);
                inUseSmall.add(a);
                return a;
            }
            if (size > largeSize) {
                largeSize = size;
                freeLarge.clear();
                inUseLarge.clear();
                int[] a = new int[largeSize];
                inUseLarge.add(a);
                return a;
            }
            int[] a = freeLarge.isEmpty() ? new int[largeSize] : freeLarge.remove(freeLarge.size() - 1);
            inUseLarge.add(a);
            return a;
        }

        void reset() {
            if (!freeLarge.isEmpty()) {
                freeLarge.remove(freeLarge.size() - 1);
            }
            if (!freeSmall.isEmpty()) {
                freeSmall.remove(freeSmall.size() - 1);
            }
            freeLarge.addAll(inUseLarge);
            freeSmall.addAll(inUseSmall);
            inUseLarge.clear();
            inUseSmall.clear();
        }
    }

    /** Vanilla's provider; every call that can reach its layers or cache is marked as the copy's. */
    private static final class Copy extends BiomeProvider {

        Copy(WorldInfo info) {
            super(info);
        }

        private int calls;

        /** Also drops the copy's old cache entries now and then (the server's world tick only cleans its own). */
        private void enter() {
            int[] d = DEPTH.get();
            if (d[0] == 0 && (++calls & 63) == 0) {
                super.cleanupCache();
            }
            d[0]++;
            CALLS.incrementAndGet();
        }

        private static void exit() {
            DEPTH.get()[0]--;
        }

        @Override
        public Biome getBiome(BlockPos pos) {
            enter();
            try {
                return super.getBiome(pos);
            } finally {
                exit();
            }
        }

        @Override
        public Biome getBiome(BlockPos pos, Biome defaultBiome) {
            enter();
            try {
                return super.getBiome(pos, defaultBiome);
            } finally {
                exit();
            }
        }

        @Override
        public Biome[] getBiomesForGeneration(Biome[] biomes, int x, int z, int width, int height) {
            enter();
            try {
                return super.getBiomesForGeneration(biomes, x, z, width, height);
            } finally {
                exit();
            }
        }

        @Override
        public Biome[] getBiomes(Biome[] oldBiomeList, int x, int z, int width, int depth) {
            enter();
            try {
                return super.getBiomes(oldBiomeList, x, z, width, depth);
            } finally {
                exit();
            }
        }

        @Override
        public Biome[] getBiomes(Biome[] listToReuse, int x, int z, int width, int length, boolean cacheFlag) {
            enter();
            try {
                return super.getBiomes(listToReuse, x, z, width, length, cacheFlag);
            } finally {
                exit();
            }
        }

        @Override
        public boolean areBiomesViable(int x, int z, int radius, List<Biome> allowed) {
            enter();
            try {
                return super.areBiomesViable(x, z, radius, allowed);
            } finally {
                exit();
            }
        }

        @Override
        public BlockPos findBiomePosition(int x, int z, int range, List<Biome> biomes, Random random) {
            enter();
            try {
                return super.findBiomePosition(x, z, range, biomes, random);
            } finally {
                exit();
            }
        }
    }
}
