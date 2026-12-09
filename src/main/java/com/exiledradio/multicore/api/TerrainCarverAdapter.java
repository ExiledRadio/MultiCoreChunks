/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.api;

import javax.annotation.Nullable;

import net.minecraft.world.gen.MapGenBase;

/**
 * Adapter for a modded cave or ravine generator ({@link Job#TERRAIN}, {@link Safety#SAFE_WITH_ADAPTER}): carvers keep
 * per-call state (their Random and world), so each terrain worker needs its own instance that carves exactly like the
 * world's. Register with {@code MultiCoreAPI.registerAdapter(carverClassName, Job.TERRAIN, adapter)}.
 *
 * <p>A wrapper around another carver should copy the wrapped one with {@link #copyCarver(MapGenBase)}.
 */
public interface TerrainCarverAdapter {

    /** A new instance that carves exactly as {@code real} does, or null if this one can't be copied. */
    @Nullable
    MapGenBase copy(MapGenBase real);

    /** A worker copy of any carver Multi-Core knows how to copy, or null. */
    @Nullable
    static MapGenBase copyCarver(MapGenBase real) {
        return com.exiledradio.multicore.terrain.TerrainCarvers.copy(real);
    }
}
