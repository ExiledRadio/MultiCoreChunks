/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.otg;

import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

import com.pg85.otg.generator.biome.ArraysCache;

import com.exiledradio.multicore.Log;

/**
 * Open Terrain Generator 1.12.2 (audited at v9.7 / "1.12.2-v9.5-R2", source commit c96b563 on PG85's 1.12-OTG+
 * branch). Worker-side pieces: {@link OtgPipeline}; this class holds the module switch and OTG's array caches.
 *
 * <p>OTG's {@code ArraysCacheManager} lends out 4 shared caches under a lock and returns null when all are taken, so
 * on worker threads (and inline shaping) each thread gets caches of its own; the server thread keeps OTG's pool.
 */
public final class OtgCompat {

    public static final String MODID = "openterraingenerator";
    static volatile boolean disabled;

    private static final ThreadLocal<ArrayDeque<ArraysCache>> FREE = ThreadLocal.withInitial(ArrayDeque::new);
    private static final Set<ArraysCache> OURS = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    private static Method release;

    private OtgCompat() {
    }

    public static void register() {
        try {
            OtgPipeline.init();
            release = ArraysCache.class.getDeclaredMethod("release");
            release.setAccessible(true);
            com.exiledradio.multicore.terrain.ShapingHooks.worldBiome = OtgPipeline::workerBiome;
            Log.LOGGER.info("Multi-Core: Open Terrain Generator compat registered");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            disable("its classes changed?", e);
        }
    }

    static void disable(String why, Throwable t) {
        disabled = true;
        Log.LOGGER.warn("Multi-Core: Open Terrain Generator compat off ({})", why, t);
    }

    /** True on threads that must not use OTG's shared cache pool. */
    public static boolean ownCaches() {
        return !disabled && (OtgPipeline.CURRENT.get() != null || Thread.currentThread().getName().startsWith("Multi-Core Worker"));
    }

    public static ArraysCache takeCache() {
        ArraysCache c = FREE.get().poll();
        if (c == null) {
            c = new ArraysCache();
            OURS.add(c);
        }
        return c;
    }

    /** @return true if the cache was one of ours (and is now free again) */
    public static boolean releaseCache(ArraysCache c) {
        if (c == null || !OURS.contains(c)) {
            return false;
        }
        try {
            release.invoke(c);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        FREE.get().push(c);
        return true;
    }
}
