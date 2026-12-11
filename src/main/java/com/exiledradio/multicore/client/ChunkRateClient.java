/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.client;

import java.util.Set;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.mixin.client.RenderGlobalAccessor;
import com.exiledradio.multicore.send.ChunkSendPacer;
import com.exiledradio.multicore.send.RateMessage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/**
 * Client half of chunks.sendPacing (client.chunkRateReport): every half second, tells the server how many new chunks
 * per tick this client takes in. As 1.20.2: the main thread's time per received chunk against a budget of
 * client.chunkRateBudgetMs per tick. Optionally (client.chunkRateBacklog, 0 = off, the default): while more than that
 * many render sections wait to be built, the rate halves (down to 1/16) and grows back by a quarter each half second
 * once they clear. Off by default: with OptiFine thousands of sections wait as a rule while flying, and at 2000 the
 * rate fell to a third of what flying needs. Also client.threadedNearBuilds.
 */
@SideOnly(Side.CLIENT)
public final class ChunkRateClient {

    private static long handleNs;
    private static int handled;
    private static double avgNs = 500_000;
    private static double factor = 1.0;
    private int ticks;
    private float lastSent = -1;
    private int sinceSent;
    private boolean backlogFailed;
    private static boolean threadedFailed;
    private static boolean threadedLogged;

    /** Main thread: one chunk packet handled in ns. */
    public static void chunkHandled(long ns) {
        handleNs += ns;
        handled++;
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent e) {
        if (e.phase != TickEvent.Phase.END) {
            return;
        }
        threadedNearBuilds();
        Minecraft mc = Minecraft.getMinecraft();
        if (!MultiCoreConfig.chunkRateReport || mc.world == null || mc.getConnection() == null || ChunkSendPacer.channel == null) {
            lastSent = -1;
            return;
        }
        if (++ticks % 10 != 0) {
            return;
        }
        if (handled > 0) {
            avgNs = avgNs * 0.7 + (handleNs / (double) handled) * 0.3;
            handleNs = 0;
            handled = 0;
        }
        int limit = MultiCoreConfig.chunkRateBacklog;
        if (limit > 0 && backlog(mc) > limit) {
            factor = Math.max(1.0 / 16, factor * 0.5);
        } else {
            factor = Math.min(1.0, factor * 1.25);
        }
        double base = Math.max(1.0, Math.min(64.0, MultiCoreConfig.chunkRateBudgetMs * 1_000_000.0 / Math.max(avgNs, 10_000)));
        float rate = (float) Math.max(0.25, base * factor);
        sinceSent += 10;
        if (lastSent < 0 || Math.abs(rate - lastSent) > lastSent * 0.1 || sinceSent >= 100) {
            ChunkSendPacer.channel.sendToServer(new RateMessage(rate));
            lastSent = rate;
            sinceSent = 0;
        }
    }

    /** Render sections waiting: dirty ones in view plus the builders' queue, or 0 when unknown. */
    private int backlog(Minecraft mc) {
        if (backlogFailed || mc.renderGlobal == null) {
            return 0;
        }
        try {
            RenderGlobalAccessor a = (RenderGlobalAccessor) mc.renderGlobal;
            Set<RenderChunk> toUpdate = a.multicore$chunksToUpdate();
            int queued = NeighborWait.queueSizeOf(a.multicore$renderDispatcher());
            return (toUpdate == null ? 0 : toUpdate.size()) + Math.max(0, queued);
        } catch (RuntimeException | LinkageError ex) {
            backlogFailed = true;
            Log.LOGGER.warn("Multi-Core: chunk rate without the render backlog ({})", ex.toString());
            return 0;
        }
    }

    /**
     * client.threadedNearBuilds: 1.12 builds a changed section within about 27 blocks of the camera on the main
     * thread, inside the frame (setupTerrain); 1.18 builds them on the builder threads ("Threaded" chunk builder).
     * Forge's alwaysSetupTerrainOffThread does that; sections the player changed (placing or breaking a block) are
     * still built at once in updateChunks, as 1.18's "Semi Blocking" does. Set every tick, so a Forge config reload
     * does not undo it.
     */
    private static void threadedNearBuilds() {
        if (!MultiCoreConfig.threadedNearBuilds || threadedFailed) {
            return;
        }
        try {
            net.minecraftforge.common.ForgeModContainer.alwaysSetupTerrainOffThread = true;
            if (!threadedLogged) {
                threadedLogged = true;
                Log.LOGGER.info("Multi-Core: nearby render sections are built on the builder threads (client.threadedNearBuilds)");
            }
        } catch (LinkageError ex) {
            threadedFailed = true;
            Log.LOGGER.warn("Multi-Core: client.threadedNearBuilds off ({})", ex.toString());
        }
    }
}
