/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.structures;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicLong;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;

import net.minecraft.world.gen.structure.MapGenStructure;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;

/**
 * structures.startCache: each generated chunk makes every structure kind ask "does a start sit in this chunk?" of
 * every chunk within 8 (289 chunks), so in explored land the same chunk is asked up to 289 times per kind. For the
 * kinds listed (whose answer depends only on the chunk, the seed and the biome source), a "no" is remembered per
 * kind and world. A "yes" is never remembered: vanilla adds the start to its own map, and the next ask stops there.
 */
public final class StartCache {

    public static final String DEFAULT_LIST = "com.exiledradio.,"
            + "com.yungnickyoung.minecraft.bettermineshafts.world.MapGenBetterMineshaft";

    /** Remembered "no" answers per kind before the set starts over (about 16 MB at most per kind). */
    public static final int MAX = 1 << 20;

    public static final AtomicLong HITS = new AtomicLong();
    public static final AtomicLong MISSES = new AtomicLong();
    public static final AtomicLong MISMATCHES = new AtomicLong();

    private static String[] prefixes;

    private StartCache() {
    }

    private static final MethodHandle CAN_SPAWN;

    static {
        MethodHandle h;
        try {
            Method m = ObfuscationReflectionHelper.findMethod(MapGenStructure.class, "func_75047_a", boolean.class,
                    int.class, int.class);
            h = MethodHandles.lookup().unreflect(m);
        } catch (RuntimeException | IllegalAccessException e) {
            throw new IllegalStateException("MapGenStructure.canSpawnStructureAtCoords not found", e);
        }
        CAN_SPAWN = h;
    }

    /** The structure's own answer (its canSpawnStructureAtCoords, protected). */
    public static boolean ask(MapGenStructure structure, int cx, int cz) {
        try {
            return (boolean) CAN_SPAWN.invokeExact(structure, cx, cz);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static boolean listed(MapGenStructure structure) {
        String[] p = prefixes;
        if (p == null) {
            p = MultiCoreConfig.structureStartKinds.split(",");
            for (int i = 0; i < p.length; i++) {
                p[i] = p[i].trim();
            }
            prefixes = p;
        }
        String name = structure.getClass().getName();
        for (String prefix : p) {
            if (prefix.equals("*") || (!prefix.isEmpty() && name.startsWith(prefix))) {
                return true;
            }
        }
        return false;
    }

    public static void mismatch(MapGenStructure structure, int cx, int cz) {
        if (MISMATCHES.incrementAndGet() <= 10) {
            Log.LOGGER.warn("Multi-Core structures.startCache mismatch: {} says a start is at chunk {},{} after saying no",
                    structure.getClass().getName(), cx, cz);
        }
    }

    public static String stats() {
        long h = HITS.get();
        long m = MISSES.get();
        return String.format("structureStartCache hits=%d asked=%d (%.0f%% hits) mismatched=%d%s", h, m,
                h + m == 0 ? 0.0 : 100.0 * h / (h + m), MISMATCHES.get(),
                MultiCoreConfig.verifyStructureStartCache ? " (verified)" : "");
    }
}
