/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.debug;

import java.util.HashMap;
import java.util.Map;

import com.exiledradio.multicore.Log;

import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * Debug (debug.stats): chunks loaded on the server thread outside every player's view, by caller, and every 2 minutes
 * how many loaded chunks have no player chunk map entry (queued to unload or not).
 */
public final class OrphanChunks {

    private static final Map<String, int[]> CALLERS = new HashMap<>();
    private static int ticks;

    @SubscribeEvent
    public static void load(ChunkEvent.Load e) {
        if (!(e.getWorld() instanceof WorldServer)) {
            return;
        }
        WorldServer w = (WorldServer) e.getWorld();
        if (!w.getMinecraftServer().isCallingFromMinecraftThread()) {
            return;
        }
        Chunk c = e.getChunk();
        if (w.getPlayerChunkMap().getEntry(c.x, c.z) != null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (StackTraceElement f : new Throwable().getStackTrace()) {
            String cls = f.getClassName();
            if (cls.startsWith("java.") || cls.contains("eventhandler") || cls.contains("OrphanChunks")
                    || cls.contains("ChunkProviderServer") || cls.contains("ChunkIOExecutor") || cls.contains("ChunkEvent")
                    || cls.contains("ASMEventHandler") || cls.endsWith(".Chunk")) {
                continue;
            }
            sb.append(cls.substring(cls.lastIndexOf('.') + 1)).append('.').append(f.getMethodName()).append(" < ");
            if (++n == 8) {
                break;
            }
        }
        String k = sb.toString();
        synchronized (CALLERS) {
            CALLERS.computeIfAbsent(k, x -> new int[1])[0]++;
        }
    }

    private static final Map<String, int[]> UNQUEUERS = new HashMap<>();
    private static long unloads, unqueues;

    @SubscribeEvent
    public static void unload(ChunkEvent.Unload e) {
        if (e.getWorld() instanceof WorldServer) {
            unloads++;
        }
    }

    /** A chunk queued to unload read through getLoadedChunk (which takes it off the queue): by caller, sampled. */
    public static void unqueued(Chunk c) {
        if (!(c.getWorld() instanceof WorldServer) || ((WorldServer) c.getWorld()).getPlayerChunkMap().getEntry(c.x, c.z) != null || (unqueues++ & 15) != 0) {
            return;
        }
        String k = signature();
        synchronized (UNQUEUERS) {
            UNQUEUERS.computeIfAbsent(k, x -> new int[1])[0]++;
        }
    }

    private static String signature() {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (StackTraceElement f : new Throwable().getStackTrace()) {
            String cls = f.getClassName();
            if (cls.startsWith("java.") || cls.contains("OrphanChunks") || cls.contains("WorldgenThreadProviderMixin")) {
                continue;
            }
            sb.append(cls.substring(cls.lastIndexOf('.') + 1)).append('.').append(f.getMethodName()).append(" < ");
            if (++n == 9) {
                break;
            }
        }
        return sb.toString();
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || ++ticks % 2400 != 0) {
            return;
        }
        StringBuilder sb = new StringBuilder("Multi-Core orphans:");
        for (WorldServer w : DimensionManager.getWorlds()) {
            int loaded = 0, orphan = 0, queued = 0;
            for (Chunk c : w.getChunkProvider().getLoadedChunks()) {
                loaded++;
                if (w.getPlayerChunkMap().getEntry(c.x, c.z) == null) {
                    orphan++;
                    if (c.unloadQueued) {
                        queued++;
                    }
                }
            }
            sb.append(String.format(" dim %d loaded %d no-view %d (queued %d);", w.provider.getDimension(), loaded, orphan, queued));
        }
        sb.append(' ').append(com.exiledradio.multicore.chunksave.UnwatchedChunks.stats());
        sb.append("; unloads ").append(unloads).append(", unqueues off-view ~").append(unqueues);
        Log.LOGGER.info(sb.toString());
        synchronized (CALLERS) {
            CALLERS.entrySet().stream().sorted((a, b) -> b.getValue()[0] - a.getValue()[0]).limit(6)
                    .forEach(en -> Log.LOGGER.info("Multi-Core orphans: {} loads by {}", en.getValue()[0], en.getKey()));
        }
        synchronized (UNQUEUERS) {
            UNQUEUERS.entrySet().stream().sorted((x, y) -> y.getValue()[0] - x.getValue()[0]).limit(6)
                    .forEach(en -> Log.LOGGER.info("Multi-Core orphans: {} (x16) unqueued by {}", en.getValue()[0], en.getKey()));
        }
    }
}
