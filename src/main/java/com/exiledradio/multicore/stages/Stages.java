/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.stages;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

import com.exiledradio.multicore.Log;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;

/**
 * worldgen.stages (P7 W0, off by default). A chunk is SETTLED once it and its -x, -z and -x-z neighbors are populated:
 * those are the four 1.12 populations that write into it (population of x, z writes into x..x+1, z..z+1). Until then
 * it is not sent to players, and Backport Core (lighting.deferGenLight) skips its per-block light and lights it once
 * when it settles. A chunk stays settled until it unloads.
 *
 * <p>Stages before SETTLED (TERRAIN, POPULATED) are the chunk's own flags; nothing is kept for them. Server thread only:
 * from another thread every chunk reads as settled.
 */
public final class Stages {

    private static final Map<World, LongOpenHashSet> SETTLED = new WeakHashMap<>();
    private static final List<BiConsumer<WorldServer, ChunkPos>> LISTENERS = new CopyOnWriteArrayList<>();
    /** Chunks a held send asked for this tick, per world: the ring on the -x and -z sides of the view. */
    private static final int RING_PER_TICK = 4;
    private static World ringWorld;
    private static long ringTick = Long.MIN_VALUE;
    private static int ringUsed;

    static long settledCount;
    static long sendsHeld;
    static long ringLoaded, ringAsked, ringQueued;

    private Stages() {
    }

    public static void addListener(BiConsumer<WorldServer, ChunkPos> listener) {
        LISTENERS.add(listener);
    }

    private static boolean serverThread(World world) {
        return world instanceof WorldServer && world.getMinecraftServer() != null
                && world.getMinecraftServer().isCallingFromMinecraftThread();
    }

    public static boolean isSettled(World world, int cx, int cz) {
        if (!serverThread(world)) {
            return true;
        }
        LongOpenHashSet set = SETTLED.get(world);
        return set != null && set.contains(ChunkPos.asLong(cx, cz));
    }

    private static boolean populated(ChunkProviderServer p, int cx, int cz) {
        Chunk c = p.getLoadedChunk(cx, cz);
        // P8.3: a population handed to the worldgen thread counts once committed.
        return c != null && c.isTerrainPopulated() && !com.exiledradio.multicore.population.WorldgenThread.pending(c.getWorld(), cx, cz);
    }

    /** TAIL of {@code Chunk.populate(IChunkProvider, IChunkGenerator)} (every chunk load and generation). */
    public static void afterPopulate(Chunk chunk) {
        World world = chunk.getWorld();
        if (!serverThread(world)) {
            return;
        }
        // Its load may have run the populations of itself and its -x, -z, -x-z neighbors, which write into the
        // 3 x 3 around it: any of those may have settled.
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                trySettle((WorldServer) world, chunk.x + dx, chunk.z + dz);
            }
        }
    }

    private static void trySettle(WorldServer world, int cx, int cz) {
        LongOpenHashSet set = SETTLED.computeIfAbsent(world, w -> new LongOpenHashSet());
        long key = ChunkPos.asLong(cx, cz);
        if (set.contains(key)) {
            return;
        }
        ChunkProviderServer p = world.getChunkProvider();
        if (!populated(p, cx, cz) || !populated(p, cx - 1, cz) || !populated(p, cx, cz - 1) || !populated(p, cx - 1, cz - 1)) {
            return;
        }
        set.add(key);
        settledCount++;
        if (!LISTENERS.isEmpty()) {
            ChunkPos pos = new ChunkPos(cx, cz);
            for (BiConsumer<WorldServer, ChunkPos> l : LISTENERS) {
                l.accept(world, pos);
            }
        }
    }

    public static void unloaded(World world, int cx, int cz) {
        LongOpenHashSet set = SETTLED.get(world);
        if (set != null) {
            set.remove(ChunkPos.asLong(cx, cz));
        }
    }

    public static void worldUnloaded(World world) {
        SETTLED.remove(world);
    }

    /**
     * HEAD of {@code PlayerChunkMapEntry.sendToPlayers}: true holds the send. A chunk that is populated but not settled
     * because a -x / -z / -x-z neighbor is not loaded has that neighbor loaded or generated (a few a tick), so the
     * chunks on those edges of the view can settle; vanilla only sends chunks whose 3 x 3 is loaded anyway.
     */
    public static boolean holdSend(PlayerChunkMapEntry entry) {
        Chunk chunk = entry.getChunk();
        if (!entry.isSentToPlayers()) {
            Delay.seen(entry, chunk);
        }
        if (chunk == null || entry.isSentToPlayers() || !chunk.isTerrainPopulated()) {
            return false;
        }
        World world = chunk.getWorld();
        if (!serverThread(world)) {
            return false;
        }
        if (isSettled(world, chunk.x, chunk.z)) {
            checkSend((WorldServer) world, chunk);
            Delay.released(entry, chunk);
            return false;
        }
        WorldServer ws = (WorldServer) world;
        ChunkProviderServer p = ws.getChunkProvider();
        long tick = ws.getTotalWorldTime();
        if (ringWorld != ws || ringTick != tick) {
            ringWorld = ws;
            ringTick = tick;
            ringUsed = 0;
        }
        for (int dx = -1; dx <= 0; dx++) {
            for (int dz = -1; dz <= 0; dz++) {
                if ((dx != 0 || dz != 0) && p.getLoadedChunk(chunk.x + dx, chunk.z + dz) == null && ringUsed < RING_PER_TICK) {
                    // Not generated yet: asked of the worldgen thread, never waited for here (the send stays held).
                    if (com.exiledradio.multicore.population.WorldgenThread.askForRing(ws, chunk.x + dx, chunk.z + dz)) {
                        ringAsked++;
                        continue;
                    }
                    ringUsed++;
                    ringLoaded++;
                    Chunk ring = p.provideChunk(chunk.x + dx, chunk.z + dz);
                    // Outside every view, so the player chunk map never unloads it: queued here, or each flight
                    // leaves a trail of loaded chunks behind it (heap and ticking grow without end). Leased chunks are
                    // kept by skipUnload; one asked for again before the unload is taken back off the queue.
                    if (ring != null && ws.getPlayerChunkMap().getEntry(ring.x, ring.z) == null) {
                        p.queueUnload(ring);
                        ringQueued++;
                    }
                }
            }
        }
        // The neighbors loaded may have settled it (their population TAIL ran inside provideChunk).
        if (isSettled(world, chunk.x, chunk.z)) {
            checkSend(ws, chunk);
            Delay.released(entry, chunk);
            return false;
        }
        sendsHeld++;
        return true;
    }

    private static long sendsChecked, sendsStale, sendsEmpty;

    /**
     * Debug (holes report): a chunk about to be sent should be the world's own and have terrain. Logs the first few
     * that are not: a different object than the provider holds, or no solid/liquid block in 16 columns at y 20 and 40.
     */
    private static void checkSend(WorldServer ws, Chunk chunk) {
        sendsChecked++;
        Chunk loaded = ws.getChunkProvider().getLoadedChunk(chunk.x, chunk.z);
        if (loaded != chunk) {
            if (sendsStale++ < 10) {
                Log.LOGGER.warn("Multi-Core stages: sending {},{} from an entry whose chunk is not the loaded one ({})",
                        chunk.x, chunk.z, loaded == null ? "none loaded" : "another object loaded");
            }
        }
        if (ws.provider.getDimension() != 0) {
            return;
        }
        int solid = 0;
        for (int i = 0; i < 16; i++) {
            int x = (i & 3) * 4 + 1;
            int z = (i >> 2) * 4 + 1;
            if (!chunk.getBlockState(x, 20, z).getBlock().isAir(chunk.getBlockState(x, 20, z), ws, new net.minecraft.util.math.BlockPos(x, 20, z))) {
                solid++;
            }
            if (!chunk.getBlockState(x, 40, z).getBlock().isAir(chunk.getBlockState(x, 40, z), ws, new net.minecraft.util.math.BlockPos(x, 40, z))) {
                solid++;
            }
        }
        if (solid == 0 && sendsEmpty++ < 20) {
            int sections = 0;
            for (net.minecraft.world.chunk.storage.ExtendedBlockStorage s : chunk.getBlockStorageArray()) {
                if (s != null && !s.isEmpty()) {
                    sections++;
                }
            }
            Log.LOGGER.warn("Multi-Core stages: sending {},{} with no terrain at y 20 / 40 ({} non-empty sections of {}, "
                    + "populated {}, light populated {}, ticked {})", chunk.x, chunk.z, sections,
                    chunk.getBlockStorageArray().length, chunk.isTerrainPopulated(), chunk.isLightPopulated(),
                    chunk.wasTicked());
        }
    }

    public static String stats() {
        int tracked = 0;
        for (LongOpenHashSet s : SETTLED.values()) {
            tracked += s.size();
        }
        return "worldgen.stages settled=" + settledCount + " tracked=" + tracked + " sendsHeld=" + sendsHeld
                + " sendsChecked=" + sendsChecked + " stale=" + sendsStale + " empty=" + sendsEmpty + "; " + Delay.report()
                + " ringLoaded=" + ringLoaded + " ringAsked=" + ringAsked + " ringQueuedToUnload=" + ringQueued;
    }

    /** Hands Backport Core the settle test and listener when its light engine can defer generation light. */
    public static void linkCore() {
        if (!net.minecraftforge.fml.common.Loader.isModLoaded("backportcore")) {
            return;
        }
        try {
            Class<?> engine = Class.forName("com.exiledradio.backportcore.light.LightEngine");
            MethodHandle use = MethodHandles.publicLookup().findStatic(engine, "useStages",
                    MethodType.methodType(void.class, java.util.function.BiPredicate.class));
            MethodHandle settled = MethodHandles.publicLookup().findStatic(engine, "settled",
                    MethodType.methodType(void.class, World.class, int.class, int.class));
            java.util.function.BiPredicate<World, Long> test = (w, k) -> isSettled(w, (int) (long) k, (int) (k >> 32));
            use.invoke(test);
            addListener((w, pos) -> {
                try {
                    settled.invoke((World) w, pos.x, pos.z);
                } catch (Throwable t) {
                    throw new RuntimeException(t);
                }
            });
            Log.LOGGER.info("worldgen.stages: Backport Core told when chunks settle.");
        } catch (NoSuchMethodException e) {
            Log.LOGGER.info("worldgen.stages: this Backport Core has no stage support; chunks are only held until settled.");
        } catch (Throwable t) {
            Log.LOGGER.warn("worldgen.stages: could not link Backport Core.", t);
        }
    }

    /**
     * How long chunks near players wait to be sent: from the first send attempt (the player's view wants the chunk)
     * to the attempt stages lets through with the chunk populated, split into waiting for the chunk (generation or
     * load), for its population, and held for settling. Near = within 8 chunks of a player. Logged every 2 minutes.
     */
    static final class Delay {
        private static final Map<PlayerChunkMapEntry, long[]> T = new WeakHashMap<>();
        private static final long[] SAMPLES = new long[4096];
        private static int samples;
        private static long count, sumTotal, sumChunk, sumPop, sumHeld, over1s, over3s, max;
        private static long lastLog = System.nanoTime();
        /** The first ask: chunks first asked for within 10 s of it (joining, a teleport into new ground) are left out. */
        private static long firstSeen;

        static void seen(PlayerChunkMapEntry entry, Chunk chunk) {
            long now = System.nanoTime();
            long[] t = T.get(entry);
            if (firstSeen == 0) {
                firstSeen = now;
            }
            if (t == null) {
                if (T.size() > 50000) {
                    T.clear();
                }
                t = new long[] {now, 0, 0};
                T.put(entry, t);
            }
            if (chunk != null && t[1] == 0) {
                t[1] = now;
            }
            if (chunk != null && chunk.isTerrainPopulated() && t[2] == 0) {
                t[2] = now;
            }
        }

        static void released(PlayerChunkMapEntry entry, Chunk chunk) {
            // Terrain populated, not isPopulated (that also needs a chunk tick, which a send can come before).
            if (!chunk.isTerrainPopulated()) {
                return;
            }
            long[] t = T.remove(entry);
            if (t == null || t[1] == 0 || t[2] == 0) {
                return;
            }
            // The entry's own players (the bench's fake players are in no world's player list).
            boolean nearby = entry.getClosestPlayerDistance() <= 128.0 * 128.0;
            long now = System.nanoTime();
            if (nearby && t[0] - firstSeen > 10_000_000_000L) {
                long total = now - t[0];
                count++;
                sumTotal += total;
                sumChunk += t[1] - t[0];
                sumPop += t[2] - t[1];
                sumHeld += now - t[2];
                if (total > 1_000_000_000L) {
                    over1s++;
                }
                if (total > 3_000_000_000L) {
                    over3s++;
                }
                max = Math.max(max, total);
                SAMPLES[samples++ & (SAMPLES.length - 1)] = total;
            }
            if (now - lastLog > 120_000_000_000L) {
                lastLog = now;
                Log.LOGGER.info("Multi-Core stages: {}", report());
            }
        }

        static String report() {
            if (count == 0) {
                return "send delay near players: none yet";
            }
            int n = Math.min(samples, SAMPLES.length);
            long[] s = java.util.Arrays.copyOf(SAMPLES, n);
            java.util.Arrays.sort(s);
            return String.format("send delay near players (within 8, after the first 10 s): %d chunks, avg %d ms (chunk %d, population %d, "
                    + "held %d), p95 %d ms, max %d ms, over 1 s %d, over 3 s %d", count, sumTotal / count / 1_000_000L,
                    sumChunk / count / 1_000_000L, sumPop / count / 1_000_000L, sumHeld / count / 1_000_000L,
                    s[(int) (n * 0.95)] / 1_000_000L, max / 1_000_000L, over1s, over3s);
        }
    }
}
