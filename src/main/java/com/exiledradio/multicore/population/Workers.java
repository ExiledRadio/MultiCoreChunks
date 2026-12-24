/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.population;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.stages.Stages;
import net.minecraft.block.BlockFalling;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraftforge.fml.common.IWorldGenerator;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiConsumer;

/**
 * P7 W1 (worldgen.parallel, tests only): chunk population on worker threads.
 *
 * <p>A population (Chunk.populate(IChunkGenerator) of a chunk not yet populated) is queued instead of run. At the
 * start of each world tick, and whenever worldgen.parallelBatch are queued, the queue is worked in rounds: each round
 * takes, in queue order, the jobs whose lease (the 2x2 population area plus worldgen.parallelMargin chunks) overlaps
 * no lease taken or passed over before it in this round, so two populations that could touch the same chunk keep their
 * order. The server lights the round's chunks (Chunk.checkLight, as vanilla does first), then waits while the workers
 * run the jobs, then commits them in queue order.
 *
 * <p>A job runs the world generator's populate step under one global lock (vanilla decoration and everything it
 * fires is not safe to run twice at once), then Forge's world generators in Forge's order with Forge's seeds: those in
 * worldgen.parallelGenerators with no lock, those in worldgen.parallelExclusive under a second shared lock. The first
 * other generator stops the job there; it and every generator after it run on the server when the job is committed.
 * The job runs under P6.1's guard: its writes are journaled, ticks, entity spawns, tile entity list adds, block
 * notices and light checks are held and replayed at commit; a look outside the lease, at a chunk not loaded, at world
 * data or at state every world shares stops it, and at commit its writes are undone and the whole population runs
 * again on the server, plainly.
 */
public final class Workers {

    /** A queued population. */
    static final class Job {
        final WorldServer world;
        final Chunk chunk;
        final IChunkGenerator generator;
        final int x;
        final int z;
        GeneratorGuard.Guard guard;
        /** Index in the generator list from which the server runs the rest; -1 none. */
        int restFrom = -1;
        /** The whole generator step runs on the server (C&amp;C's ore loop with other mods' generators in it). */
        boolean wholeStep;
        List<IWorldGenerator> generators;
        long chunkSeed;
        String step;
        RuntimeException failure;
        /** Its lease is not all loaded: run plainly on the server in its commit slot (a cascade can't be undone). */
        boolean serverOnly;
        /** One guard per generator run on the worker (P6.1's unit): an escape undoes only that generator. */
        final List<GeneratorGuard.Guard> genGuards = new ArrayList<>();
        GeneratorGuard.Guard escapedGen;
        /** P8.3: the lease (2 x 2 plus worldgen.parallelMargin), its chunks taken when handed over. */
        int minX, minZ, maxX, maxZ;
        Chunk[] lease;
        /** World time at which it first waited for margin chunks, or -1. */
        long waitsSince = -1;
        long distance;
        /** The server gave up waiting for this job (its generator blocked): what is left of it runs at commit. */
        boolean abandoned;
        boolean populated;
        /** Thrown by a generator that ran on the server thread for this job. */
        Throwable serverFailure;

        boolean leaseHas(int cx, int cz) {
            return cx >= minX && cx <= maxX && cz >= minZ && cz <= maxZ;
        }

        /** The leased chunk, or null outside the lease. */
        Chunk leased(int cx, int cz) {
            if (lease == null || !leaseHas(cx, cz)) {
                return null;
            }
            return lease[(cx - minX) * (maxZ - minZ + 1) + (cz - minZ)];
        }

        /** P8 threadGenerate: a chunk generation on the worldgen thread (no chunk yet, nothing leased). */
        Job(WorldServer world, int x, int z) {
            this.world = world;
            this.chunk = null;
            this.generator = null;
            this.x = x;
            this.z = z;
        }

        Job(WorldServer world, Chunk chunk, IChunkGenerator generator) {
            this.world = world;
            this.chunk = chunk;
            this.generator = generator;
            this.x = chunk.x;
            this.z = chunk.z;
        }
    }

    private enum Kind { PARALLEL, EXCLUSIVE, SERVER }

    private static final ReentrantLock POPULATE = new ReentrantLock();
    private static final ReentrantLock EXCLUSIVE = new ReentrantLock();
    private static final Map<World, LinkedHashMap<Long, Job>> QUEUES = new IdentityHashMap<>();
    private static final Map<IWorldGenerator, Kind> KINDS = new IdentityHashMap<>();

    private static volatile boolean started;
    private static boolean draining;
    /** P7 W2: the drain is loading its jobs' margin chunks; their populations queue (for a later drain). */
    private static boolean loadingMargin;
    private static long marginLoads;
    private static long leaseWaits;
    private static boolean committing;
    private static ExecutorService pool;
    private static int threads;
    private static String[] parallelPrefixes;
    private static String[] exclusivePrefixes;
    private static Field sortedField;
    private static MethodHandle oreHeights;
    private static MethodHandle oreHeightsApplies;
    private static MethodHandle lightSync;
    private static ThreadLocal<BiConsumer<EnumSkyBlock, BlockPos>> coreHeld;
    private static Field decorating;

    // Counters.
    private static long edgeJobs;
    private static long reloaded;
    private static long jobs, rounds, drains, committed, escaped, dropped, handedOff, nestedPlain, onServer, genEscapes, onWorkers;
    private static long waitNanos, commitNanos, rerunNanos, restNanos, lightNanos;
    private static final AtomicLong WORK_NANOS = new AtomicLong();
    private static final AtomicLong GEN_NANOS = new AtomicLong();
    private static final AtomicLong POPULATE_WAIT = new AtomicLong();
    private static final AtomicLong EXCLUSIVE_WAIT = new AtomicLong();
    private static final AtomicLong POPULATE_HELD = new AtomicLong();
    private static final Map<String, Long> ESCAPES = new TreeMap<>();
    private static final Map<String, Long> HANDOFFS = new TreeMap<>();
    private static final Map<String, GeneratorGuard.Stat> LOG_STATS = new java.util.HashMap<>();
    private static int maxRound;

    private Workers() {
    }

    /**
     * P7 W2: world data (MapStorage and what it holds) on a worker: one lock, held to the end of the step. It is taken
     * with a timeout, so two workers can't deadlock through it (a timed-out job escapes: undone, rerun on the server).
     */
    private static final ReentrantLock WORLD_DATA = new ReentrantLock();
    private static final AtomicLong WORLD_DATA_WAIT = new AtomicLong();
    private static final AtomicLong WORLD_DATA_TIMEOUTS = new AtomicLong();

    static boolean lockWorldData() {
        if (WORLD_DATA.isHeldByCurrentThread()) {
            return true;
        }
        long t = System.nanoTime();
        try {
            boolean ok = WORLD_DATA.tryLock(200, java.util.concurrent.TimeUnit.MILLISECONDS);
            WORLD_DATA_WAIT.addAndGet(System.nanoTime() - t);
            if (!ok) {
                WORLD_DATA_TIMEOUTS.incrementAndGet();
            }
            return ok;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void releaseWorldData() {
        while (WORLD_DATA.isHeldByCurrentThread()) {
            WORLD_DATA.unlock();
        }
    }

    /** The populate step runs under its lock: state every world shares is the lock holder's alone then. */
    static boolean holdsPopulate() {
        return POPULATE.isHeldByCurrentThread();
    }

    public static boolean enabled() {
        return (MultiCoreConfig.parallel || MultiCoreConfig.worldgenThread) && MultiCoreConfig.stages;
    }

    private static boolean threadMode() {
        return MultiCoreConfig.worldgenThread;
    }

    /** Server started: populations queue from now on. */
    public static synchronized void start() {
        if (!enabled() || started) {
            return;
        }
        GeneratorGuard.init();
        ServerSide.load();
        if (threadMode()) {
            WorldgenThread.start();
        }
        parallelPrefixes = split(MultiCoreConfig.parallelGenerators);
        exclusivePrefixes = split(MultiCoreConfig.parallelExclusive);
        threads = MultiCoreConfig.parallelThreads > 0 ? MultiCoreConfig.parallelThreads
                : Math.max(1, Math.min(8, Runtime.getRuntime().availableProcessors() / 2 - 1));
        AtomicInteger n = new AtomicInteger();
        pool = Executors.newFixedThreadPool(threads, r -> {
            // The server's side: FML answers getEffectiveSide by the thread group.
            Thread t = new Thread(SidedThreadGroups.SERVER, r, "Multi-Core Populate #" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
        try {
            sortedField = GameRegistry.class.getDeclaredField("sortedGeneratorList");
            sortedField.setAccessible(true);
        } catch (ReflectiveOperationException e) {
            Log.LOGGER.warn("Multi-Core: worldgen.parallel off: Forge's generator list not found ({})", e.toString());
            return;
        }
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        try {
            Class<?> c = Class.forName("com.exiledradio.cavesandcliffsbackport.ores.OreHeights");
            oreHeights = lookup.findStatic(c, "generateWorld", MethodType.methodType(void.class, int.class, int.class,
                    World.class, IChunkGenerator.class, net.minecraft.world.chunk.IChunkProvider.class));
            oreHeightsApplies = lookup.findStatic(c, "applies", MethodType.methodType(boolean.class, World.class,
                    IChunkGenerator.class));
        } catch (ReflectiveOperationException | LinkageError e) {
            oreHeights = null;
        }
        try {
            Class<?> c = Class.forName("com.exiledradio.backportcore.light.LightEngine");
            lightSync = lookup.findStatic(c, "sync", MethodType.methodType(void.class, World.class));
            try {
                @SuppressWarnings("unchecked")
                ThreadLocal<BiConsumer<EnumSkyBlock, BlockPos>> held =
                        (ThreadLocal<BiConsumer<EnumSkyBlock, BlockPos>>) c.getField("HELD").get(null);
                c.getMethod("useHeld").invoke(null);
                coreHeld = held;
            } catch (ReflectiveOperationException e) {
                Log.LOGGER.warn("Multi-Core: worldgen.parallel: Backport Core has no held light checks; its column "
                        + "relight writes straight from workers");
            }
        } catch (ReflectiveOperationException | LinkageError e) {
            lightSync = null;
        }
        try {
            decorating = net.minecraft.world.biome.BiomeDecorator.class.getDeclaredField("field_185425_a");
        } catch (NoSuchFieldException e) {
            try {
                decorating = net.minecraft.world.biome.BiomeDecorator.class.getDeclaredField("decorating");
            } catch (NoSuchFieldException e2) {
                decorating = null;
            }
        }
        if (decorating != null) {
            decorating.setAccessible(true);
        }
        started = true;
        if (MultiCoreConfig.parallel) {
            Log.LOGGER.info("Multi-Core: worldgen.parallel on: {} population workers, batch {}, margin {}, C&C ore loop {}, "
                + "Core light {}", threads, MultiCoreConfig.parallelBatch, MultiCoreConfig.parallelMargin,
                oreHeights != null, lightSync != null);
        }
    }

    public static synchronized void stop() {
        WorldgenThread.clearPause();
        drainAll();
        if (threadMode()) {
            for (int i = 0; i < 20 && WorldgenThread.hasTasks(); i++) {
                WorldgenThread.runTasks();
                drainAll();
            }
            WorldgenThread.stop();
        }
        started = false;
        if (pool != null) {
            pool.shutdownNow();
            pool = null;
        }
    }

    private static String[] split(String list) {
        List<String> out = new ArrayList<>();
        for (String s : list.split(",")) {
            if (!s.trim().isEmpty()) {
                out.add(s.trim());
            }
        }
        return out.toArray(new String[0]);
    }

    // ---- hooks ----

    /** HEAD of Chunk.populate(IChunkGenerator): true queues it (the call is cancelled). Server thread. */
    public static boolean defer(Chunk chunk, IChunkGenerator generator) {
        if (!started || (draining && !loadingMargin) || chunk.isTerrainPopulated() || !(chunk.getWorld() instanceof WorldServer)) {
            if (started && committing) {
                nestedPlain++;
            }
            return false;
        }
        WorldServer w = (WorldServer) chunk.getWorld();
        if (!w.getMinecraftServer().isCallingFromMinecraftThread()) {
            return false;
        }
        LinkedHashMap<Long, Job> q = QUEUES.computeIfAbsent(w, k -> new LinkedHashMap<>());
        long key = ChunkPos.asLong(chunk.x, chunk.z);
        Job queued = q.get(key);
        if (queued == null || queued.chunk != chunk) {
            // Unloaded and loaded again before its turn: the queued job is the old copy's. Kept, it was dropped at the
            // next hand-over and nothing asked for this copy's population again: never decorated, so never sent.
            reloaded += queued == null ? 0 : 1;
            q.put(key, new Job(w, chunk, generator));
        }
        return true;
    }

    /** RETURN of Chunk.populate(IChunkProvider, IChunkGenerator): a full queue is worked now. */
    public static void afterLoad(World world) {
        if (!started || draining || threadMode()) {
            return;
        }
        LinkedHashMap<Long, Job> q = QUEUES.get(world);
        if (q != null && q.size() >= Math.max(1, MultiCoreConfig.parallelBatch)) {
            drain((WorldServer) world);
        }
    }

    public static void drainAll() {
        for (World w : new ArrayList<>(QUEUES.keySet())) {
            if (threadMode()) {
                pump((WorldServer) w, true);
            } else {
                drain((WorldServer) w);
            }
        }
    }

    public static void worldUnloaded(World world) {
        if (world instanceof WorldServer) {
            if (threadMode()) {
                pump((WorldServer) world, true);
            } else {
                drain((WorldServer) world);
            }
        }
        QUEUES.remove(world);
        WorldgenThread.forgetWorld(world);
    }

    // ---- P8.3: one worldgen thread (worldgen.thread) ----

    private static MethodHandle lightPopulate;
    private static boolean lightPopulateLooked;

    /**
     * Server thread, start of a world tick (and at unload/stop with all = true): commits what the worldgen thread
     * finished, then hands over every queued population whose lease is loaded, in queue order. With all, waits until
     * the thread has run everything (handing over again whatever commits queued).
     */
    /** Chunks findLost saw last time, per world. */
    private static final Map<World, java.util.Set<Chunk>> LOST = new java.util.WeakHashMap<>();
    private static long rescued;

    /**
     * Every 5 s: a chunk in a player's view that is not decorated, though its 2 x 2 is loaded and no population of it is
     * queued or running, gets one. 1.12 never has such a chunk (whichever of the 2 x 2 loads last decorates it), and nothing
     * would ask again: a hole of four chunks for as long as someone stays. Seen in a player's world (2026-12-23). Only one
     * found twice in a row counts.
     */
    private static void findLost(WorldServer world) {
        ChunkProviderServer provider = world.getChunkProvider();
        LinkedHashMap<Long, Job> q = QUEUES.computeIfAbsent(world, k -> new LinkedHashMap<>());
        java.util.Set<Chunk> before = LOST.get(world);
        java.util.Set<Chunk> now = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Chunk c : provider.loadedChunks.values()) {
            if (c.isTerrainPopulated() || world.getPlayerChunkMap().getEntry(c.x, c.z) == null || WorldgenThread.pending(world, c.x, c.z)
                    || loaded(provider, c.x + 1, c.z) == null || loaded(provider, c.x, c.z + 1) == null
                    || loaded(provider, c.x + 1, c.z + 1) == null) {
                continue;
            }
            Job j = q.get(ChunkPos.asLong(c.x, c.z));
            if (j != null && j.chunk == c) {
                continue;
            }
            if (before == null || !before.contains(c)) {
                now.add(c);
                continue;
            }
            q.put(ChunkPos.asLong(c.x, c.z), new Job(world, c, provider.chunkGenerator));
            if (rescued++ < 10) {
                Log.LOGGER.warn("Multi-Core: chunk {},{} in dimension {} was never decorated and nothing asked for it; decorated now",
                        c.x, c.z, world.provider.getDimension());
            }
        }
        LOST.put(world, now);
    }

    static void pump(WorldServer world, boolean all) {
        if (draining) {
            return;
        }
        draining = true;
        try {
            do {
                WorldgenThread.commitDone();
                WorldgenThread.releaseHeld(world);
                if (!all && world.getTotalWorldTime() % 100 == 0) {
                    findLost(world);
                }
                LinkedHashMap<Long, Job> q = QUEUES.get(world);
                if (q != null && !q.isEmpty() && (all || !autosaveNear(world))) {
                    handOver(world, q, all);
                }
                if (all) {
                    WorldgenThread.finishAll();
                }
            } while (all && QUEUES.get(world) != null && !QUEUES.get(world).isEmpty());
            WorldgenThread.commitDone();
        } finally {
            draining = false;
        }
    }

    /** The last half second before the autosave (every 900 ticks): nothing new starts, so the save has little to wait for. */
    private static boolean autosaveNear(WorldServer world) {
        return world.getMinecraftServer().getTickCounter() % 900 >= 890;
    }

    /** Server thread, before ChunkProviderServer saves every chunk (autosave, save-all, pause screen). */
    public static void beforeSave() {
        if (!started || draining || !threadMode()) {
            return;
        }
        draining = true;
        try {
            WorldgenThread.finishForSave();
        } finally {
            draining = false;
        }
        WorldgenThread.runTasks(); // what those populations left to the server thread belongs to their chunks
    }

    /** A job handed over and taken back before it began: in line again, its chunk marked undecorated as before. */
    static void putBack(Job j) {
        j.chunk.setTerrainPopulated(false); // checkLight set it when it was handed over
        j.chunk.markDirty();
        jobs--;
        QUEUES.computeIfAbsent(j.world, k -> new LinkedHashMap<>()).putIfAbsent(ChunkPos.asLong(j.x, j.z), j);
    }

    private static void handOver(WorldServer world, LinkedHashMap<Long, Job> q, boolean all) {
        ChunkProviderServer provider = world.getChunkProvider();
        int m = Math.max(0, MultiCoreConfig.parallelMargin);
        int room = all ? Integer.MAX_VALUE : WorldgenThread.room();
        long[] waiting = all ? new long[0] : WorldgenThread.waiting(world);
        int nearer = 0, given = 0;
        List<Job> order = new ArrayList<>(q.values());
        if (!all) {
            // Nearest to a player first; the rest wait here, where they lease nothing.
            for (Job j : order) {
                j.distance = WorldgenThread.playerDistance(world, j.x, j.z);
            }
            order.sort((a, b) -> Long.compare(a.distance, b.distance));
        }
        for (Job j : order) {
            long key = ChunkPos.asLong(j.x, j.z);
            if (loaded(provider, j.x, j.z) != j.chunk || j.chunk.isTerrainPopulated()) {
                q.remove(key);
                dropped++;
                continue;
            }
            while (nearer < waiting.length && waiting[nearer] <= j.distance) {
                nearer++;
            }
            if (nearer + given >= room || !all && waiting.length + given >= 256) {
                continue;
            }
            j.minX = j.x - m;
            j.minZ = j.z - m;
            j.maxX = j.x + 1 + m;
            j.maxZ = j.z + 1 + m;
            boolean loaded = true;
            boolean own = true;
            boolean coming = false;
            for (int x = j.minX; x <= j.maxX; x++) {
                for (int z = j.minZ; z <= j.maxZ; z++) {
                    if (loaded(provider, x, z) == null) {
                        loaded = false;
                        own &= x < j.x || x > j.x + 1 || z < j.z || z > j.z + 1;
                        coming |= world.getPlayerChunkMap().getEntry(x, z) != null;
                    }
                }
            }
            if (!loaded) {
                if (!all) {
                    // Margin chunks not there yet: it waits. Not for good: at the edge of view of a player who stands
                    // still nobody loads them, and 1.12 decorates (and sends) that edge with only the 2 x 2 loaded.
                    long now = world.getTotalWorldTime();
                    if (j.waitsSince < 0 || now < j.waitsSince) {
                        j.waitsSince = now;
                    }
                    if (!own || now - j.waitsSince < (coming ? 200 : 40)) {
                        leaseWaits++;
                        continue;
                    }
                    edgeJobs++;
                }
                // It runs now, leasing only its 2 x 2; reads past it are safe points.
                j.minX = j.x;
                j.minZ = j.z;
                j.maxX = j.x + 1;
                j.maxZ = j.z + 1;
            }
            q.remove(key);
            given++;
            jobs++;
            long t0 = System.nanoTime();
            lightBeforePopulate(j.chunk);
            // Vanilla's Chunk.populate: light first (sets the populated flags).
            j.chunk.checkLight();
            lightNanos += System.nanoTime() - t0;
            WorldgenThread.hand(j);
            if (all) {
                // A stop can hand over hundreds; the thread would wait for a safe point until the last one.
                WorldgenThread.answerWaiting();
            }
        }
    }

    /** Backport Core's population light sync (near the window with deferGenLight), else the whole world's. */
    private static void lightBeforePopulate(Chunk chunk) {
        if (!lightPopulateLooked) {
            lightPopulateLooked = true;
            try {
                Class<?> c = Class.forName("com.exiledradio.backportcore.light.LightEngine");
                lightPopulate = MethodHandles.publicLookup().findStatic(c, "populate", MethodType.methodType(void.class, Chunk.class));
            } catch (ReflectiveOperationException | LinkageError e) {
                lightPopulate = null;
            }
        }
        if (lightPopulate != null) {
            try {
                lightPopulate.invoke(chunk);
                return;
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        }
        syncLight(chunk.getWorld());
    }

    /** Worldgen thread: the population (and, with worldgen.threadGenerators, its generator step). */
    static void runOnThread(Job j) {
        GeneratorGuard.Guard g = new GeneratorGuard.Guard(j.world, GeneratorGuard.Mode.GUARD, j.x, j.z,
                Math.max(0, MultiCoreConfig.parallelMargin));
        g.job = true;
        g.threadJob = j;
        g.name = "populate";
        j.guard = g;
        GeneratorGuard.setCurrent(g);
        WorldgenThread.running(g);
        if (coreHeld != null) {
            coreHeld.set((type, pos) -> g.lights.add(new Object[] {type, pos}));
        }
        try {
            j.step = "populate";
            populateOnThread(j, g);
            if (g.cancelled) {
                return;
            }
            j.populated = true;
            if (MultiCoreConfig.worldgenThreadGenerators) {
                j.step = "generators";
                g.name = "generators";
                // Mods' generators share locks with the server's chunk generation too (C&C ChunkBiomes, structure
                // maps): the same exclusion as the populate step.
                WorldgenThread.enterStructure();
                try {
                    generateWorld(j);
                } finally {
                    WorldgenThread.release(g);
                    WorldgenThread.exitStructure();
                }
            }
        } finally {
            if (coreHeld != null) {
                coreHeld.remove();
            }
            GeneratorGuard.setCurrent(null);
        }
    }

    /** Worldgen thread: the chunk generator's populate step (worldgen.moveFailing: on the server if it broke here). */
    private static void populateOnThread(Job j, GeneratorGuard.Guard g) {
        String name = ServerSide.POPULATE + j.generator.getClass().getName();
        if (!ServerSide.has(name)) {
            WorldgenThread.enterStructure();
            try {
                j.generator.populate(j.x, j.z);
                return;
            } catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
                if (g.cancelled || !MultiCoreConfig.moveFailing) {
                    throw e;
                }
                Thread.interrupted();
                afterBrokenPopulate();
                ServerSide.move(name, j.generator.getClass(), WorldgenThread.interrupted(e) ? "chunk population was blocked"
                        : "chunk population threw " + e.getClass().getSimpleName(), e, null);
                if (g.touched() != 0) {
                    Log.LOGGER.warn("Multi-Core: chunk {},{} keeps what its population had placed", j.x, j.z);
                    return;
                }
            } finally {
                WorldgenThread.release(g);
                WorldgenThread.exitStructure();
            }
        }
        WorldgenThread.safePoint(g, "runs on the server thread");
        try {
            WorldgenThread.onServer(() -> {
                j.generator.populate(j.x, j.z);
                return null;
            });
        } finally {
            WorldgenThread.release(g);
        }
    }

    /** Server thread: what a job the server gave up on never began. Its blocked step is not run again. */
    private static void finishAbandoned(Job j) {
        if (!j.populated) {
            afterBrokenPopulate();
            generateWorld(j);
            return;
        }
        List<IWorldGenerator> list;
        try {
            @SuppressWarnings("unchecked")
            List<IWorldGenerator> l = (List<IWorldGenerator>) sortedField.get(null);
            list = l;
        } catch (IllegalAccessException e) {
            list = null;
        }
        if (list == null || !MultiCoreConfig.worldgenThreadGenerators) {
            return;
        }
        // Forge's GameRegistry.generateWorld seeds.
        long worldSeed = j.world.getSeed();
        Random r = new Random(worldSeed);
        long xSeed = r.nextLong() >> 2 + 1L;
        long zSeed = r.nextLong() >> 2 + 1L;
        long chunkSeed = (xSeed * j.x + zSeed * j.z) ^ worldSeed;
        for (IWorldGenerator gen : list) {
            synchronized (j.guard.begun) {
                if (j.guard.begun.contains(gen)) {
                    continue;
                }
            }
            r.setSeed(chunkSeed);
            gen.generate(r, j.x, j.z, j.world, j.generator, j.world.getChunkProvider());
        }
    }

    /** Server thread: a finished job's held work, then (unless the thread ran them) its generators, then settling. */
    static void commitThreadJob(Job j) {
        GeneratorGuard.Guard g = j.guard;
        WorldServer w = j.world;
        if (g != null) {
            GeneratorGuard.commit(g);
            for (Object[] l : g.lights) {
                w.checkLightFor((EnumSkyBlock) l[0], (BlockPos) l[1]);
            }
        }
        committed++;
        if (j.abandoned) {
            finishAbandoned(j);
        }
        if (!MultiCoreConfig.worldgenThreadGenerators) {
            long t0 = System.nanoTime();
            generateWorld(j);
            restNanos += System.nanoTime() - t0;
        }
        j.chunk.markDirty();
        settle(j);
    }

    // ---- rounds ----

    public static void drain(WorldServer world) {
        if (threadMode()) {
            pump(world, false);
            return;
        }
        LinkedHashMap<Long, Job> q = QUEUES.get(world);
        if (q == null || q.isEmpty() || draining || pool == null) {
            return;
        }
        draining = true;
        drains++;
        try {
            ChunkProviderServer provider = world.getChunkProvider();
            int m = Math.max(0, MultiCoreConfig.parallelMargin);
            java.util.Set<Long> snapshot = new java.util.HashSet<>(q.keySet());
            if (MultiCoreConfig.parallelLoadMargin && m > 0) {
                // P7 W2: 1.12 only promises the 2 x 2 is loaded; mods read a chunk or more past it. Load (terrain) the
                // whole lease first, so those reads stay in it; populations this makes ready wait for a later drain.
                loadingMargin = true;
                try {
                    // Only for chunks a player watches (else margin chunks' own jobs would load the next ring, and so
                    // on outwards), and at most parallelMarginLoads chunks a drain; the rest run as before.
                    int budget = MultiCoreConfig.parallelMarginLoads;
                    for (Job j : new ArrayList<>(q.values())) {
                        if (budget <= 0) {
                            break;
                        }
                        if (world.getPlayerChunkMap().getEntry(j.x, j.z) == null) {
                            continue;
                        }
                        for (int x = j.x - m; x <= j.x + 1 + m && budget > 0; x++) {
                            for (int z = j.z - m; z <= j.z + 1 + m && budget > 0; z++) {
                                if (loaded(provider, x, z) == null) {
                                    provider.provideChunk(x, z);
                                    marginLoads++;
                                    budget--;
                                }
                            }
                        }
                    }
                } finally {
                    loadingMargin = false;
                }
            }
            // A job can leave the queue while margins load (populated by a load, unloaded): only jobs still queued count.
            snapshot.retainAll(q.keySet());
            while (!snapshot.isEmpty()) {
                List<Job> round = new ArrayList<>();
                List<int[]> taken = new ArrayList<>();
                for (Iterator<Job> it = q.values().iterator(); it.hasNext(); ) {
                    Job j = it.next();
                    if (!snapshot.contains(ChunkPos.asLong(j.x, j.z))) {
                        continue;
                    }
                    if (loaded(provider, j.x, j.z) != j.chunk || j.chunk.isTerrainPopulated()) {
                        it.remove();
                        snapshot.remove(ChunkPos.asLong(j.x, j.z));
                        dropped++;
                        continue;
                    }
                    int[] lease = {j.x - m, j.z - m, j.x + 1 + m, j.z + 1 + m};
                    // P7 W3: no one sees it yet and its lease isn't all there: wait (gen-ahead loads the rest) rather
                    // than populate it on the server.
                    if (MultiCoreConfig.parallelWaitForLease && m > 0 && world.getPlayerChunkMap().getEntry(j.x, j.z) == null
                            && !leaseLoaded(provider, lease)) {
                        snapshot.remove(ChunkPos.asLong(j.x, j.z));
                        leaseWaits++;
                        continue;
                    }
                    boolean free = true;
                    for (int[] t : taken) {
                        if (lease[0] <= t[2] && t[0] <= lease[2] && lease[1] <= t[3] && t[1] <= lease[3]) {
                            free = false;
                            break;
                        }
                    }
                    // Taken, or (keeping the order) passed over: later jobs in the round must not overlap it.
                    if (free || MultiCoreConfig.parallelKeepOrder) {
                        taken.add(lease);
                    }
                    if (free) {
                        it.remove();
                        snapshot.remove(ChunkPos.asLong(j.x, j.z));
                        round.add(j);
                    }
                }
                if (!round.isEmpty()) {
                    run(round);
                }
                snapshot.retainAll(q.keySet());
            }
        } finally {
            draining = false;
        }
    }

    private static boolean leaseLoaded(ChunkProviderServer provider, int[] lease) {
        for (int x = lease[0]; x <= lease[2]; x++) {
            for (int z = lease[1]; z <= lease[3]; z++) {
                if (loaded(provider, x, z) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    private static void run(List<Job> round) {
        rounds++;
        jobs += round.size();
        maxRound = Math.max(maxRound, round.size());
        WorldServer world = round.get(0).world;
        long t0 = System.nanoTime();
        syncLight(world);
        for (Job j : round) {
            // Vanilla's Chunk.populate: light first (sets the populated flags).
            j.chunk.checkLight();
        }
        long t1 = System.nanoTime();
        lightNanos += t1 - t0;
        int m = Math.max(0, MultiCoreConfig.parallelMargin);
        ChunkProviderServer provider = world.getChunkProvider();
        List<Job> toRun = new ArrayList<>();
        for (Job j : round) {
            // A population reaching an unloaded chunk loads (and generates) it: only the server may, and what it did
            // before (structure pieces marked done) can't be undone; so the whole lease must be loaded.
            for (int x = j.x - m; x <= j.x + 1 + m && !j.serverOnly; x++) {
                for (int z = j.z - m; z <= j.z + 1 + m; z++) {
                    if (loaded(provider, x, z) == null) {
                        j.serverOnly = true;
                        break;
                    }
                }
            }
            if (!j.serverOnly) {
                toRun.add(j);
            }
        }
        CountDownLatch latch = new CountDownLatch(toRun.size());
        for (Job j : toRun) {
            pool.execute(() -> {
                try {
                    work(j);
                } catch (Throwable t) {
                    if (j.failure == null) {
                        j.failure = t instanceof RuntimeException ? (RuntimeException) t : new RuntimeException(t);
                    }
                } finally {
                    latch.countDown();
                }
            });
        }
        boolean interrupted = false;
        while (true) {
            try {
                latch.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
        long t2 = System.nanoTime();
        waitNanos += t2 - t1;
        committing = true;
        try {
            for (Job j : round) {
                commit(j);
            }
        } finally {
            committing = false;
        }
        commitNanos += System.nanoTime() - t2;
    }

    // ---- the job, on a worker ----

    private static void work(Job j) {
        long t0 = System.nanoTime();
        GeneratorGuard.Guard g = new GeneratorGuard.Guard(j.world, GeneratorGuard.Mode.GUARD, j.x, j.z,
                Math.max(0, MultiCoreConfig.parallelMargin));
        g.job = true;
        g.name = "populate";
        g.stat = logStat("populate");
        j.guard = g;
        GeneratorGuard.setCurrent(g);
        if (coreHeld != null) {
            coreHeld.set((type, pos) -> g.lights.add(new Object[] {type, pos}));
        }
        try {
            j.step = "populate";
            long w0 = System.nanoTime();
            POPULATE.lock();
            long w1 = System.nanoTime();
            POPULATE_WAIT.addAndGet(w1 - w0);
            try {
                j.generator.populate(j.x, j.z);
            } catch (GeneratorGuard.Escape e) {
                // escapedBy set.
            } catch (RuntimeException e) {
                if (g.escapedBy == null) {
                    g.escapedBy = "threw " + e.getClass().getSimpleName();
                    j.failure = e;
                }
            } finally {
                if (g.escapedBy != null) {
                    afterBrokenPopulate();
                }
                POPULATE_HELD.addAndGet(System.nanoTime() - w1);
                releaseWorldData();
                POPULATE.unlock();
            }
            if (g.escapedBy == null) {
                generators(j, g);
            }
        } finally {
            if (coreHeld != null) {
                coreHeld.remove();
            }
            GeneratorGuard.setCurrent(null);
            WORK_NANOS.addAndGet(System.nanoTime() - t0);
        }
    }

    /** A populate step stopped midway: the decorators' and falling blocks' flags it would have reset. */
    private static void afterBrokenPopulate() {
        BlockFalling.fallInstantly = false;
        if (decorating != null) {
            for (Biome b : Biome.REGISTRY) {
                if (b != null && b.decorator != null) {
                    try {
                        decorating.setBoolean(b.decorator, false);
                    } catch (IllegalAccessException e) {
                        // Left as it is.
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void generators(Job j, GeneratorGuard.Guard g) {
        List<IWorldGenerator> list;
        try {
            list = (List<IWorldGenerator>) sortedField.get(null);
        } catch (IllegalAccessException e) {
            list = null;
        }
        if (list == null) {
            j.wholeStep = true;
            return;
        }
        j.generators = list;
        if (oreHeights != null && list.size() > 0) {
            boolean applies;
            try {
                applies = (boolean) oreHeightsApplies.invoke((World) j.world, j.generator);
            } catch (Throwable t) {
                applies = true;
            }
            if (applies) {
                for (IWorldGenerator gen : list) {
                    if (!gen.getClass().getName().startsWith("com.exiledradio.")) {
                        // C&C's ore loop runs other mods' generators twice with state of its own: all on the server.
                        j.wholeStep = true;
                        return;
                    }
                }
            }
        }
        // Forge 14.23.5.2847's GameRegistry.generateWorld (C&C's loop is the same for its own family).
        long worldSeed = j.world.getSeed();
        Random fmlRandom = new Random(worldSeed);
        long xSeed = fmlRandom.nextLong() >> 2 + 1L;
        long zSeed = fmlRandom.nextLong() >> 2 + 1L;
        j.chunkSeed = (xSeed * j.x + zSeed * j.z) ^ worldSeed;
        for (int i = 0; i < list.size(); i++) {
            IWorldGenerator gen = list.get(i);
            Kind kind = kind(gen);
            if (kind == Kind.SERVER) {
                j.restFrom = i;
                return;
            }
            String name = GeneratorGuard.inner(gen).getName();
            j.step = name;
            GeneratorGuard.Guard gi = new GeneratorGuard.Guard(j.world, GeneratorGuard.Mode.GUARD, j.x, j.z,
                    Math.max(0, MultiCoreConfig.parallelMargin));
            gi.job = true;
            gi.name = name;
            gi.stat = logStat(name);
            j.genGuards.add(gi);
            GeneratorGuard.setCurrent(null);
            GeneratorGuard.setCurrent(gi);
            if (coreHeld != null) {
                coreHeld.set((type, pos) -> gi.lights.add(new Object[] {type, pos}));
            }
            fmlRandom.setSeed(j.chunkSeed);
            boolean locked = kind == Kind.EXCLUSIVE;
            if (locked) {
                long w0 = System.nanoTime();
                EXCLUSIVE.lock();
                EXCLUSIVE_WAIT.addAndGet(System.nanoTime() - w0);
            }
            long g0 = System.nanoTime();
            try {
                gen.generate(fmlRandom, j.x, j.z, j.world, j.generator, j.world.getChunkProvider());
            } catch (GeneratorGuard.Escape e) {
                // escapedBy set.
            } catch (RuntimeException e) {
                if (gi.escapedBy == null) {
                    gi.escapedBy = "threw " + e.getClass().getSimpleName();
                }
            } finally {
                GEN_NANOS.addAndGet(System.nanoTime() - g0);
                releaseWorldData();
                if (locked) {
                    EXCLUSIVE.unlock();
                }
            }
            if (gi.escapedBy != null) {
                // Undone at commit; this generator and the rest run on the server.
                j.escapedGen = gi;
                j.restFrom = i;
                return;
            }
        }
    }

    private static Kind kind(IWorldGenerator gen) {
        synchronized (KINDS) {
            Kind k = KINDS.get(gen);
            if (k == null) {
                String n = GeneratorGuard.inner(gen).getName();
                k = matches(n, parallelPrefixes) ? Kind.PARALLEL : matches(n, exclusivePrefixes) ? Kind.EXCLUSIVE : Kind.SERVER;
                KINDS.put(gen, k);
            }
            return k;
        }
    }

    private static boolean matches(String n, String[] prefixes) {
        for (String p : prefixes) {
            if (n.startsWith(p)) {
                return true;
            }
        }
        return false;
    }

    private static GeneratorGuard.Stat logStat(String name) {
        synchronized (LOG_STATS) {
            return LOG_STATS.computeIfAbsent(name, k -> new GeneratorGuard.Stat());
        }
    }

    // ---- commit, on the server ----

    private static void commit(Job j) {
        GeneratorGuard.Guard g = j.guard;
        WorldServer w = j.world;
        if (j.serverOnly) {
            onServer++;
            long t0 = System.nanoTime();
            // No light sync here: vanilla's order is sync, checkLight (done in run), populate; a second sync would
            // work checkLight's queue first.
            j.generator.populate(j.x, j.z);
            generateWorld(j);
            j.chunk.markDirty();
            rerunNanos += System.nanoTime() - t0;
            settle(j);
            return;
        }
        if (g == null || g.escapedBy != null || (j.failure != null && g.escapedBy == null)) {
            escaped++;
            String why = (g == null ? "not run" : g.escapedBy == null ? "threw " + j.failure : g.escapedBy);
            ESCAPES.merge(j.step + " | " + why, 1L, Long::sum);
            if (escaped <= 40) {
                Log.LOGGER.info("Multi-Core W1 escape at chunk {},{}: {} | {}", j.x, j.z, j.step, why);
            }
            if (g != null) {
                GeneratorGuard.undo(g);
            }
            long t0 = System.nanoTime();
            syncLight(w);
            j.generator.populate(j.x, j.z);
            generateWorld(j);
            j.chunk.markDirty();
            rerunNanos += System.nanoTime() - t0;
            settle(j);
            return;
        }
        committed++;
        GeneratorGuard.commit(g);
        for (Object[] l : g.lights) {
            w.checkLightFor((EnumSkyBlock) l[0], (BlockPos) l[1]);
        }
        for (GeneratorGuard.Guard gi : j.genGuards) {
            if (gi == j.escapedGen) {
                genEscapes++;
                ESCAPES.merge(gi.name + " | " + gi.escapedBy, 1L, Long::sum);
                GeneratorGuard.undo(gi);
                continue;
            }
            onWorkers++;
            GeneratorGuard.commit(gi);
            for (Object[] l : gi.lights) {
                w.checkLightFor((EnumSkyBlock) l[0], (BlockPos) l[1]);
            }
        }
        if (j.restFrom >= 0 || j.wholeStep) {
            long t0 = System.nanoTime();
            handedOff++;
            if (j.wholeStep) {
                HANDOFFS.merge("(whole generator step)", 1L, Long::sum);
                generateWorld(j);
            } else {
                HANDOFFS.merge(GeneratorGuard.inner(j.generators.get(j.restFrom)).getName(), 1L, Long::sum);
                Random fmlRandom = new Random();
                for (int i = j.restFrom; i < j.generators.size(); i++) {
                    fmlRandom.setSeed(j.chunkSeed);
                    IWorldGenerator gen = j.generators.get(i);
                    if (MultiCoreConfig.guarded) {
                        GeneratorGuard.generate(gen, fmlRandom, j.x, j.z, w, j.generator, w.getChunkProvider());
                    } else {
                        gen.generate(fmlRandom, j.x, j.z, w, j.generator, w.getChunkProvider());
                    }
                }
            }
            restNanos += System.nanoTime() - t0;
        }
        j.chunk.markDirty();
        settle(j);
    }

    /** Chunk.populate's own generator step (C&amp;C's loop in a C&amp;C world, else Forge's). */
    private static void generateWorld(Job j) {
        if (oreHeights != null) {
            try {
                oreHeights.invoke(j.x, j.z, (World) j.world, j.generator,
                        (net.minecraft.world.chunk.IChunkProvider) j.world.getChunkProvider());
                return;
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        }
        GameRegistry.generateWorld(j.x, j.z, j.world, j.generator, j.world.getChunkProvider());
    }

    private static void settle(Job j) {
        if (MultiCoreConfig.stages) {
            Stages.afterPopulate(j.chunk);
        }
    }

    private static void syncLight(World world) {
        if (lightSync != null) {
            try {
                lightSync.invoke(world);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new IllegalStateException(t);
            }
        }
    }

    public static String stats() {
        StringBuilder b = new StringBuilder();
        b.append(String.format("worldgen.parallel: %d jobs in %d rounds (%d drains, largest round %d, %d threads): "
                        + "%d committed, %d escaped (rerun on the server), %d generator runs on workers, %d generator escapes, %d on the server (lease not loaded), %d handed off, %d dropped (unloaded), %d loaded again while queued, %d never asked for, "
                        + "%d nested plain, %d margin chunks loaded, %d lease waits; server: light %.0f ms, waiting %.0f ms, commit %.0f ms (on server/reruns %.0f, rest %.0f); "
                        + "workers %.0f ms (generators %.0f), populate lock held %.0f ms, waited %.0f ms, exclusive waited %.0f ms",
                jobs, rounds, drains, maxRound, threads, committed, escaped, onWorkers, genEscapes, onServer, handedOff, dropped, reloaded, rescued, nestedPlain, marginLoads, leaseWaits,
                lightNanos / 1e6, waitNanos / 1e6, commitNanos / 1e6, rerunNanos / 1e6, restNanos / 1e6,
                WORK_NANOS.get() / 1e6, GEN_NANOS.get() / 1e6, POPULATE_HELD.get() / 1e6, POPULATE_WAIT.get() / 1e6, EXCLUSIVE_WAIT.get() / 1e6)).append(", at the edge of view without margin ").append(edgeJobs).append(String.format(", world-data lock waited %.0f ms, %d timeouts", WORLD_DATA_WAIT.get() / 1e6, WORLD_DATA_TIMEOUTS.get()));
        try {
            @SuppressWarnings("unchecked")
            List<IWorldGenerator> list = sortedField == null ? null : (List<IWorldGenerator>) sortedField.get(null);
            if (list != null) {
                b.append("\n  generators in order:");
                for (IWorldGenerator gen : list) {
                    b.append(' ').append(GeneratorGuard.inner(gen).getSimpleName()).append('=').append(kind(gen));
                }
            }
        } catch (IllegalAccessException e) {
            // No list.
        }
        for (Map.Entry<String, Long> e : ESCAPES.entrySet()) {
            b.append("\n  ESCAPE ").append(e.getValue()).append(" ").append(e.getKey());
        }
        GeneratorGuard.SITES.entrySet().stream()
                .sorted((x, y) -> Long.compare(y.getValue().sum(), x.getValue().sum())).limit(25)
                .forEach(e -> b.append("\n  SITE ").append(e.getValue().sum()).append(" ").append(e.getKey()));
        for (Map.Entry<String, Long> e : HANDOFFS.entrySet()) {
            b.append("\n  HANDOFF ").append(e.getValue()).append(" ").append(e.getKey());
        }
        return b.toString();
    }

    /**
     * The loaded chunk at x, z, or null, without 1.12's getLoadedChunk side effect: that takes the chunk off the unload
     * queue, so a chunk a player had left kept being reloaded here as its neighbors' populations were handed over and never
     * unloaded (a soak with 4 fliers: 5,000 extra chunks in 10 minutes, then out of memory).
     */
    private static Chunk loaded(net.minecraft.world.gen.ChunkProviderServer provider, int x, int z) {
        return provider.loadedChunks.get(net.minecraft.util.math.ChunkPos.asLong(x, z));
    }
}
