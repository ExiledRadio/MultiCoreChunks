/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.uab;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.api.Job;
import com.exiledradio.multicore.api.MultiCoreAPI;
import com.exiledradio.multicore.api.TerrainCarverAdapter;

import net.minecraft.world.World;
import net.minecraft.world.gen.MapGenBase;

/**
 * Update Aquatic Backport (audited at 1.3.1; the bundled registry limits the declarations to that version).
 *
 * <ul>
 * <li>{@code ocean.UnderwaterCarvers} wraps the world's ravine generator and carves 1.13's underwater caves and
 * canyons into the primer. Pure apart from the wrapped carver's state, one biome lookup at the chunk's corner
 * (answered from the chunk's grid), {@code OceanKind} (synchronized noise) and the note below. Adapter: a new
 * UnderwaterCarvers around a worker copy of the wrapped carver.</li>
 * <li>{@code ocean.OceanTerrain.noteFlowing} records carved water next to air in a world-level LRU map. It is
 * synchronized, but recording it from workers ahead of time would change the map's order (and what it evicts), so
 * on a worker the call is held and made at install time ({@code OceanTerrainMixin}).</li>
 * <li>Biomes {@code ocean.BiomeAquaticOcean}, {@code ocean.BiomeFrozenOcean}: surfaces write only the primer;
 * the frozen ocean's noise is set up under a lock. Declared SAFE in the bundled registry.</li>
 * </ul>
 */
public final class UpdateAquaticCompat {

    public static final String MODID = "updateaquaticbackport";
    private static final String CARVERS = "com.exiledradio.updateaquaticbackport.ocean.UnderwaterCarvers";
    private static final String TERRAIN = "com.exiledradio.updateaquaticbackport.ocean.OceanTerrain";

    private static MethodHandle noteFlowing;

    private UpdateAquaticCompat() {
    }

    public static void register() {
        try {
            Class<?> carvers = Class.forName(CARVERS, false, UpdateAquaticCompat.class.getClassLoader());
            Field wrapped = carvers.getDeclaredField("wrapped");
            wrapped.setAccessible(true);
            Constructor<?> ctor = carvers.getDeclaredConstructor(MapGenBase.class);
            ctor.setAccessible(true);
            Class<?> terrain = Class.forName(TERRAIN, false, UpdateAquaticCompat.class.getClassLoader());
            noteFlowing = MethodHandles.publicLookup().findStatic(terrain, "noteFlowing",
                    MethodType.methodType(void.class, World.class, int.class, int.class, int[].class, int.class));
            MultiCoreAPI.registerAdapter(CARVERS, Job.TERRAIN, (TerrainCarverAdapter) real -> {
                try {
                    MapGenBase inner = TerrainCarverAdapter.copyCarver((MapGenBase) wrapped.get(real));
                    return inner == null ? null : (MapGenBase) ctor.newInstance(inner);
                } catch (ReflectiveOperationException e) {
                    Log.LOGGER.warn("Multi-Core: could not copy Update Aquatic's carver", e);
                    return null;
                }
            });
            Log.LOGGER.info("Multi-Core: Update Aquatic Backport compat registered");
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.LOGGER.warn("Multi-Core: Update Aquatic Backport compat not registered (its classes changed?)", e);
        }
    }

    /** Install-time replay of a held note (server thread). */
    public static void noteFlowing(World world, int chunkX, int chunkZ, int[] positions, int count) {
        try {
            noteFlowing.invokeExact(world, chunkX, chunkZ, positions, count);
        } catch (Throwable t) {
            throw new IllegalStateException("Update Aquatic's noteFlowing failed", t);
        }
    }
}
