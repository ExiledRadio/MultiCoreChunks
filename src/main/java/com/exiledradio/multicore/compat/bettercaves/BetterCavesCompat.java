/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.bettercaves;

import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.api.Job;
import com.exiledradio.multicore.api.MultiCoreAPI;
import com.exiledradio.multicore.api.TerrainCarverAdapter;
import com.exiledradio.multicore.mixin.terrain.MapGenBaseAccessor;
import com.exiledradio.multicore.terrain.ObjectCopies;

import net.minecraft.world.gen.MapGenBase;

/**
 * Better Caves (audited at 1.12.2-2.0.4, with NoiseThreader 1.1.1's mixins on its carvers and controllers, as in
 * Dregora).
 *
 * <p>{@code world.MapGenBetterCaves} sets itself up on its first chunk (per-dimension config, water region, cave and
 * cavern controllers), then per chunk: bedrock flattening and surface heights from the primer, the water region's
 * liquid blocks (its Random is reseeded per chunk), and the two controllers' carving. NoiseThreader replaces the
 * controllers' carving: noise sections on the common ForkJoin pool into per-controller arrays, then carving on the
 * calling thread; biome lookups there only run with flooded underground on (such worlds get no adapter). Carving asks
 * {@code World.getBiome} for blocks in the chunk, and NoiseThreader's column carving asks with chunk-local positions,
 * i.e. chunk (0,0) (both answered per thread by the OTG pipeline; anything else aborts and the caves are carved on the
 * server thread instead).
 *
 * <p>Adapter: a deep copy of the generator's per-call state (Better Caves and NoiseThreader objects, their lists,
 * arrays of any depth, Randoms, and the vanilla fallback carver); configuration, enum constants, the world and
 * Minecraft objects are shared. Only once the world's own generator has set itself up.
 */
public final class BetterCavesCompat {

    public static final String MODID = "bettercaves";
    static final String GENERATOR = "com.yungnickyoung.minecraft.bettercaves.world.MapGenBetterCaves";

    private BetterCavesCompat() {
    }

    public static void register() {
        MultiCoreAPI.registerAdapter(GENERATOR, Job.TERRAIN, (TerrainCarverAdapter) real -> {
            if (real == null || !real.getClass().getName().equals(GENERATOR)
                    || ((MapGenBaseAccessor) real).multicore$world() == null || floodedUnderground(real)) {
                return null;
            }
            return ObjectCopies.copyGraph(real, BetterCavesCompat::perCall);
        });
        Log.LOGGER.info("Multi-Core: Better Caves compat registered");
    }

    /**
     * With flooded underground on, the controllers ask World.getBiome from NoiseThreader's ForkJoin sections, off the
     * carving thread, where the worker's answers don't reach: such worlds keep their caves on the server thread.
     */
    private static boolean floodedUnderground(MapGenBase real) {
        try {
            for (String name : new String[] {"caveCarverController", "cavernCarverController"}) {
                java.lang.reflect.Field f = real.getClass().getDeclaredField(name);
                f.setAccessible(true);
                Object controller = f.get(real);
                if (controller == null) {
                    return true;
                }
                java.lang.reflect.Field flooded = controller.getClass().getDeclaredField("isFloodedUndergroundEnabled");
                flooded.setAccessible(true);
                if (flooded.getBoolean(controller)) {
                    return true;
                }
            }
            return false;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return true;
        }
    }

    /** What a worker copy must not share. */
    static boolean perCall(Object o) {
        if (o.getClass().isArray()) {
            // Innermost element type: NoiseThreader keeps boolean[][] and ColumnCarverHolder[][][][] per controller.
            Class<?> component = o.getClass().getComponentType();
            while (component.isArray()) {
                component = component.getComponentType();
            }
            return component.isPrimitive() || perCall(component) || component == Object.class;
        }
        return perCall(o.getClass()) || o instanceof Random || o instanceof AtomicLong || o instanceof MapGenBase
                || o instanceof java.util.ArrayList;
    }

    private static boolean perCall(Class<?> c) {
        String n = c.getName();
        return (n.startsWith("com.yungnickyoung.minecraft.bettercaves.") && !n.startsWith("com.yungnickyoung.minecraft.bettercaves.config."))
                || n.startsWith("noisethreader.util.") || n.startsWith("noisethreader.handlers.");
    }
}
