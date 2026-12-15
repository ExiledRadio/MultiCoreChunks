/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunksave;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * fixes.unloadUnwatchedChunks: 1.12 unloads a chunk only when it leaves a player's view, so one loaded outside every
 * view (1.12's light check on a view's edge chunks reads the blocks across the edge; mods that read blocks there) stays
 * loaded until the server stops. With the worldgen thread a view's edge chunks wait longer for their light, so each
 * flight left a trail of them (4 fast players: 5,000 extra chunks in 10 minutes, then out of memory). Every 30 s such
 * chunks are queued to unload, as later versions do: not one in a view, held by a Forge ticket, or in the spawn area
 * (vanilla's queueUnload keeps those), and a chunk read again before the unload stays loaded.
 */
public final class UnwatchedChunks {

    private static int ticks;
    private static long queued;

    private UnwatchedChunks() {
    }

    @SubscribeEvent
    public static void tick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || ++ticks % 600 != 0) {
            return;
        }
        for (WorldServer w : DimensionManager.getWorlds()) {
            ChunkProviderServer p = w.getChunkProvider();
            java.util.Set<ChunkPos> held = w.getPersistentChunks().keySet();
            List<Chunk> drop = null;
            for (Chunk c : p.getLoadedChunks()) {
                if (!c.unloadQueued && w.getPlayerChunkMap().getEntry(c.x, c.z) == null && !held.contains(c.getPos())) {
                    if (drop == null) {
                        drop = new ArrayList<>();
                    }
                    drop.add(c);
                }
            }
            if (drop != null) {
                for (Chunk c : drop) {
                    p.queueUnload(c);
                }
                queued += drop.size();
            }
        }
    }

    public static String stats() {
        return "unwatched chunks queued to unload " + queued;
    }
}
