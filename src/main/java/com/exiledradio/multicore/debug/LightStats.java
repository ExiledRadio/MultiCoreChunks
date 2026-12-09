/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.debug;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.exiledradio.multicore.Log;

/**
 * debug.lightStats (P3 measurement, tests only): every time Alfheim's engine is asked to process its queue for one
 * light type, records who asked (by stack), whether the queue had work, how many queued positions, and how long the
 * processing took. Server thread only; other threads are counted apart. Reset when the server has started, logged at
 * stop.
 */
public final class LightStats {

    private static final class Row {
        long calls;
        long busy;
        long queued;
        long nanos;
        long maxQueued;
        long maxNanos;
    }

    private static final Map<String, Row> ROWS = new HashMap<>();
    private static final Map<String, Long> READERS = new HashMap<>();
    private static final StackWalker WALKER = StackWalker.getInstance();
    private static Thread serverThread;
    private static long otherThreads;
    private static Field queues;
    private static Field inner;
    private static Method size;
    private static boolean broken;

    private static String pendingKey;
    private static long pendingStart;
    private static long pendingQueued;

    private LightStats() {
    }

    public static void serverStarted() {
        serverThread = Thread.currentThread();
        ROWS.clear();
        READERS.clear();
        otherThreads = 0;
    }

    /** HEAD of LightingEngine.processLightUpdatesForType. */
    public static void begin(Object engine, Enum<?> type) {
        pendingKey = null;
        if (serverThread == null || broken) {
            return;
        }
        if (Thread.currentThread() != serverThread) {
            otherThreads++;
            return;
        }
        long n = queued(engine, type.ordinal());
        String[] caller = caller();
        String key = caller[0] + " " + type.name();
        Row r = ROWS.computeIfAbsent(key, k -> new Row());
        r.calls++;
        if (n > 0) {
            r.busy++;
            r.queued += n;
            r.maxQueued = Math.max(r.maxQueued, n);
            if (caller[1] != null) {
                READERS.merge(caller[1], 1L, Long::sum);
            }
            pendingKey = key;
            pendingQueued = n;
            pendingStart = System.nanoTime();
        }
    }

    /** RETURN of LightingEngine.processLightUpdatesForType. */
    public static void end() {
        if (pendingKey == null) {
            return;
        }
        long t = System.nanoTime() - pendingStart;
        Row r = ROWS.get(pendingKey);
        r.nanos += t;
        r.maxNanos = Math.max(r.maxNanos, t);
        pendingKey = null;
    }

    public static void log() {
        if (serverThread == null) {
            return;
        }
        List<Map.Entry<String, Row>> rows = new ArrayList<>(ROWS.entrySet());
        rows.sort((a, b) -> Long.compare(b.getValue().nanos, a.getValue().nanos));
        StringBuilder b = new StringBuilder("Multi-Core light stats (caller type: calls, with work, queued positions, ms, max queued, max ms)");
        long total = 0;
        for (Map.Entry<String, Row> e : rows) {
            Row r = e.getValue();
            total += r.nanos;
            b.append(String.format("%n  %-48s %9d %8d %9d %9.1f %7d %8.2f", e.getKey(), r.calls, r.busy, r.queued,
                    r.nanos / 1e6, r.maxQueued, r.maxNanos / 1e6));
        }
        b.append(String.format("%n  total processing %.1f ms; calls from other threads %d", total / 1e6, otherThreads));
        List<Map.Entry<String, Long>> readers = new ArrayList<>(READERS.entrySet());
        readers.sort((x, y) -> Long.compare(y.getValue(), x.getValue()));
        b.append("\n  light reads that found work, by reader (top 15):");
        for (int i = 0; i < Math.min(15, readers.size()); i++) {
            b.append(String.format("%n    %8d  %s", readers.get(i).getValue(), readers.get(i).getKey()));
        }
        Log.LOGGER.info(b.toString());
    }

    private static long queued(Object engine, int type) {
        try {
            if (queues == null) {
                queues = engine.getClass().getDeclaredField("lightUpdateQueues");
                queues.setAccessible(true);
            }
            Object q = ((Object[]) queues.get(engine))[type];
            if (inner == null) {
                inner = q.getClass().getDeclaredField("queue");
                inner.setAccessible(true);
                size = inner.getType().getMethod("size");
            }
            return ((Number) size.invoke(inner.get(q))).longValue();
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken = true;
            Log.LOGGER.warn("Multi-Core: light stats cannot read Alfheim's queues; off", e);
            return 0;
        }
    }

    /** {caller category, reader for light reads (or null)}. */
    private static String[] caller() {
        return WALKER.walk(frames -> {
            String category = null;
            String reader = null;
            boolean worldgen = false;
            boolean lightRead = false;
            for (StackWalker.StackFrame f : (Iterable<StackWalker.StackFrame>) frames.limit(64)::iterator) {
                String c = f.getClassName();
                String m = f.getMethodName();
                if (c.startsWith("dev.redstudio.alfheim.lighting") || c.startsWith("com.exiledradio.multicore.debug")
                        || c.startsWith("dev.redstudio.alfheim.mixin") || m.indexOf('$') >= 0) {
                    // Alfheim's engine, this class, and mixin handler methods merged into the targets.
                    continue;
                }
                if (category == null) {
                    category = category(c, m);
                    lightRead = category != null && category.startsWith("light read");
                    if (category == null) {
                        category = "other " + c.substring(c.lastIndexOf('.') + 1) + "." + m;
                    }
                    continue;
                }
                if (lightRead && reader == null && !c.equals("net.minecraft.world.chunk.Chunk")
                        && !c.equals("net.minecraft.world.World") && !c.equals("net.minecraft.world.WorldServer")
                        && !c.equals("net.minecraft.world.ChunkCache")) {
                    reader = c.substring(c.lastIndexOf('.') + 1) + "." + m;
                }
                if (c.equals("net.minecraft.world.chunk.Chunk") && (m.equals("populate") || m.equals("func_186030_a")
                        || m.equals("func_186034_a"))) {
                    worldgen = true;
                    break;
                }
            }
            return new String[] {(category == null ? "?" : category) + (worldgen ? " [worldgen]" : ""), reader};
        });
    }

    private static String category(String c, String m) {
        switch (c) {
            case "net.minecraft.world.chunk.Chunk":
                if (m.equals("getLightFor") || m.equals("func_177413_a")) {
                    return "light read getLightFor";
                }
                if (m.equals("getLightSubtracted") || m.equals("func_177443_a")) {
                    return "light read getLightSubtracted";
                }
                return null;
            case "net.minecraft.network.play.server.SPacketChunkData":
                return "chunk send";
            case "net.minecraft.world.chunk.storage.AnvilChunkLoader":
                return "save chunk";
            case "net.minecraft.world.gen.ChunkProviderServer":
                if (m.equals("saveChunks") || m.equals("func_186027_a")) {
                    return "save all";
                }
                if (m.equals("tick") || m.equals("func_73156_b")) {
                    return "unload tick";
                }
                return null;
            default:
                return null;
        }
    }
}
