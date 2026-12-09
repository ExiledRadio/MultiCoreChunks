/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.dimstack;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.api.Job;
import com.exiledradio.multicore.api.MultiCoreAPI;
import com.exiledradio.multicore.api.TerrainListenerCondition;

import net.minecraft.world.World;

/**
 * Vertically Stacked Dimensions (modid dimstack, audited at 0.1.9).
 *
 * <p>Its {@code worldgen.TerrainGenHandler} listens to ReplaceBiomeBlocks for every world. For one chunk it looks up
 * the dimension's {@code PortalConfiguration} (a map read once the dimension exists), its {@code DebugInfo} (created on
 * the first chunk, then read), re-initializes if that never happened, runs the dimension's {@code TerrainGeneration}
 * and {@code DisabledBlockGen} settings if it has any, and marks the dimension generated. So on a terrain worker it is
 * safe exactly for dimensions with no terrain or block settings whose debug record is initialized and already marked
 * generated: then it only reads. In Dregora that is the overworld (only the Nether and dimension 3 are stacked).
 */
public final class DimstackCompat {

    public static final String MODID = "dimstack";
    private static final String HANDLER = "cd4017be.dimstack.worldgen.TerrainGenHandler";

    private DimstackCompat() {
    }

    public static void register() {
        try {
            ClassLoader cl = DimstackCompat.class.getClassLoader();
            Class<?> portals = Class.forName("cd4017be.dimstack.core.PortalConfiguration", false, cl);
            Method get = portals.getMethod("get", int.class);
            Method settings = portals.getMethod("getSettings", Class.class, boolean.class);
            Class<?> terrain = Class.forName("cd4017be.dimstack.api.TerrainGeneration", false, cl);
            Class<?> disabled = Class.forName("cd4017be.dimstack.api.DisabledBlockGen", false, cl);
            Class<?> debug = Class.forName("cd4017be.dimstack.util.DebugInfo", false, cl);
            Field initialized = debug.getDeclaredField("initialized");
            initialized.setAccessible(true);
            Field generated = debug.getDeclaredField("chunksGenerated");
            generated.setAccessible(true);
            MultiCoreAPI.registerAdapter(HANDLER, Job.TERRAIN, (TerrainListenerCondition) world -> {
                try {
                    Object dim = get.invoke(null, world.provider.getDimension());
                    if (settings.invoke(dim, terrain, false) != null || settings.invoke(dim, disabled, false) != null) {
                        return false;
                    }
                    Object info = settings.invoke(dim, debug, false);
                    return info != null && initialized.getBoolean(info) && generated.getBoolean(info);
                } catch (ReflectiveOperationException e) {
                    Log.LOGGER.warn("Multi-Core: dimstack check failed", e);
                    return false;
                }
            });
            Log.LOGGER.info("Multi-Core: Vertically Stacked Dimensions compat registered");
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.LOGGER.warn("Multi-Core: Vertically Stacked Dimensions compat not registered (its classes changed?)", e);
        }
    }
}
