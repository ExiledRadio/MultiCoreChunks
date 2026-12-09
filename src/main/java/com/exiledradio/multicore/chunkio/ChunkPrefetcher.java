/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunkio;

import java.util.Map;
import java.util.WeakHashMap;

import com.exiledradio.multicore.MultiCore;
import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.mixin.chunkio.PlayerChunkMapAccessor;
import com.exiledradio.multicore.pool.WorkerPool;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.chunk.storage.IChunkLoader;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.chunkio.ChunkIOExecutor;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * Chunk loading job. Each world tick, for every player in the world's PlayerChunkMap (so anything that loads chunks
 * the way players do), predicts where the player will be in {@code lookaheadTicks} from their last movement and
 * queues reads of the unloaded chunks around that point, nearest first, out to view distance + prefetchExtra.
 * Reads run on the worker pool; the load itself still happens where and when 1.12 decides.
 */
public final class ChunkPrefetcher {

    private static final int MAX_SUBMITS_PER_TICK = 256;

    private final Map<EntityPlayerMP, double[]> last = new WeakHashMap<>();
    private final Map<EntityPlayerMP, long[]> lastCenter = new WeakHashMap<>();
    private int ticks;

    public static void serverStarted() {
        ChunkIOExecutor.adjustPoolSize(0);
        MultiCore.LOGGER.info("Multi-Core chunk loading: {} Forge chunk IO threads, prefetch {} (view + {} rings, {} ticks ahead)",
                MultiCoreConfig.resolvedIoThreads(), MultiCoreConfig.prefetch ? "on" : "off",
                MultiCoreConfig.prefetchExtra, MultiCoreConfig.lookaheadTicks);
    }

    @SubscribeEvent
    public void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.world.isRemote || !MultiCoreConfig.prefetch) {
            return;
        }
        WorldServer world = (WorldServer) event.world;
        ChunkProviderServer provider = world.getChunkProvider();
        IChunkLoader loader = provider.chunkLoader;
        if (!(loader instanceof AnvilChunkLoader)) {
            return;
        }
        PrefetchCache cache = ((PrefetchHolder) loader).multicore$cache();
        if (++ticks % 100 == 0) {
            cache.expire();
        }
        PlayerChunkMapAccessor map = (PlayerChunkMapAccessor) world.getPlayerChunkMap();
        int radius = map.multicore$viewRadius() + Math.max(0, MultiCoreConfig.prefetchExtra);
        int budget = MAX_SUBMITS_PER_TICK;
        for (EntityPlayerMP p : map.multicore$players()) {
            if (p.world != world && p.dimension != world.provider.getDimension()) {
                continue;
            }
            double[] prev = last.get(p);
            double vx = 0;
            double vz = 0;
            if (prev != null) {
                vx = p.posX - prev[0];
                vz = p.posZ - prev[1];
                prev[0] = p.posX;
                prev[1] = p.posZ;
            } else {
                last.put(p, new double[] {p.posX, p.posZ});
            }
            // Teleports are not movement.
            if (vx * vx + vz * vz > 64 * 64) {
                vx = 0;
                vz = 0;
            }
            int cx = (int) Math.floor((p.posX + vx * MultiCoreConfig.lookaheadTicks) / 16.0);
            int cz = (int) Math.floor((p.posZ + vz * MultiCoreConfig.lookaheadTicks) / 16.0);
            long[] lc = lastCenter.get(p);
            if (lc != null && lc[0] == cx && lc[1] == cz && lc[2] == 1) {
                continue;
            }
            int before = budget;
            budget = queue(world, provider, cache, (AnvilChunkLoader) loader, cx, cz, radius, budget);
            boolean complete = budget > 0;
            if (lc == null) {
                lastCenter.put(p, new long[] {cx, cz, complete ? 1 : 0});
            } else {
                lc[0] = cx;
                lc[1] = cz;
                lc[2] = complete ? 1 : 0;
            }
            if (budget <= 0 && before > 0) {
                break;
            }
        }
    }

    /** Square rings around (cx, cz), nearest first. Returns the submit budget left. */
    private static int queue(WorldServer world, ChunkProviderServer provider, PrefetchCache cache,
                             AnvilChunkLoader loader, int cx, int cz, int radius, int budget) {
        WorkerPool pool = WorkerPool.get();
        for (int r = 0; r <= radius && budget > 0; r++) {
            for (int dx = -r; dx <= r && budget > 0; dx++) {
                for (int dz = -r; dz <= r && budget > 0; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) {
                        continue;
                    }
                    int x = cx + dx;
                    int z = cz + dz;
                    if (provider.getLoadedChunk(x, z) != null || cache.known(ChunkPos.asLong(x, z))) {
                        continue;
                    }
                    Object ticket = cache.claim(x, z);
                    if (ticket == null) {
                        continue;
                    }
                    budget--;
                    pool.submit(r, () -> cache.read(x, z, ticket));
                }
            }
        }
        return budget;
    }

    @SubscribeEvent
    public void worldUnload(WorldEvent.Unload event) {
        if (event.getWorld().isRemote) {
            return;
        }
        IChunkLoader loader = ((WorldServer) event.getWorld()).getChunkProvider().chunkLoader;
        if (loader instanceof PrefetchHolder) {
            ((PrefetchHolder) loader).multicore$cache().clear();
        }
    }

    public static String stats() {
        return PrefetchCache.stats();
    }
}
