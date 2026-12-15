/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.rcon;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.network.rcon.IServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;

import com.exiledradio.multicore.MultiCore;

/**
 * fixes.rconOnServerThread. 1.12 runs a command from the remote console on that connection's own thread. A backup
 * script's save-all then walks the chunks while the server ticks them: chunks fail to save, or the server stops with
 * a ConcurrentModificationException. This runs the command on the server thread, as later versions do, and the
 * connection waits for its answer.
 */
@Mixin(DedicatedServer.class)
public abstract class DedicatedServerMixin {

    @Inject(method = "handleRConCommand", at = @At("HEAD"), cancellable = true)
    private void multicore$onServerThread(String command, CallbackInfoReturnable<String> cir) {
        MinecraftServer server = (MinecraftServer) (Object) this;
        if (server.isCallingFromMinecraftThread() || !server.isServerRunning()) {
            return;
        }
        Future<String> answer = server.callFromMainThread(() -> ((IServer) server).handleRConCommand(command));
        while (true) {
            try {
                cir.setReturnValue(answer.get(1, TimeUnit.SECONDS));
                return;
            } catch (TimeoutException e) {
                if (!server.isServerRunning()) {
                    cir.setReturnValue(""); // the server stopped before it got to the command
                    return;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                cir.setReturnValue("");
                return;
            } catch (ExecutionException e) {
                MultiCore.LOGGER.error("Multi-Core: the remote console command {} failed", command, e.getCause());
                cir.setReturnValue("");
                return;
            }
        }
    }
}
