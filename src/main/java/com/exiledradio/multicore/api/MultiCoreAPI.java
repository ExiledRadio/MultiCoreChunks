/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.api;

import java.util.concurrent.Executor;

import com.exiledradio.multicore.pool.WorkerPool;
import com.exiledradio.multicore.registry.SafetyRegistry;

/**
 * Public API. Safe to call from any thread, at any time after Multi-Core's construction.
 *
 * <p>Declaring thread safety, three ways (all per exact class and per job):
 * <ul>
 * <li>{@link ThreadSafe} on the class;</li>
 * <li>{@link #declare(String, Job, Safety)} from your mod (by class name, so nothing is loaded early);</li>
 * <li>without a compile dependency, an IMC message to modid {@code multicore}, key {@code declare}, string value
 * {@code "<class name>|<JOB>|<SAFETY>"}, e.g. {@code "com.example.MyGenerator|TERRAIN|SAFE"}.</li>
 * </ul>
 * Resolution: the user's override file {@code config/multicore-registry.json}, then the mod's own declaration
 * (annotation, API or IMC), then Multi-Core's bundled registry, else {@link Safety#UNKNOWN} (server thread).
 */
public final class MultiCoreAPI {

    private MultiCoreAPI() {
    }

    /** Declares how {@code className} may run for {@code job}. */
    public static void declare(String className, Job job, Safety safety) {
        SafetyRegistry.INSTANCE.declare(className, job, safety, "api");
    }

    public static void declare(Class<?> type, Job job, Safety safety) {
        declare(type.getName(), job, safety);
    }

    /** What Multi-Core will do with {@code type} for {@code job}. */
    public static Safety safety(Class<?> type, Job job) {
        return SafetyRegistry.INSTANCE.safety(type, job);
    }

    /**
     * Registers the adapter a compat module provides for a class marked {@link Safety#SAFE_WITH_ADAPTER}. The
     * adapter's type is defined by the job that uses it (for example a per-thread generator factory for TERRAIN).
     */
    public static void registerAdapter(String className, Job job, Object adapter) {
        SafetyRegistry.INSTANCE.registerAdapter(className, job, adapter);
    }

    /** The shared worker pool. Mods with their own worker threads should use it rather than start more. */
    public static Executor pool() {
        return WorkerPool.get();
    }

    /** Number of worker threads in {@link #pool()}. */
    /**
     * worldgen.stages: whether the chunk is settled (it and its -x, -z, -x-z neighbors populated, so no 1.12 population
     * writes into it any more). Server thread; true from other threads and when worldgen.stages is off.
     */
    public static boolean isSettled(net.minecraft.world.World world, int cx, int cz) {
        return !com.exiledradio.multicore.MultiCoreConfig.stages
                || com.exiledradio.multicore.stages.Stages.isSettled(world, cx, cz);
    }

    /** worldgen.stages: called on the server thread each time a chunk settles. */
    public static void onSettle(java.util.function.BiConsumer<net.minecraft.world.WorldServer, net.minecraft.util.math.ChunkPos> listener) {
        com.exiledradio.multicore.stages.Stages.addListener(listener);
    }

    /**
     * chunks.announceUpcoming: called on the server thread with the chunks (ChunkPos.asLong) the server will generate
     * next in a world, in that order (each tick's end; the bench's pregen too). Announced again until generated.
     */
    public static void onUpcoming(java.util.function.BiConsumer<net.minecraft.world.WorldServer, long[]> listener) {
        com.exiledradio.multicore.genahead.Upcoming.addListener(listener);
    }

    /** Server thread: announce chunks about to be generated, in order (see {@link #onUpcoming}). */
    public static void announceUpcoming(net.minecraft.world.WorldServer world, long[] keys) {
        com.exiledradio.multicore.genahead.Upcoming.announce(world, keys);
    }

    /** chunks.announceUpcoming: how many chunks ahead to announce (0 = off). */
    public static int upcomingCount() {
        return com.exiledradio.multicore.MultiCoreConfig.announceUpcoming;
    }

    public static int poolSize() {
        return WorkerPool.get().threads();
    }
}
