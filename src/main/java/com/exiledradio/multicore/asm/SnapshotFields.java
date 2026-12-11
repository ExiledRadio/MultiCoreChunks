/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.asm;

import java.util.ArrayList;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraftforge.common.util.BlockSnapshot;

/**
 * Forge's block snapshot capture ({@code World.captureBlockSnapshots}, {@code World.capturedBlockSnapshots}) is one
 * flag and one list per world, for one thread. Every read and write of them goes through here ({@link
 * SnapshotTransformer}): the server's own thread (and any thread of a client world) uses the world's fields; any other
 * thread working on a server world (the worldgen thread, a population worker) gets a flag and a list of its own.
 *
 * <p>Without this, a generator that saves the flag, sets it and restores it (Wild Update's and Tricky Trials' QuietGen,
 * around a structure) on the worldgen thread while the server does the same left the flag set for good: from then on
 * every block the server set was captured instead of notifying its neighbors and players (kelp stopped breaking, the
 * list grew without end).
 */
public final class SnapshotFields {

    private static final class State {
        boolean capture;
        ArrayList<BlockSnapshot> list = new ArrayList<>();
    }

    private static final ThreadLocal<Map<World, State>> OWN = ThreadLocal.withInitial(WeakHashMap::new);

    private SnapshotFields() {
    }

    private static boolean shared(World world) {
        if (world.isRemote) {
            return true;
        }
        MinecraftServer server = world.getMinecraftServer();
        return server == null || server.isCallingFromMinecraftThread();
    }

    private static State own(World world) {
        return OWN.get().computeIfAbsent(world, w -> new State());
    }

    public static boolean capture(World world) {
        return shared(world) ? world.captureBlockSnapshots : own(world).capture;
    }

    public static void setCapture(World world, boolean value) {
        if (shared(world)) {
            world.captureBlockSnapshots = value;
        } else {
            State s = own(world);
            s.capture = value;
            if (!value && s.list.size() > 4096) {
                // A capture nobody emptied: not kept for the life of the thread.
                s.list.clear();
            }
        }
    }

    public static ArrayList<BlockSnapshot> captured(World world) {
        return shared(world) ? world.capturedBlockSnapshots : own(world).list;
    }

    public static void setCaptured(World world, ArrayList<BlockSnapshot> value) {
        if (shared(world)) {
            world.capturedBlockSnapshots = value;
        } else {
            own(world).list = value;
        }
    }
}
