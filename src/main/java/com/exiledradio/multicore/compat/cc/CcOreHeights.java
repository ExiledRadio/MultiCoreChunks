/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.cc;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;

import com.exiledradio.multicore.Log;
import net.minecraft.world.World;

/**
 * Caves &amp; Cliffs Backport's modded ore heights (ores.OreHeights) run each ore-placing world generator a second
 * time, keep only that run's ores, and cancel every entity that joins the world meanwhile (EntityJoinWorldEvent).
 * A guarded population holds spawned entities and adds them at commit, after that run has ended, so the cancel never
 * sees them: Ice and Fire's second run left dragons asleep in solid stone, the den around them dropped (Dregora).
 * {@link #secondRun} lets the guard drop such an entity when it is spawned, as C&amp;C would. Read on the thread that
 * runs the generators (C&amp;C sets its state there).
 */
public final class CcOreHeights {

    private static MethodHandle method;
    private static MethodHandle pass;
    private static MethodHandle active;
    private static boolean looked;

    private CcOreHeights() {
    }

    /** Whether C&amp;C's second ore run is going on in this world (its entities are not to be added). */
    public static boolean secondRun(World world) {
        if (!looked) {
            look();
        }
        if (method != null) {
            try {
                return (boolean) method.invokeExact(world);
            } catch (Throwable t) {
                method = null;
                return false;
            }
        }
        if (pass == null) {
            return false;
        }
        try {
            return (int) pass.invokeExact() == 2 && (World) active.invokeExact() == world;
        } catch (Throwable t) {
            pass = null;
            return false;
        }
    }

    private static synchronized void look() {
        if (looked) {
            return;
        }
        try {
            Class<?> c = Class.forName("com.exiledradio.cavesandcliffsbackport.ores.OreHeights", false,
                    CcOreHeights.class.getClassLoader());
            try {
                // C&C 1.1.8+: per-thread run state, asked through its own method.
                MethodHandle m = MethodHandles.publicLookup().findStatic(c, "secondRun",
                        java.lang.invoke.MethodType.methodType(boolean.class, World.class));
                method = m;
                Log.LOGGER.info("Multi-Core: Caves & Cliffs modded ore heights seen: entities from its second ore run are dropped under the guard too");
                return;
            } catch (NoSuchMethodException e) {
                // Older C&C: read its static run state.
            }
            Field p = c.getDeclaredField("pass");
            Field a = c.getDeclaredField("active");
            p.setAccessible(true);
            a.setAccessible(true);
            MethodHandles.Lookup l = MethodHandles.lookup();
            MethodHandle ph = l.unreflectGetter(p).asType(java.lang.invoke.MethodType.methodType(int.class));
            MethodHandle ah = l.unreflectGetter(a).asType(java.lang.invoke.MethodType.methodType(World.class));
            active = ah;
            pass = ph;
            Log.LOGGER.info("Multi-Core: Caves & Cliffs modded ore heights seen: entities from its second ore run are dropped under the guard too");
        } catch (ClassNotFoundException e) {
            // C&C absent or too old: nothing to do.
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.LOGGER.warn("Multi-Core: Caves & Cliffs ore heights not readable ({}); its second-run entities may be kept", e.toString());
        } finally {
            looked = true;
        }
    }
}
