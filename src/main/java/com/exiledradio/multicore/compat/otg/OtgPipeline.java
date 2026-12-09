/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.otg;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import com.pg85.otg.common.LocalBiome;
import com.pg85.otg.configuration.biome.BiomeConfig;
import com.pg85.otg.configuration.world.WorldConfig;
import com.pg85.otg.forge.generator.OTGChunkGenerator;
import com.pg85.otg.forge.world.ForgeWorld;
import com.pg85.otg.generator.ChunkBuffer;
import com.pg85.otg.generator.ChunkProviderOTG;
import com.pg85.otg.generator.biome.BiomeGenerator;
import com.pg85.otg.generator.biome.OutputType;
import com.pg85.otg.generator.biome.layers.Layer;
import com.pg85.otg.generator.surface.MultipleLayersSurfaceGenerator;
import com.pg85.otg.generator.surface.SimpleSurfaceGenerator;
import com.pg85.otg.generator.surface.SurfaceGenerator;
import com.pg85.otg.generator.terrain.TerrainGenBase;
import com.pg85.otg.util.ChunkCoordinate;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.pool.WorkerPool;
import com.exiledradio.multicore.terrain.ObjectCopies;

import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;

/**
 * Terrain shaping on workers for Open Terrain Generator 1.12.2 v9.7 (the build Dregora ships).
 *
 * <p>OTG's {@code generateChunk} is {@code getBlocks(x, z, true)}: a throwaway Chunk, then under
 * {@code chunkBufferLock} {@code ChunkProviderOTG.generate} (seed; {@code generateTerrainA}: biomes, noise, surfaces;
 * modded or OTG caves; canyons; {@code prepareDefaultStructures}), {@code toChunk}, {@code fillBiomeArray}, skylight.
 *
 * <p>Here a worker runs {@code generateTerrainA} on its own {@code ChunkProviderOTG} with its own copy of the world's
 * biome layer chain (OTG layers keep per-call seeds in fields), and everything after it stays on the server thread,
 * in vanilla's order, with the world's own objects. Dregora's caves are Better Caves (not audited), so caves stay on
 * the server thread. Chunks with a surface generator other than OTG's simple and multiple-layers ones (mesa keeps a
 * last-position memo in a shared object) are shaped the normal way.
 */
public final class OtgPipeline {

    static final ThreadLocal<Worker> CURRENT = new ThreadLocal<>();
    static final ThreadLocal<Job> CURRENT_JOB = new ThreadLocal<>();
    static final AtomicLong CAVES_WORKER = new AtomicLong();
    static final AtomicLong CAVES_FALLBACK = new AtomicLong();
    static final AtomicLong ORIGIN_CHANGED = new AtomicLong();
    private static final Map<OTGChunkGenerator, Object> PIPELINES = new IdentityHashMap<>();
    private static final Object NOT_ELIGIBLE = new Object();
    private static final Map<Integer, String> LAST_REASONS = new HashMap<>();

    static final AtomicLong SUBMITTED = new AtomicLong();
    static final AtomicLong USED = new AtomicLong();
    static final AtomicLong INLINE = new AtomicLong();
    static final AtomicLong WAITED = new AtomicLong();
    static final AtomicLong WAIT_NANOS = new AtomicLong();
    static final AtomicLong VANILLA = new AtomicLong();
    static final AtomicLong UNSAFE_SURFACE = new AtomicLong();
    static final AtomicLong FAILED = new AtomicLong();
    static final AtomicLong EXPIRED = new AtomicLong();

    // Reflection into OTG v9.7.
    private static Field genWorld;
    private static Field genProvider;
    private static Field genChunkBuffer;
    private static Field genChunkBufferLock;
    private static Field genUnloadedChunks;
    private static Method genFillBiomeArray;
    private static Field providerRandom;
    private static Field providerCaves;
    private static Field providerCanyons;
    private static Field providerConfigs;
    private static Method providerTerrainA;
    private static Constructor<?> bufferCtor;
    private static Method bufferToChunk;
    private static Class<?> cachedGeneratorClass;
    private static Field cachedGeneratorInner;
    private static Field cachedGeneratorMap;
    private static Class<?> cachedChunkClass;
    private static Field cachedChunkBiomes;
    private static Field layerChoices;
    private static Field worldCaves;
    private static Field primerData;

    private final WorldServer mcWorld;
    private final ForgeWorld world;
    private final OTGChunkGenerator gen;
    private final ChunkProviderOTG provider;
    private final BiomeGenerator worldBiomes;
    private final Worker inline;
    private final BlockingQueue<Worker> workers;
    private final Map<Long, Job> jobs = new HashMap<>();
    private final Map<SurfaceGenerator, Boolean> surfaces = new IdentityHashMap<>();
    private final List<Worker> allWorkers = new ArrayList<>();
    private int caveState; // 0 not tried yet, 1 copies handed out, -1 caves stay on the server thread
    private int tick;
    /** Chunk (0,0)'s biomes as the server thread sees them, for carvers that ask with chunk-local positions. */
    private net.minecraft.world.biome.Biome[] originBiomes;

    /** A worker's private generator state. */
    static final class Worker {
        final ForgeWorld world;
        final ChunkProviderOTG provider;
        final BiomeGenerator biomes;
        /** This worker's copy of the world's modded cave generator (Better Caves), once it can be made. */
        volatile net.minecraft.world.gen.MapGenBase caves;

        Worker(ForgeWorld world, ChunkProviderOTG provider, BiomeGenerator biomes) {
            this.world = world;
            this.provider = provider;
            this.biomes = biomes;
        }
    }

    static void init() throws ReflectiveOperationException {
        genWorld = field(OTGChunkGenerator.class, "world");
        genProvider = field(OTGChunkGenerator.class, "chunkProviderOTG");
        genChunkBuffer = field(OTGChunkGenerator.class, "chunkBuffer");
        genChunkBufferLock = field(OTGChunkGenerator.class, "chunkBufferLock");
        genUnloadedChunks = field(OTGChunkGenerator.class, "unloadedChunksCache");
        genFillBiomeArray = OTGChunkGenerator.class.getDeclaredMethod("fillBiomeArray", Chunk.class);
        genFillBiomeArray.setAccessible(true);
        providerRandom = field(ChunkProviderOTG.class, "random");
        providerCaves = field(ChunkProviderOTG.class, "caveGen");
        providerCanyons = field(ChunkProviderOTG.class, "canyonGen");
        providerConfigs = field(ChunkProviderOTG.class, "configProvider");
        providerTerrainA = ChunkProviderOTG.class.getDeclaredMethod("generateTerrainA", int.class, int.class, ChunkBuffer.class);
        providerTerrainA.setAccessible(true);
        Class<?> buffer = Class.forName("com.pg85.otg.forge.generator.ForgeChunkBuffer");
        bufferCtor = buffer.getDeclaredConstructor(ChunkCoordinate.class);
        bufferCtor.setAccessible(true);
        bufferToChunk = buffer.getDeclaredMethod("toChunk", World.class);
        bufferToChunk.setAccessible(true);
        cachedGeneratorClass = Class.forName("com.pg85.otg.generator.biome.CachedBiomeGenerator");
        cachedGeneratorInner = field(cachedGeneratorClass, "generator");
        cachedGeneratorMap = field(cachedGeneratorClass, "cacheMap");
        cachedChunkClass = Class.forName("com.pg85.otg.generator.biome.CachedBiomeGenerator$Chunk");
        cachedChunkBiomes = field(cachedChunkClass, "biomes");
        layerChoices = field(MultipleLayersSurfaceGenerator.class, "layerChoices");
        worldCaves = field(ForgeWorld.class, "cavesGen");
        for (Field f : net.minecraft.world.chunk.ChunkPrimer.class.getDeclaredFields()) {
            if (f.getType() == char[].class) {
                f.setAccessible(true);
                primerData = f;
            }
        }
    }

    private static Field field(Class<?> c, String name) throws NoSuchFieldException {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private OtgPipeline(WorldServer mcWorld, ForgeWorld world, OTGChunkGenerator gen, ChunkProviderOTG provider,
                        BiomeGenerator worldBiomes, BiomeGenerator inner) {
        this.mcWorld = mcWorld;
        this.world = world;
        this.gen = gen;
        this.provider = provider;
        this.worldBiomes = worldBiomes;
        int n = WorkerPool.get().threads();
        this.workers = new ArrayBlockingQueue<>(n);
        for (int i = 0; i < n; i++) {
            Worker w = newWorker(inner);
            workers.add(w);
            allWorkers.add(w);
        }
        this.inline = newWorker(inner);
        allWorkers.add(inline);
    }

    private Worker newWorker(BiomeGenerator inner) {
        ChunkProviderOTG copy = new ChunkProviderOTG(world.getConfigs(), world);
        BiomeGenerator biomes = ObjectCopies.copyGraph(inner, o -> o instanceof Layer || o instanceof BiomeGenerator);
        return new Worker(world, copy, biomes);
    }

    /** Server thread, from OTG's generateChunk: a chunk the workers shaped, or null for OTG's own path. */
    public static Chunk finish(OTGChunkGenerator gen, int x, int z) {
        if (!MultiCoreConfig.terrain || OtgCompat.disabled) {
            return null;
        }
        try {
            ForgeWorld fw = (ForgeWorld) genWorld.get(gen);
            World w = fw.getWorld();
            if (!(w instanceof WorldServer)) {
                return null;
            }
            MinecraftServer server = w.getMinecraftServer();
            if (server == null || !server.isCallingFromMinecraftThread()) {
                return null;
            }
            Object p = PIPELINES.get(gen);
            if (p instanceof int[]) {
                // Not eligible last time; some reasons (a mod's listener before its first chunk) pass later.
                if (--((int[]) p)[0] > 0) {
                    return null;
                }
                p = null;
            }
            if (p == null) {
                p = create((WorldServer) w, fw, gen);
                PIPELINES.put(gen, p == NOT_ELIGIBLE ? new int[] {256} : p);
            }
            return p == NOT_ELIGIBLE ? null : ((OtgPipeline) p).finishChunk(x, z);
        } catch (ReflectiveOperationException e) {
            OtgCompat.disable("reflection failed", e);
            return null;
        }
    }

    private static Object create(WorldServer mcWorld, ForgeWorld fw, OTGChunkGenerator gen) throws ReflectiveOperationException {
        List<String> reasons = new ArrayList<>();
        if (mcWorld.getChunkProvider().chunkGenerator != gen) {
            return NOT_ELIGIBLE;
        }
        ChunkProviderOTG provider = (ChunkProviderOTG) genProvider.get(gen);
        if (provider == null || provider.getClass() != ChunkProviderOTG.class) {
            reasons.add("provider is " + (provider == null ? "null" : provider.getClass().getName()));
        }
        WorldConfig config = fw.getConfigs().getWorldConfig();
        if (config.modeTerrain != WorldConfig.TerrainMode.Normal) {
            reasons.add("terrain mode " + config.modeTerrain);
        }
        BiomeGenerator worldBiomes = fw.getBiomeGenerator();
        BiomeGenerator inner = worldBiomes;
        if (cachedGeneratorClass.isInstance(worldBiomes)) {
            inner = (BiomeGenerator) cachedGeneratorInner.get(worldBiomes);
        } else {
            reasons.add("biome generator is not cached (" + worldBiomes.getClass().getName() + ")");
        }
        if (!(inner instanceof com.pg85.otg.generator.biome.LayeredBiomeGenerator)
                || !inner.getClass().getName().startsWith("com.pg85.otg.generator.biome.")) {
            reasons.add("biome generator " + inner.getClass().getName());
        }
        reasons.addAll(OtgSafety.check(mcWorld, gen));
        if (!reasons.isEmpty()) {
            String why = String.join("; ", reasons);
            if (!why.equals(LAST_REASONS.put(mcWorld.provider.getDimension(), why))) {
                Log.LOGGER.warn("Multi-Core terrain (OTG): dimension {} stays on the server thread for now: {}",
                        mcWorld.provider.getDimension(), why);
            }
            return NOT_ELIGIBLE;
        }
        warmUp(fw, config);
        OtgPipeline p = new OtgPipeline(mcWorld, fw, gen, provider, worldBiomes, inner);
        String mismatch = p.verifyCopies(inner);
        if (mismatch != null) {
            Log.LOGGER.warn("Multi-Core terrain (OTG): dimension {} stays on the server thread: worker biome copies "
                    + "differ from the world's ({})", mcWorld.provider.getDimension(), mismatch);
            return NOT_ELIGIBLE;
        }
        Log.LOGGER.info("Multi-Core terrain (OTG): dimension {} shapes chunks on {} workers (prefetch radius {})",
                mcWorld.provider.getDimension(), p.workers.size(), MultiCoreConfig.terrainPrefetchRadius);
        return p;
    }

    /**
     * Lazily built state that workers would otherwise build at the same time: biome group depth maps (a plain
     * HashMap filled on first use) and the multiple-layers surfaces' layer choices (initialized on first use).
     */
    private static void warmUp(ForgeWorld fw, WorldConfig config) throws ReflectiveOperationException {
        if (config.biomeGroupManager != null) {
            for (int depth = 0; depth <= Math.max(config.generationDepth, 0) + 1; depth++) {
                config.biomeGroupManager.getGroupDepthMap(depth);
            }
        }
        for (int id = 0; id < 2048; id++) {
            LocalBiome b = fw.getConfigs().getBiomeByOTGIdOrNull(id);
            if (b == null) {
                continue;
            }
            BiomeConfig c = b.getBiomeConfig();
            if (c != null && c.surfaceAndGroundControl instanceof MultipleLayersSurfaceGenerator) {
                for (Object choice : (List<?>) layerChoices.get(c.surfaceAndGroundControl)) {
                    ((com.pg85.otg.generator.surface.LayerChoice) choice).Init(c.replacedBlocks);
                }
            }
        }
    }

    /** The copies must give the world's biomes exactly: checked on a spread of chunks before they are used. */
    private String verifyCopies(BiomeGenerator inner) {
        Random r = new Random(mcWorld.getSeed());
        for (int i = 0; i < 24; i++) {
            int bx = (r.nextInt(4096) - 2048) * 16;
            int bz = (r.nextInt(4096) - 2048) * 16;
            int[] a = inner.getBiomes(null, bx, bz, 16, 16, OutputType.DEFAULT_FOR_WORLD);
            int[] b = inline.biomes.getBiomes(null, bx, bz, 16, 16, OutputType.DEFAULT_FOR_WORLD);
            if (!Arrays.equals(a, b)) {
                return "zoomed at " + bx + "," + bz;
            }
            if (inner.canGenerateUnZoomed()) {
                a = inner.getBiomesUnZoomed(null, bx / 4 - 2, bz / 4 - 2, 9, 9, OutputType.DEFAULT_FOR_WORLD);
                b = inline.biomes.getBiomesUnZoomed(null, bx / 4 - 2, bz / 4 - 2, 9, 9, OutputType.DEFAULT_FOR_WORLD);
                if (!Arrays.equals(a, b)) {
                    return "unzoomed at " + bx + "," + bz;
                }
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private Map<Object, Object> unloadedChunks() throws IllegalAccessException {
        return (Map<Object, Object>) genUnloadedChunks.get(gen);
    }

    /**
     * Server thread: once the world's modded cave generator has set itself up, give every worker its own copy if a
     * compat module can make one (Better Caves); otherwise caves stay on the server thread, as before.
     */
    private void prepareCaves() throws ReflectiveOperationException {
        if (caveState != 0) {
            return;
        }
        net.minecraft.world.gen.MapGenBase real = (net.minecraft.world.gen.MapGenBase) worldCaves.get(world);
        if (real == null || real.getClass() == net.minecraft.world.gen.MapGenCaves.class) {
            caveState = -1; // OTG's own caves: they run on the server thread with the world's own generator
            return;
        }
        if (((com.exiledradio.multicore.mixin.terrain.MapGenBaseAccessor) real).multicore$world() == null) {
            return; // not set up yet: try again on a later chunk
        }
        List<String> reasons = OtgSafety.caveReasons(real);
        if (!reasons.isEmpty()) {
            caveState = -1;
            Log.LOGGER.info("Multi-Core terrain (OTG): dimension {} carves caves on the server thread: {}",
                    mcWorld.provider.getDimension(), String.join("; ", reasons));
            return;
        }
        for (Worker w : allWorkers) {
            net.minecraft.world.gen.MapGenBase copy = com.exiledradio.multicore.terrain.TerrainCarvers.copy(real);
            if (copy == null) {
                caveState = -1;
                for (Worker o : allWorkers) {
                    o.caves = null;
                }
                return;
            }
            w.caves = copy;
        }
        caveState = 1;
        originBiomes = originBiomes();
        Log.LOGGER.info("Multi-Core terrain (OTG): dimension {} carves {} on workers too",
                mcWorld.provider.getDimension(), real.getClass().getSimpleName());
    }

    private Chunk finishChunk(int x, int z) throws ReflectiveOperationException {
        prepareCaves();
        long key = ChunkPos.asLong(x, z);
        Job job = jobs.remove(key);
        ChunkCoordinate coord = ChunkCoordinate.fromChunkCoords(x, z);
        if (job != null && unloadedChunks().containsKey(coord)) {
            job = null; // OTG already holds this chunk (made for a structure check): its own path returns that one.
        }
        if (job == null && MultiCoreConfig.terrainAlwaysThreaded && !unloadedChunks().containsKey(coord)) {
            job = submit(x, z, 0);
            jobs.remove(key);
        }
        if (job == null) {
            VANILLA.incrementAndGet();
            prefetchAround(x, z);
            return null;
        }
        if (job.claim()) {
            INLINE.incrementAndGet();
            shape(job, inline);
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
        if (job.unsafeSurface) {
            UNSAFE_SURFACE.incrementAndGet();
            prefetchAround(x, z);
            return null;
        }
        if (job.error != null) {
            if (FAILED.getAndIncrement() < 10) {
                Log.LOGGER.warn("Multi-Core terrain (OTG): chunk {}, {} falls back to OTG's own path", x, z, job.error);
            }
            prefetchAround(x, z);
            return null;
        }
        if (job.usedOrigin) {
            net.minecraft.world.biome.Biome[] now = originBiomes();
            if (!Arrays.equals(now, job.origin)) {
                // Chunk (0,0)'s biomes changed since the worker carved: OTG's own path makes this chunk.
                originBiomes = now;
                ORIGIN_CHANGED.incrementAndGet();
                prefetchAround(x, z);
                return null;
            }
        }
        USED.incrementAndGet();
        Chunk chunk = install(job, coord);
        prefetchAround(x, z);
        return chunk;
    }

    /** The rest of OTG's getBlocks(x, z, true), on the server thread, with the world's own generator objects. */
    private Chunk install(Job job, ChunkCoordinate coord) throws ReflectiveOperationException {
        int x = job.x;
        int z = job.z;
        // OTG makes (and drops) an empty chunk first; Forge attaches capabilities to it, so do the same.
        new Chunk(mcWorld, x, z);
        // In OTG's order the biome cache got this chunk during generateTerrainA, before caves: put the worker's
        // result there now, before the caves run.
        putCachedBiomes(coord, job.biomes16);
        Chunk chunk;
        synchronized (genChunkBufferLock.get(gen)) {
            genChunkBuffer.set(gen, job.buffer);
            try {
                if (!job.cavesDone && !world.generateModdedCaveGen(x, z, job.buffer)) {
                    ((TerrainGenBase) providerCaves.get(provider)).generate(job.buffer);
                }
                ((TerrainGenBase) providerCanyons.get(provider)).generate(job.buffer);
                WorldConfig config = ((com.pg85.otg.network.ConfigProvider) providerConfigs.get(provider)).getWorldConfig();
                if (config.modeTerrain == WorldConfig.TerrainMode.Normal) {
                    world.prepareDefaultStructures(x, z, job.dry);
                }
                chunk = (Chunk) bufferToChunk.invoke(job.buffer, mcWorld);
            } finally {
                genChunkBuffer.set(gen, null);
            }
        }
        genFillBiomeArray.invoke(gen, chunk);
        chunk.generateSkylightMap();
        return chunk;
    }

    @SuppressWarnings("unchecked")
    private void putCachedBiomes(ChunkCoordinate coord, int[] biomes16) throws ReflectiveOperationException {
        Map<Object, Object> cache = (Map<Object, Object>) cachedGeneratorMap.get(worldBiomes);
        if (cache.get(coord) != null) {
            return;
        }
        Object entry = ObjectCopies.allocate(cachedChunkClass);
        cachedChunkBiomes.set(entry, biomes16.clone());
        cache.put(coord, entry);
    }

    private void prefetchAround(int x, int z) throws ReflectiveOperationException {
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

    private Job submit(int x, int z, int priority) throws ReflectiveOperationException {
        long key = ChunkPos.asLong(x, z);
        if (jobs.containsKey(key)) {
            return null;
        }
        ChunkProviderServer cps = mcWorld.getChunkProvider();
        if (cps.getLoadedChunk(x, z) != null || cps.isChunkGeneratedAt(x, z)
                || unloadedChunks().containsKey(ChunkCoordinate.fromChunkCoords(x, z))) {
            return null;
        }
        Job job = new Job(x, z);
        job.origin = originBiomes;
        jobs.put(key, job);
        SUBMITTED.incrementAndGet();
        WorkerPool.get().submit(priority, () -> {
            if (!job.claim()) {
                return;
            }
            Worker w;
            try {
                w = workers.take();
            } catch (InterruptedException e) {
                job.error = e;
                job.done.countDown();
                return;
            }
            try {
                shape(job, w);
            } finally {
                workers.add(w);
            }
        });
        return job;
    }

    /** On a worker (or inline): the chunk's biomes, the surface check, then generateTerrainA on the worker's copy. */
    private void shape(Job job, Worker w) {
        Worker previous = CURRENT.get();
        CURRENT.set(w);
        try {
            int x = job.x;
            int z = job.z;
            int[] biomes16 = w.biomes.getBiomes(null, x * 16, z * 16, 16, 16, OutputType.DEFAULT_FOR_WORLD);
            for (int id : biomes16) {
                if (!surfaceSafe(id)) {
                    job.unsafeSurface = true;
                    return;
                }
            }
            job.biomes16 = biomes16;
            ((Random) providerRandom.get(w.provider)).setSeed(x * 341873128712L + z * 132897987541L);
            ChunkBuffer buffer = (ChunkBuffer) bufferCtor.newInstance(ChunkCoordinate.fromChunkCoords(x, z));
            job.dry = (Boolean) providerTerrainA.invoke(w.provider, x, z, buffer);
            job.buffer = buffer;
            net.minecraft.world.gen.MapGenBase caves = w.caves;
            if (caves != null) {
                carveCaves(job, caves, buffer);
            }
        } catch (InvocationTargetException e) {
            job.error = e.getCause();
        } catch (Throwable t) {
            job.error = t;
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
            job.done.countDown();
        }
    }

    /**
     * The world's modded caves on this thread's copy. World.getBiome is answered from this chunk (ShapingHooks); any
     * question about another position puts the terrain back as it was and leaves the caves to the server thread.
     */
    private void carveCaves(Job job, net.minecraft.world.gen.MapGenBase caves, ChunkBuffer buffer) throws ReflectiveOperationException {
        net.minecraft.world.chunk.ChunkPrimer primer = ((com.pg85.otg.forge.generator.ForgeChunkBuffer) buffer).getChunkPrimer();
        char[] data = (char[]) primerData.get(primer);
        char[] before = data.clone();
        CURRENT_JOB.set(job);
        try {
            caves.generate(mcWorld, job.x, job.z, primer);
            job.cavesDone = true;
            CAVES_WORKER.incrementAndGet();
        } catch (com.exiledradio.multicore.terrain.FixedBiomeProvider.Unanswerable u) {
            System.arraycopy(before, 0, data, 0, data.length);
            job.cavesDone = false;
            if (CAVES_FALLBACK.incrementAndGet() <= 3 && com.exiledradio.multicore.MultiCoreConfig.stats) {
                com.exiledradio.multicore.Log.LOGGER.info("Multi-Core: caves for chunk {},{} back to the server thread: {}", job.x, job.z,
                        u.getMessage(), u);
            }
        } finally {
            CURRENT_JOB.remove();
        }
    }

    /** Server thread: World.getBiome for the 256 columns of chunk (0,0). */
    private net.minecraft.world.biome.Biome[] originBiomes() {
        net.minecraft.world.biome.Biome[] b = new net.minecraft.world.biome.Biome[256];
        net.minecraft.util.math.BlockPos.MutableBlockPos pos = new net.minecraft.util.math.BlockPos.MutableBlockPos();
        for (int i = 0; i < 256; i++) {
            b[i] = mcWorld.getBiome(pos.setPos(i & 15, 0, i >> 4));
        }
        return b;
    }

    /** ShapingHooks: World.getBiome on a thread that is carving caves for this world's chunk. */
    static net.minecraft.world.biome.Biome workerBiome(World world, net.minecraft.util.math.BlockPos pos) {
        Job job = CURRENT_JOB.get();
        if (job == null) {
            return null;
        }
        Worker w = CURRENT.get();
        if (w == null || w.world.getWorld() != world) {
            return null;
        }
        if (pos.getX() >> 4 == 0 && pos.getZ() >> 4 == 0 && (job.x != 0 || job.z != 0) && job.origin != null) {
            // NoiseThreader 1.1.1's Better Caves carving asks with chunk-local positions; on the server thread that is
            // chunk (0,0). Answered from the server thread's snapshot, checked again before the chunk is used.
            job.usedOrigin = true;
            return job.origin[(pos.getX() & 15) | (pos.getZ() & 15) << 4];
        }
        if (pos.getX() >> 4 != job.x || pos.getZ() >> 4 != job.z) {
            throw new com.exiledradio.multicore.terrain.FixedBiomeProvider.Unanswerable("biome outside the chunk " + pos);
        }
        LocalBiome b = w.world.getBiomeByOTGIdOrNull(job.biomes16[(pos.getX() & 15) | (pos.getZ() & 15) << 4]);
        if (b == null) {
            throw new com.exiledradio.multicore.terrain.FixedBiomeProvider.Unanswerable("no biome at " + pos);
        }
        return ((com.pg85.otg.forge.biomes.ForgeBiome) b).getHandle();
    }

    /** OTG's simple and multiple-layers surfaces only write the chunk buffer; anything else stays on OTG's path. */
    private boolean surfaceSafe(int id) {
        LocalBiome b = world.getConfigs().getBiomeByOTGIdOrNull(id);
        if (b == null || b.getBiomeConfig() == null) {
            return false;
        }
        SurfaceGenerator s = b.getBiomeConfig().surfaceAndGroundControl;
        if (s == null) {
            return false;
        }
        synchronized (surfaces) {
            Boolean ok = surfaces.get(s);
            if (ok == null) {
                ok = s.getClass() == SimpleSurfaceGenerator.class || s.getClass() == MultipleLayersSurfaceGenerator.class;
                surfaces.put(s, ok);
            }
            return ok;
        }
    }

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
        PIPELINES.entrySet().removeIf(e -> e.getValue() instanceof OtgPipeline && ((OtgPipeline) e.getValue()).mcWorld == world);
    }

    public static String stats() {
        return String.format("otg submitted=%d used=%d inline=%d waited=%d (%.1f ms) vanilla=%d unsafeSurface=%d failed=%d expired=%d cavesOnWorker=%d cavesBack=%d originChanged=%d",
                SUBMITTED.get(), USED.get(), INLINE.get(), WAITED.get(), WAIT_NANOS.get() / 1e6, VANILLA.get(),
                UNSAFE_SURFACE.get(), FAILED.get(), EXPIRED.get(), CAVES_WORKER.get(), CAVES_FALLBACK.get(), ORIGIN_CHANGED.get());
    }

    static final class Job {
        final int x;
        final int z;
        final long created = System.nanoTime();
        final CountDownLatch done = new CountDownLatch(1);
        private final AtomicBoolean claimed = new AtomicBoolean();
        volatile ChunkBuffer buffer;
        volatile boolean dry;
        volatile int[] biomes16;
        volatile boolean unsafeSurface;
        volatile boolean cavesDone;
        volatile net.minecraft.world.biome.Biome[] origin;
        volatile boolean usedOrigin;
        volatile Throwable error;

        Job(int x, int z) {
            this.x = x;
            this.z = z;
        }

        boolean claim() {
            return claimed.compareAndSet(false, true);
        }
    }
}
