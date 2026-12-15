/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat;

import net.minecraft.server.MinecraftServer;
import net.minecraftforge.fml.common.FMLCommonHandler;

/**
 * For other mods' handlers that keep plain collections "server thread only": with the worldgen thread, the chunk load,
 * chunk data and population events that fill them fire on another thread while the server ticks. Such a call is
 * scheduled to run on the server thread at the start of its next tick instead (MinecraftServer's task queue).
 */
public final class OffThread {

    private OffThread() {
    }

    /** @return true if the call was scheduled for the server thread, so the caller must not run it now */
    public static boolean later(Runnable call) {
        MinecraftServer server = FMLCommonHandler.instance().getMinecraftServerInstance();
        if (server == null || server.isCallingFromMinecraftThread()) {
            return false;
        }
        server.addScheduledTask(call);
        return true;
    }
}
