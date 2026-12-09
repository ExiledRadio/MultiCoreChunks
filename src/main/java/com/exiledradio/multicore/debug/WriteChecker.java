/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.debug;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import com.exiledradio.multicore.MultiCore;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;

/**
 * Debug mode (debug.writeChecker): logs any server-world write or chunk request made from a thread other than the
 * server thread. The first time each (operation, caller) pair is seen it logs the stack; after that it counts.
 * This is how mods that touch the world from their own threads are found, Multi-Core's workers included.
 */
public final class WriteChecker {

    private static final StackWalker WALKER = StackWalker.getInstance();
    private static final Map<String, AtomicLong> SEEN = new ConcurrentHashMap<>();
    private static final AtomicLong TOTAL = new AtomicLong();

    private WriteChecker() {
    }

    /** Called at the head of each checked method. */
    public static void check(World world, String operation) {
        if (world.isRemote) {
            return;
        }
        MinecraftServer server = world.getMinecraftServer();
        if (server == null || server.isCallingFromMinecraftThread()) {
            return;
        }
        report(operation);
    }

    public static void checkServer(MinecraftServer server, String operation) {
        if (server != null && !server.isCallingFromMinecraftThread()) {
            report(operation);
        }
    }

    private static void report(String operation) {
        TOTAL.incrementAndGet();
        String caller = caller();
        // Thread name without its number, so a pool's threads share one entry.
        String thread = Thread.currentThread().getName().replaceAll("[ #-]*\\d+$", "");
        String key = operation + " from " + caller + " on " + thread;
        AtomicLong count = SEEN.computeIfAbsent(key, k -> new AtomicLong());
        if (count.getAndIncrement() == 0) {
            MultiCore.LOGGER.warn("[WriteChecker] {} off the server thread", key, new Throwable("stack"));
        }
    }

    /**
     * The code that asked: the first frame past the checked classes themselves (World, ChunkProviderServer) and
     * Multi-Core's checker. Vanilla callers count (1.12's own beacon color update reads chunks from the HTTP
     * downloader pool).
     */
    private static String caller() {
        Optional<String> f = WALKER.walk(s -> s
                .map(fr -> fr.getClassName() + "." + fr.getMethodName())
                .filter(n -> !n.startsWith("net.minecraft.world.World.") && !n.startsWith("net.minecraft.world.WorldServer.")
                        && !n.startsWith("net.minecraft.world.gen.ChunkProviderServer.")
                        && !n.startsWith("com.exiledradio.multicore.debug."))
                .findFirst());
        return f.orElse("unknown");
    }

    public static long total() {
        return TOTAL.get();
    }

    public static Map<String, AtomicLong> seen() {
        return SEEN;
    }
}
