/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.genahead;

import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.mixin.genahead.PlayerChunkMapUpcomingAccessor;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.DimensionManager;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BiConsumer;

/**
 * chunks.announceUpcoming (P8.1, 0 = off): at the end of each server tick, per world, the first N chunks the player
 * chunk map will generate (its waiting list, in its order: not loaded, not on disk, a player that makes it
 * generate) are handed to the listeners ({@code MultiCoreAPI.onUpcoming}), oldest first. Caves &amp; Cliffs' terrain
 * decorates them on its own thread in that order. Nothing is generated or loaded here.
 */
public final class Upcoming {

    private static final List<BiConsumer<WorldServer, long[]>> LISTENERS = new CopyOnWriteArrayList<>();
    private static long announced;

    private Upcoming() {
    }

    public static void addListener(BiConsumer<WorldServer, long[]> listener) {
        LISTENERS.add(listener);
    }

    /** Server thread: hands the chunks (ChunkPos.asLong, in generation order) to every listener. */
    public static void announce(WorldServer world, long[] keys) {
        if (keys.length == 0) {
            return;
        }
        announced += keys.length;
        for (BiConsumer<WorldServer, long[]> l : LISTENERS) {
            l.accept(world, keys);
        }
    }

    /** ServerTickEvent END. */
    public static void tickEnd() {
        int n = MultiCoreConfig.announceUpcoming;
        if (n <= 0 || LISTENERS.isEmpty()) {
            return;
        }
        for (WorldServer w : DimensionManager.getWorlds()) {
            List<PlayerChunkMapEntry> waiting = ((PlayerChunkMapUpcomingAccessor) w.getPlayerChunkMap())
                    .multicore$entriesWithoutChunks();
            if (waiting.isEmpty()) {
                continue;
            }
            ChunkProviderServer provider = w.getChunkProvider();
            long[] keys = new long[n];
            int k = 0;
            for (PlayerChunkMapEntry e : waiting) {
                if (k == n) {
                    break;
                }
                ChunkPos p = e.getPos();
                // Vanilla's rule for generating (PlayerChunkMap.CAN_GENERATE_CHUNKS): spectators too, by default.
                if (e.getChunk() != null || provider.isChunkGeneratedAt(p.x, p.z) || !e.hasPlayerMatching(pl -> pl != null
                        && (!pl.isSpectator() || w.getGameRules().getBoolean("spectatorsGenerateChunks")))) {
                    continue;
                }
                keys[k++] = ChunkPos.asLong(p.x, p.z);
            }
            if (k > 0) {
                announce(w, java.util.Arrays.copyOf(keys, k));
            }
        }
    }

    public static String stats() {
        return "upcoming announced " + announced + ", listeners " + LISTENERS.size();
    }
}
