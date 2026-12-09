/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.terrain;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.pool.WorkerPool;

import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorEnd;
import net.minecraft.world.gen.ChunkGeneratorHell;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;

/**
 * Terrain shaping job (plan 3.4) for vanilla's overworld, Nether and End generators.
 *
 * <p>Workers shape, the server thread installs:
 * <ol>
 * <li>Server thread, when a chunk is generated: every not-yet-generated chunk within {@code terrain.prefetchRadius}
 * gets a job. Biome grids a worker needs are computed right there, from the world's own biome provider, so no biome
 * layer (and no IntCache) ever runs off the server thread.</li>
 * <li>Worker: on its own copy of the generator (own Random and scratch arrays, shared read-only noise generators),
 * the steps of {@code generateChunk} up to the structures. The world's biome provider answers with the precomputed
 * grids ({@link FixedBiomeProvider}).</li>
 * <li>Server thread, in {@code generateChunk}: the world's own generator records structure starts, then the Chunk is
 * built from the primer, as vanilla does.</li>
 * </ol>
 * What each generator splits off is its {@link Shaper}. Unknown biome classes, foreign mixins on the classes a worker
 * runs, listeners of the events that fire on the worker, or a modded carver all keep the chunk (or the whole world)
 * on the vanilla path.
 */
public final class TerrainPipeline<G extends IChunkGenerator> {

    private static volatile boolean active;
    private static final ThreadLocal<BiomeProvider> WORKER_BIOMES = new ThreadLocal<>();
    private static final ThreadLocal<Job> SHAPING = new ThreadLocal<>();
    /** Per generator object: its pipeline, or the world it belongs to when it is not eligible. */
    private static final Map<IChunkGenerator, Object> CHECKED = new IdentityHashMap<>();

    static final AtomicLong SUBMITTED = new AtomicLong();
    static final AtomicLong USED = new AtomicLong();
    static final AtomicLong INLINE = new AtomicLong();
    static final AtomicLong WAITED = new AtomicLong();
    static final AtomicLong WAIT_NANOS = new AtomicLong();
    static final AtomicLong VANILLA = new AtomicLong();
    static final AtomicLong UNSAFE_BIOME = new AtomicLong();
    static final AtomicLong FAILED = new AtomicLong();
    static final AtomicLong EXPIRED = new AtomicLong();

    private final WorldServer world;
    private final Shaper<G> shaper;
    private final G real;
    private final G inlineCopy;
    private final BlockingQueue<G> copies;
    private final Map<Long, Job> jobs = new HashMap<>();
    private final TerrainSafety safety;
    private int tick;

    /** True while a chunk is being shaped on this thread (worker, or a job run inline on the server thread). */
    public static boolean shaping() {
        return active && SHAPING.get() != null;
    }

    /**
     * For compat modules: work a mod's shaping code does on the side (notes kept in world-level state) is held and
     * run on the server thread when the chunk is installed, at the point vanilla's generateChunk would have run it.
     */
    public static void deferToInstall(Runnable action) {
        Job job = SHAPING.get();
        if (job == null) {
            action.run();
        } else {
            job.deferred.add(action);
        }
    }

    /** Called by the world's provider on the worker: the chunk's precomputed grids, or null elsewhere. */
    public static BiomeProvider workerBiomes() {
        return active ? WORKER_BIOMES.get() : null;
    }

    private TerrainPipeline(WorldServer world, Shaper<G> shaper, G real, TerrainSafety safety) {
        this.world = world;
        this.shaper = shaper;
        this.real = real;
        this.safety = safety;
        int n = WorkerPool.get().threads();
        this.copies = new ArrayBlockingQueue<>(n);
        for (int i = 0; i < n; i++) {
            copies.add(shaper.copy(real));
        }
        this.inlineCopy = shaper.copy(real);
    }

    /** Server thread, from the overworld generator's generateChunk: a chunk the workers shaped, or null. */
    public static Chunk finish(ChunkGeneratorOverworld gen, int x, int z) {
        return finish(OverworldShaper.INSTANCE, gen, x, z, true);
    }

    /** Server thread, from the Nether generator's generateChunk: a chunk the workers shaped, or null. */
    public static Chunk finish(ChunkGeneratorHell gen, int x, int z) {
        return finish(NetherShaper.INSTANCE, gen, x, z, MultiCoreConfig.terrainNether);
    }

    /** Server thread, from the End generator's generateChunk: a chunk the workers shaped, or null. */
    public static Chunk finish(ChunkGeneratorEnd gen, int x, int z) {
        return finish(EndShaper.INSTANCE, gen, x, z, MultiCoreConfig.terrainEnd);
    }

    private static <G extends IChunkGenerator> Chunk finish(Shaper<G> shaper, G gen, int x, int z, boolean enabled) {
        if (!MultiCoreConfig.terrain || !enabled) {
            return null;
        }
        World w = shaper.world(gen);
        if (!(w instanceof WorldServer) || w.isRemote) {
            return null;
        }
        MinecraftServer server = w.getMinecraftServer();
        if (server == null || !server.isCallingFromMinecraftThread()) {
            return null;
        }
        TerrainPipeline<G> p = forGenerator((WorldServer) w, shaper, gen);
        return p == null ? null : p.finishChunk(x, z);
    }

    @SuppressWarnings("unchecked")
    private static <G extends IChunkGenerator> TerrainPipeline<G> forGenerator(WorldServer world, Shaper<G> shaper,
            G gen) {
        Object known = CHECKED.get(gen);
        if (known instanceof TerrainPipeline) {
            return (TerrainPipeline<G>) known;
        }
        if (known != null) {
            return null;
        }
        if (world.getChunkProvider().chunkGenerator != gen) {
            // A copy, or a generator something else made: not the world's own.
            CHECKED.put(gen, world);
            return null;
        }
        TerrainSafety safety = shaper.check(world, gen);
        if (!safety.eligible()) {
            Log.LOGGER.warn("Multi-Core terrain: dimension {} ({}) stays on the server thread: {}",
                    world.provider.getDimension(), shaper.name(), safety.reasons());
            CHECKED.put(gen, world);
            return null;
        }
        shaper.warmUp(world, safety);
        TerrainPipeline<G> p = new TerrainPipeline<>(world, shaper, gen, safety);
        CHECKED.put(gen, p);
        active = true;
        Log.LOGGER.info("Multi-Core terrain: dimension {} ({}) shapes chunks on {} workers (prefetch radius {})",
                world.provider.getDimension(), shaper.name(), p.copies.size(), MultiCoreConfig.terrainPrefetchRadius);
        return p;
    }

    private Chunk finishChunk(int x, int z) {
        long key = ChunkPos.asLong(x, z);
        Job job = jobs.remove(key);
        if (job == null && MultiCoreConfig.terrainAlwaysThreaded) {
            job = submit(x, z, 0);
            if (job != null) {
                jobs.remove(key);
            }
        }
        if (job == null) {
            VANILLA.incrementAndGet();
            prefetchAround(x, z);
            return null;
        }
        if (job.claim()) {
            // No worker took it yet: shape it here, on the server thread's own copy, rather than wait.
            INLINE.incrementAndGet();
            shape(job, inlineCopy);
        } else if (job.done.getCount() > 0) {
            WAITED.incrementAndGet();
            long t = System.nanoTime();
            try {
                job.done.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
            WAIT_NANOS.addAndGet(System.nanoTime() - t);
        }
        if (job.error != null) {
            if (FAILED.getAndIncrement() < 10) {
                Log.LOGGER.warn("Multi-Core terrain: chunk {}, {} falls back to the server thread", x, z, job.error);
            }
            prefetchAround(x, z);
            return null;
        }
        USED.incrementAndGet();
        // Side work the shaping code deferred (in vanilla it ran inside generateChunk, before the structures).
        for (Runnable deferred : job.deferred) {
            deferred.run();
        }
        Chunk chunk = shaper.install(job, real, world);
        prefetchAround(x, z);
        return chunk;
    }

    private void prefetchAround(int x, int z) {
        int radius = MultiCoreConfig.terrainPrefetchRadius;
        if (radius <= 0) {
            return;
        }
        if (++tick % 200 == 0) {
            expire();
        }
        for (int r = 1; r <= radius; r++) {
            for (int dx = -r; dx <= r; dx++) {
                for (int dz = -r; dz <= r; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    if (jobs.size() >= MultiCoreConfig.terrainMaxJobs) {
                        return;
                    }
                    submit(x + dx, z + dz, r);
                }
            }
        }
    }

    /** Server thread: a job for (x, z) if it still needs generating and its biomes are all known safe. */
    private Job submit(int x, int z, int priority) {
        long key = ChunkPos.asLong(x, z);
        if (jobs.containsKey(key)) {
            return null;
        }
        ChunkProviderServer provider = world.getChunkProvider();
        if (provider.getLoadedChunk(x, z) != null || provider.isChunkGeneratedAt(x, z)) {
            return null;
        }
        Job job = new Job(x, z);
        if (!shaper.prepare(job, world, safety)) {
            UNSAFE_BIOME.incrementAndGet();
            return null;
        }
        jobs.put(key, job);
        SUBMITTED.incrementAndGet();
        WorkerPool.get().submit(priority, () -> {
            if (!job.claim()) {
                return;
            }
            G copy;
            try {
                copy = copies.take();
            } catch (InterruptedException e) {
                job.error = e;
                job.done.countDown();
                return;
            }
            try {
                shape(job, copy);
            } finally {
                copies.add(copy);
            }
        });
        return job;
    }

    /** The shaper's steps on a copy, with the chunk's biome grids as the world's provider; never touches the world. */
    private void shape(Job job, G copy) {
        BiomeProvider previous = WORKER_BIOMES.get();
        WORKER_BIOMES.set(new FixedBiomeProvider(job.x, job.z, job.generation10, job.blocks16));
        SHAPING.set(job);
        try {
            shaper.shape(job, copy);
        } catch (Throwable t) {
            job.error = t;
        } finally {
            SHAPING.remove();
            if (previous == null) {
                WORKER_BIOMES.remove();
            } else {
                WORKER_BIOMES.set(previous);
            }
            job.done.countDown();
        }
    }

    /** Drops finished jobs nobody asked for (the chunk was loaded instead, or the area was left). */
    private void expire() {
        long now = System.nanoTime();
        Iterator<Job> it = jobs.values().iterator();
        while (it.hasNext()) {
            Job j = it.next();
            if (j.done.getCount() == 0 && now - j.created > 120_000_000_000L) {
                it.remove();
                EXPIRED.incrementAndGet();
            }
        }
    }

    public static void worldUnloaded(World world) {
        CHECKED.values().removeIf(v -> v == world || v instanceof TerrainPipeline && ((TerrainPipeline<?>) v).world == world);
        boolean any = false;
        for (Object v : CHECKED.values()) {
            any |= v instanceof TerrainPipeline;
        }
        active = any;
    }

    public static String stats() {
        return String.format("terrain submitted=%d used=%d inline=%d waited=%d (%.1f ms) vanilla=%d unsafeBiome=%d failed=%d expired=%d",
                SUBMITTED.get(), USED.get(), INLINE.get(), WAITED.get(), WAIT_NANOS.get() / 1e6, VANILLA.get(),
                UNSAFE_BIOME.get(), FAILED.get(), EXPIRED.get());
    }

    static final class Job {
        final int x;
        final int z;
        /** Set by the shaper on the server thread before submit; null where the generator reads no biomes. */
        Biome[] generation10;
        Biome[] blocks16;
        /** Nether: the seed that puts the world's generator's Random where the worker's copy left it. */
        volatile long randSeed;
        final long created = System.nanoTime();
        final CountDownLatch done = new CountDownLatch(1);
        private final AtomicBoolean claimed = new AtomicBoolean();
        volatile ChunkPrimer primer;
        final List<Runnable> deferred = new java.util.concurrent.CopyOnWriteArrayList<>();
        volatile Throwable error;

        Job(int x, int z) {
            this.x = x;
            this.z = z;
        }

        boolean claim() {
            return claimed.compareAndSet(false, true);
        }
    }

    /** Instances without a constructor call. */
    static final class Allocation {
        private static final sun.misc.Unsafe UNSAFE;

        static {
            try {
                Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
                f.setAccessible(true);
                UNSAFE = (sun.misc.Unsafe) f.get(null);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        @SuppressWarnings("unchecked")
        static <T> T allocate(Class<T> type) {
            try {
                return (T) UNSAFE.allocateInstance(type);
            } catch (InstantiationException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
