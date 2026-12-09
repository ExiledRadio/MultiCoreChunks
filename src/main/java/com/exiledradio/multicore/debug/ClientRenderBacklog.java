/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package com.exiledradio.multicore.debug;

import java.lang.reflect.Field;
import java.util.Collection;

import com.exiledradio.multicore.Log;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/**
 * Client debug: how many render chunks wait to be built or uploaded (RenderGlobal.chunksToUpdate, the chunk render
 * dispatcher's queues), sampled each client tick, logged every 5 s while any wait. Holes the server has already sent
 * show here, not in the server's send delay.
 */
@SideOnly(Side.CLIENT)
public final class ClientRenderBacklog {

    private Field toUpdate, dispatcher, updates, uploads;
    private boolean failed;
    private int ticks, samples, maxToUpdate, maxUpdates, maxUploads;
    private long sumToUpdate;
    private long gcCount, gcMillis, lastTick, worstTickGap;

    private static Field field(Class<?> c, String srg, String mcp) {
        for (String n : new String[] {srg, mcp}) {
            try {
                Field f = c.getDeclaredField(n);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                // next name
            }
        }
        return null;
    }

    private static int size(Object o) {
        return o instanceof Collection ? ((Collection<?>) o).size() : -1;
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END || failed) {
            return;
        }
        long nowMs = System.currentTimeMillis();
        if (lastTick != 0) {
            worstTickGap = Math.max(worstTickGap, nowMs - lastTick);
        }
        lastTick = nowMs;
        Minecraft mc = Minecraft.getMinecraft();
        WorldClient world = mc.world;
        RenderGlobal rg = mc.renderGlobal;
        if (world == null || rg == null) {
            return;
        }
        try {
            if (toUpdate == null) {
                toUpdate = field(RenderGlobal.class, "field_175009_l", "chunksToUpdate");
                dispatcher = field(RenderGlobal.class, "field_174995_M", "renderDispatcher");
                Object d = dispatcher == null ? null : dispatcher.get(rg);
                if (d != null) {
                    updates = field(d.getClass(), "field_178519_d", "queueChunkUpdates");
                    uploads = field(d.getClass(), "field_178524_h", "queueChunkUploads");
                }
                if (toUpdate == null) {
                    failed = true;
                    Log.LOGGER.warn("Multi-Core client render backlog: RenderGlobal.chunksToUpdate not found; off");
                    return;
                }
            }
            int a = size(toUpdate.get(rg));
            Object d = dispatcher == null ? null : dispatcher.get(rg);
            int b = d == null || updates == null ? -1 : size(updates.get(d));
            int c = d == null || uploads == null ? -1 : size(uploads.get(d));
            samples++;
            sumToUpdate += Math.max(0, a);
            maxToUpdate = Math.max(maxToUpdate, a);
            maxUpdates = Math.max(maxUpdates, b);
            maxUploads = Math.max(maxUploads, c);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            failed = true;
            Log.LOGGER.warn("Multi-Core client render backlog: off ({})", ex.toString());
            return;
        }
        if (++ticks >= 100) {
            long count = 0, millis = 0;
            for (java.lang.management.GarbageCollectorMXBean gc : java.lang.management.ManagementFactory.getGarbageCollectorMXBeans()) {
                count += Math.max(0, gc.getCollectionCount());
                millis += Math.max(0, gc.getCollectionTime());
            }
            Runtime rt = Runtime.getRuntime();
            Log.LOGGER.info("Multi-Core client render backlog (5 s): render chunks to build avg {} max {}, build queue max {}, "
                    + "upload queue max {}, fps {}, longest client tick gap {} ms, heap {} / {} MB, GC {} runs {} ms",
                    sumToUpdate / Math.max(1, samples), maxToUpdate, maxUpdates, maxUploads, Minecraft.getDebugFPS(), worstTickGap,
                    (rt.totalMemory() - rt.freeMemory()) >> 20, rt.maxMemory() >> 20, count - gcCount, millis - gcMillis);
            gcCount = count;
            gcMillis = millis;
            worstTickGap = 0;
            ticks = samples = maxToUpdate = maxUpdates = maxUploads = 0;
            sumToUpdate = 0;
        }
    }
}
