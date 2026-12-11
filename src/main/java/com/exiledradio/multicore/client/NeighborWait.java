/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.client;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.mixin.client.RenderGlobalAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * client.waitForNeighbors: a render chunk is not handed to the builders while a column next to it, inside the view
 * distance, has not reached the client yet. When that column arrives, 1.12 marks its neighbors' border sections dirty
 * again, so a section built before it is built twice. Flying fast, the frontier arrives a column at a time and most
 * sections there were built twice; the second builds took the builders' time from sections still unbuilt (gaps in
 * the terrain). Modern Minecraft waits for neighbors the same way. Sections within 2 chunks of the camera never
 * wait, and none waits longer than {@link #MAX_WAIT_NS}. Held ones go back into chunksToUpdate after updateChunks.
 */
public final class NeighborWait {

    static final long MAX_WAIT_NS = 1_500_000_000L;
    public static long held;
    public static long released;
    public static long windowed;
    private static java.lang.reflect.Field queueField;
    private static boolean queueFailed;

    /** The dispatcher's build queue size, or -1 (ChunkRateClient's backlog too). */
    public static int queueSizeOf(Object dispatcher) {
        return queueSize(dispatcher);
    }

    /** The dispatcher's build queue size, or -1. */
    private static int queueSize(Object dispatcher) {
        if (dispatcher == null || queueFailed) {
            return -1;
        }
        try {
            if (queueField == null) {
                for (String n : new String[] {"field_178519_d", "queueChunkUpdates"}) {
                    try {
                        queueField = dispatcher.getClass().getDeclaredField(n);
                        queueField.setAccessible(true);
                        break;
                    } catch (NoSuchFieldException ignored) {
                        // next name
                    }
                }
                if (queueField == null) {
                    queueFailed = true;
                    Log.LOGGER.warn("Multi-Core: client.buildQueueWindow off: the build queue was not found");
                    return -1;
                }
            }
            Object q = queueField.get(dispatcher);
            return q instanceof java.util.Collection ? ((java.util.Collection<?>) q).size() : -1;
        } catch (ReflectiveOperationException | RuntimeException ex) {
            queueFailed = true;
            return -1;
        }
    }
    private static boolean logged;
    private static final List<RenderChunk> HELD = new ArrayList<>();
    private static final Map<RenderChunk, Long> SINCE = new IdentityHashMap<>();

    private NeighborWait() {
    }

    /** updateChunks HEAD: takes the render chunks that should wait out of chunksToUpdate. */
    public static void hold(RenderGlobal rg) {
        int window = ChunkUpdates.optiFineLimits() ? 0 : MultiCoreConfig.buildQueueWindow;
        if ((!MultiCoreConfig.waitForNeighbors && window <= 0) || !NearbyPrebuild.usable()) {
            return;
        }
        RenderGlobalAccessor a = (RenderGlobalAccessor) rg;
        WorldClient world = a.multicore$world();
        Entity cam = Minecraft.getMinecraft().getRenderViewEntity();
        Set<RenderChunk> toUpdate = a.multicore$chunksToUpdate();
        if (world == null || cam == null || toUpdate == null || toUpdate.isEmpty()) {
            return;
        }
        int view = Minecraft.getMinecraft().gameSettings.renderDistanceChunks;
        int pcx = ((int) Math.floor(cam.posX)) >> 4;
        int pcz = ((int) Math.floor(cam.posZ)) >> 4;
        long now = System.nanoTime();
        int room = Integer.MAX_VALUE;
        if (window > 0) {
            int queued = queueSize(a.multicore$renderDispatcher());
            if (queued >= 0) {
                room = Math.max(0, window - queued);
            }
        }
        for (Iterator<RenderChunk> it = toUpdate.iterator(); it.hasNext(); ) {
            RenderChunk rc = it.next();
            BlockPos p = rc.getPosition();
            int cx = p.getX() >> 4;
            int cz = p.getZ() >> 4;
            boolean near = Math.max(Math.abs(cx - pcx), Math.abs(cz - pcz)) <= 2;
            if (!near && room <= 0) {
                // The build queue holds enough: the rest waits here, where the next search sorts it by where the
                // camera is then (the queue sorts by the distance when queued; flying fast, that goes stale).
                it.remove();
                HELD.add(rc);
                windowed++;
                continue;
            }
            if (near || !MultiCoreConfig.waitForNeighbors || !missingNeighbor(world, cx, cz, pcx, pcz, view)) {
                SINCE.remove(rc);
                room--;
                continue;
            }
            Long since = SINCE.get(rc);
            if (since == null) {
                SINCE.put(rc, now);
            } else if (now - since > MAX_WAIT_NS) {
                SINCE.remove(rc);
                released++;
                continue;
            }
            it.remove();
            HELD.add(rc);
            held++;
        }
        if (SINCE.size() > 20000) {
            SINCE.clear();
        }
        if (!logged && held + windowed > 0) {
            logged = true;
            Log.LOGGER.info("Multi-Core: render chunk builds held back (client.waitForNeighbors {}, client.buildQueueWindow {})",
                    MultiCoreConfig.waitForNeighbors, MultiCoreConfig.buildQueueWindow);
        }
    }

    /** updateChunks TAIL: puts the held ones back. */
    public static void restore(RenderGlobal rg) {
        if (HELD.isEmpty()) {
            return;
        }
        Set<RenderChunk> toUpdate = ((RenderGlobalAccessor) rg).multicore$chunksToUpdate();
        if (toUpdate != null) {
            toUpdate.addAll(HELD);
        }
        HELD.clear();
    }

    private static boolean missingNeighbor(WorldClient world, int cx, int cz, int pcx, int pcz, int view) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                int nx = cx + dx;
                int nz = cz + dz;
                if (Math.max(Math.abs(nx - pcx), Math.abs(nz - pcz)) > view) {
                    continue;
                }
                Chunk c = world.getChunkProvider().getLoadedChunk(nx, nz);
                if (c == null || c.isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }
}
