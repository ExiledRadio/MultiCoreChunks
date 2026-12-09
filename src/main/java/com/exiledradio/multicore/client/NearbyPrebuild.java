/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.client;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.mixin.client.RenderGlobalAccessor;
import com.exiledradio.multicore.mixin.client.ViewFrustumInvoker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.ViewFrustum;
import net.minecraft.client.renderer.chunk.ChunkRenderDispatcher;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.Chunk;

import java.util.Set;

/**
 * client.prebuildNearby (radius in chunks, 0 off): each frame, before the render search's builds are queued, the
 * render chunks within the radius of the camera that need a build and that the search did not pick (off screen:
 * behind or below the camera) are queued too. 1.12 only builds what the frustum search reaches, so turning around
 * shows the chunks next to the player unbuilt until they are built; with these built ahead, a turn shows terrain.
 * The build queue is nearest first, so these never delay nearer visible ones much.
 */
public final class NearbyPrebuild {

    public static long queued;
    private static boolean logged;
    /** Null until checked: false when a mod that replaces chunk rendering is loaded (its own builder, not 1.12's). */
    private static Boolean usable;

    static boolean usable() {
        if (usable == null) {
            String other = null;
            for (String id : new String[] {"nothirium", "naughthirium", "celeritas", "vintagium", "embeddium"}) {
                if (net.minecraftforge.fml.common.Loader.isModLoaded(id)) {
                    other = id;
                }
            }
            usable = other == null;
            if (other != null) {
                Log.LOGGER.info("Multi-Core: client.prebuildNearby off: {} replaces chunk rendering", other);
            }
        }
        return usable;
    }

    private NearbyPrebuild() {
    }

    public static void run(RenderGlobal rg) {
        int r = MultiCoreConfig.prebuildNearby;
        if (r <= 0 || !usable()) {
            return;
        }
        RenderGlobalAccessor a = (RenderGlobalAccessor) rg;
        ViewFrustum vf = a.multicore$viewFrustum();
        ChunkRenderDispatcher dispatcher = a.multicore$renderDispatcher();
        WorldClient world = a.multicore$world();
        Entity cam = Minecraft.getMinecraft().getRenderViewEntity();
        if (vf == null || dispatcher == null || world == null || cam == null) {
            return;
        }
        Set<RenderChunk> searched = a.multicore$chunksToUpdate();
        int pcx = ((int) Math.floor(cam.posX)) >> 4;
        int pcz = ((int) Math.floor(cam.posZ)) >> 4;
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int cx = pcx - r; cx <= pcx + r; cx++) {
            for (int cz = pcz - r; cz <= pcz + r; cz++) {
                Chunk c = world.getChunkProvider().getLoadedChunk(cx, cz);
                if (c == null || c.isEmpty()) {
                    continue;
                }
                for (int sy = 0; sy < 16; sy++) {
                    pos.setPos(cx << 4, sy << 4, cz << 4);
                    RenderChunk rc = ((ViewFrustumInvoker) vf).multicore$getRenderChunk(pos);
                    if (rc == null || !rc.needsUpdate() || searched.contains(rc) || !rc.getPosition().equals(pos)) {
                        continue;
                    }
                    if (rc.needsImmediateUpdate() ? dispatcher.updateChunkNow(rc) : dispatcher.updateChunkLater(rc)) {
                        rc.clearNeedsUpdate();
                        queued++;
                    }
                }
            }
        }
        if (!logged && queued > 0) {
            logged = true;
            Log.LOGGER.info("Multi-Core: building render chunks within {} chunks of the camera off screen too (client.prebuildNearby)", r);
        }
    }
}
