/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.genahead;

import com.exiledradio.multicore.MultiCoreConfig;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.DimensionManager;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * chunks.genAhead (off by default): generates chunks just outside players' view with the server's spare time, so a
 * player moving on finds them done. Each chunk is made exactly as a player's load makes it (provideChunk: terrain,
 * then population once its +x, +z, +x+z neighbors are loaded, which this loads too); the output is unchanged.
 *
 * <p>At the end of each server tick: the time left of the 50 ms tick, less chunks.genAheadMarginMs, capped at
 * chunks.genAheadBudgetMs, nothing after a tick that ran over 50 ms. Per player, the missing chunks in the ring
 * view+1..view+chunks.genAheadRings, nearest to where the player will be in chunks.genAheadLookaheadTicks first. A
 * chunk is started only if the time left is over the recent 90th-percentile chunk cost (a slow chunk still runs whole).
 * Players that just joined or jumped (teleport) are left alone for 40 ticks. The chunks this loads and no player
 * watches are unloaded once every player is chunks.genAheadRings+2 chunks past them, or when over
 * chunks.genAheadMaxLoaded.
 */
public final class GenAhead {

    private static final class Mover {
        double x, z, vx, vz;
        int quietUntil;
        boolean seen;
    }

    private static final Map<EntityPlayer, Mover> MOVERS = new WeakHashMap<>();
    private static final Map<WorldServer, LongLinkedOpenHashSet> OURS = new WeakHashMap<>();
    private static final Map<WorldServer, LongOpenHashSet> DONE = new WeakHashMap<>();
    private static final long[] COSTS = new long[64];
    private static int costCount;
    private static long tickStart;
    private static long lastTick;
    private static int ticks;

    // Counters.
    private static long generated, chunksLoaded, unloaded, skippedLong, skippedBudget, ticksWorked, nanosWorked;
    private static long entered, enteredReady, maxChunkNanos, scans, candidates, quiet, notMp;

    private GenAhead() {
    }

    private static List<EntityPlayerMP> players(WorldServer w) {
        return ((com.exiledradio.multicore.mixin.genahead.PlayerChunkMapGenAheadAccessor) w.getPlayerChunkMap())
                .multicore$players();
    }

    public static boolean enabled() {
        return MultiCoreConfig.genAhead;
    }

    /** ServerTickEvent START. */
    public static void tickStart() {
        tickStart = System.nanoTime();
    }

    /** ServerTickEvent END. */
    public static void tickEnd(MinecraftServer server) {
        long now = System.nanoTime();
        long used = now - tickStart;
        long previous = lastTick;
        lastTick = used;
        ticks++;
        if (ticks % 20 == 0) {
            for (WorldServer w : DimensionManager.getWorlds()) {
                release(w);
            }
        }
        if (MultiCoreConfig.genAheadBudgetMs <= 0) {
            return;
        }
        if (previous > 50_000_000L || used > 50_000_000L) {
            skippedLong++;
            return;
        }
        long budget = Math.min(MultiCoreConfig.genAheadBudgetMs * 1_000_000L,
                50_000_000L - used - MultiCoreConfig.genAheadMarginMs * 1_000_000L);
        if (budget <= 0) {
            skippedBudget++;
            return;
        }
        long end = now + budget;
        // A chunk may start while under the cap if the tick's whole spare time still fits a slow (p90) one.
        long hard = now + 50_000_000L - used - MultiCoreConfig.genAheadMarginMs * 1_000_000L;
        boolean worked = false;
        for (WorldServer w : DimensionManager.getWorlds()) {
            if (players(w).isEmpty()) {
                continue;
            }
            worked |= work(w, end, hard);
            if (System.nanoTime() >= end) {
                break;
            }
        }
        if (worked) {
            ticksWorked++;
            nanosWorked += System.nanoTime() - now;
        }
    }

    private static boolean work(WorldServer w, long end, long hard) {
        int view = w.getMinecraftServer().getPlayerList().getViewDistance();
        int rings = Math.max(1, MultiCoreConfig.genAheadRings);
        int look = Math.max(0, MultiCoreConfig.genAheadLookaheadTicks);
        ChunkProviderServer provider = w.getChunkProvider();
        LongOpenHashSet done = DONE.computeIfAbsent(w, k -> new LongOpenHashSet());
        boolean worked = false;
        for (EntityPlayer p : new ArrayList<>(players(w))) {
            if (!(p instanceof EntityPlayerMP)) {
                notMp++;
                continue;
            }
            Mover m = MOVERS.computeIfAbsent(p, k -> new Mover());
            double dx = p.posX - m.x;
            double dz = p.posZ - m.z;
            boolean jumped = !m.seen || dx * dx + dz * dz > 64 * 64;
            m.x = p.posX;
            m.z = p.posZ;
            m.seen = true;
            if (jumped) {
                // Joined or teleported: the player's own loading goes first.
                m.vx = m.vz = 0;
                m.quietUntil = ticks + 40;
                continue;
            }
            m.vx = m.vx * 0.8 + dx * 0.2;
            m.vz = m.vz * 0.8 + dz * 0.2;
            if (ticks < m.quietUntil) {
                quiet++;
                continue;
            }
            scans++;
            int pcx = (int) Math.floor(p.posX) >> 4;
            int pcz = (int) Math.floor(p.posZ) >> 4;
            int tcx = (int) Math.floor(p.posX + m.vx * look) >> 4;
            int tcz = (int) Math.floor(p.posZ + m.vz * look) >> 4;
            // The missing chunks of the ring, nearest to where the player is going first.
            List<long[]> missing = new ArrayList<>();
            int r = view + rings;
            for (int x = pcx - r; x <= pcx + r; x++) {
                for (int z = pcz - r; z <= pcz + r; z++) {
                    if (Math.max(Math.abs(x - pcx), Math.abs(z - pcz)) <= view) {
                        continue;
                    }
                    long key = ChunkPos.asLong(x, z);
                    if (done.contains(key)) {
                        continue;
                    }
                    Chunk c = provider.getLoadedChunk(x, z);
                    if (c != null ? c.isTerrainPopulated() : provider.isChunkGeneratedAt(x, z)) {
                        done.add(key);
                        continue;
                    }
                    long ddx = x - tcx;
                    long ddz = z - tcz;
                    missing.add(new long[] {ddx * ddx + ddz * ddz, x, z});
                }
            }
            candidates += missing.size();
            if (missing.isEmpty()) {
                continue;
            }
            missing.sort((a, b) -> Long.compare(a[0], b[0]));
            for (long[] c : missing) {
                long t = System.nanoTime();
                if (t >= end || hard - t < p90()) {
                    return worked;
                }
                generate(w, provider, (int) c[1], (int) c[2], done);
                worked = true;
            }
        }
        return worked;
    }

    /** One chunk, made as a player's load makes it, and populated (its +x, +z, +x+z neighbors loaded too). */
    private static void generate(WorldServer w, ChunkProviderServer provider, int x, int z, LongOpenHashSet done) {
        long t0 = System.nanoTime();
        LongLinkedOpenHashSet ours = OURS.computeIfAbsent(w, k -> new LongLinkedOpenHashSet());
        int[][] order = {{0, 0}, {1, 0}, {0, 1}, {1, 1}};
        for (int[] o : order) {
            if (provider.getLoadedChunk(x + o[0], z + o[1]) == null) {
                provider.provideChunk(x + o[0], z + o[1]);
                ours.add(ChunkPos.asLong(x + o[0], z + o[1]));
                chunksLoaded++;
            }
        }
        Chunk c = provider.getLoadedChunk(x, z);
        if (c != null && c.isTerrainPopulated()) {
            done.add(ChunkPos.asLong(x, z));
        }
        generated++;
        long cost = System.nanoTime() - t0;
        maxChunkNanos = Math.max(maxChunkNanos, cost);
        COSTS[costCount++ % COSTS.length] = cost;
    }

    private static long p90() {
        int n = Math.min(costCount, COSTS.length);
        if (n < 8) {
            return 0;
        }
        long[] c = Arrays.copyOf(COSTS, n);
        Arrays.sort(c);
        // One rare slow chunk (a structure, 0.5 s) must not stop gen-ahead: at most 2 x the median.
        return Math.min(c[(int) (n * 0.9)], 2 * c[n / 2]);
    }

    /** Every 20 ticks: chunks loaded here that no player watches and every player has left behind go to unload. */
    private static void release(WorldServer w) {
        LongLinkedOpenHashSet ours = OURS.get(w);
        LongOpenHashSet done = DONE.get(w);
        if (done != null && done.size() > 1 << 16) {
            done.clear();
        }
        if (ours == null || ours.isEmpty()) {
            return;
        }
        int view = w.getMinecraftServer().getPlayerList().getViewDistance();
        int keep = view + Math.max(1, MultiCoreConfig.genAheadRings) + 2;
        PlayerChunkMap map = w.getPlayerChunkMap();
        ChunkProviderServer provider = w.getChunkProvider();
        int over = ours.size() - Math.max(64, MultiCoreConfig.genAheadMaxLoaded);
        for (LongIterator it = ours.iterator(); it.hasNext(); ) {
            long k = it.nextLong();
            int x = (int) k;
            int z = (int) (k >> 32);
            Chunk c = provider.getLoadedChunk(x, z);
            if (c == null || map.contains(x, z)) {
                // Gone, or a player's now (vanilla unloads it when they leave).
                it.remove();
                continue;
            }
            boolean near = false;
            for (EntityPlayer p : players(w)) {
                int pcx = (int) Math.floor(p.posX) >> 4;
                int pcz = (int) Math.floor(p.posZ) >> 4;
                if (Math.max(Math.abs(x - pcx), Math.abs(z - pcz)) <= keep) {
                    near = true;
                    break;
                }
            }
            if (!near || over-- > 0) {
                provider.queueUnload(c);
                it.remove();
                unloaded++;
            }
        }
    }

    /** RETURN of PlayerChunkMapEntry's constructor: a chunk entering a player's view, generated already or not. */
    public static void entered(WorldServer w, int x, int z) {
        entered++;
        Chunk c = w.getChunkProvider().getLoadedChunk(x, z);
        if (c != null ? c.isTerrainPopulated() : w.getChunkProvider().isChunkGeneratedAt(x, z)) {
            enteredReady++;
        }
    }

    public static String stats() {
        return String.format("genAhead: %d chunks generated ahead (%d loaded), %d unloaded, %d ticks worked (%.0f ms, "
                        + "slowest chunk %.1f ms, p90 %.1f ms), skipped %d ticks over 50 ms, %d ticks without time; chunks "
                        + "entering view: %d, %d ready (%.1f%%); scans %d, candidates %d, quiet %d, not MP %d", generated, chunksLoaded, unloaded, ticksWorked,
                nanosWorked / 1e6, maxChunkNanos / 1e6, p90() / 1e6, skippedLong, skippedBudget, entered, enteredReady,
                entered == 0 ? 0 : 100.0 * enteredReady / entered, scans, candidates, quiet, notMp);
    }
}
