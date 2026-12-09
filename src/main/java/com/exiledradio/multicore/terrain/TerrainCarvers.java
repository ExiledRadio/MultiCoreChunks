/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.terrain;

import javax.annotation.Nullable;

import com.exiledradio.multicore.api.Job;
import com.exiledradio.multicore.api.Safety;
import com.exiledradio.multicore.api.TerrainCarverAdapter;
import com.exiledradio.multicore.registry.SafetyRegistry;

import net.minecraft.world.gen.MapGenBase;
import net.minecraft.world.gen.MapGenCaves;
import net.minecraft.world.gen.MapGenCavesHell;
import net.minecraft.world.gen.MapGenRavine;

/** Worker copies of carvers: vanilla's by construction, modded ones through their registered adapter. */
public final class TerrainCarvers {

    private TerrainCarvers() {
    }

    @Nullable
    public static MapGenBase copy(MapGenBase real) {
        if (real == null) {
            return null;
        }
        Class<?> c = real.getClass();
        if (c == MapGenCaves.class) {
            return new MapGenCaves();
        }
        if (c == MapGenRavine.class) {
            return new MapGenRavine();
        }
        if (c == MapGenCavesHell.class) {
            return new MapGenCavesHell();
        }
        if (SafetyRegistry.INSTANCE.safety(c, Job.TERRAIN) == Safety.SAFE_WITH_ADAPTER) {
            Object adapter = SafetyRegistry.INSTANCE.adapter(c, Job.TERRAIN);
            if (adapter instanceof TerrainCarverAdapter) {
                return ((TerrainCarverAdapter) adapter).copy(real);
            }
        }
        return null;
    }

    /** What the copy of {@code real} would be made of, for the log: its class chain, or null if it can't be copied. */
    static String describe(MapGenBase real) {
        return real == null ? "null" : real.getClass().getName();
    }
}
