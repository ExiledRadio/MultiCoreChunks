/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.chunkio;

import java.util.concurrent.ThreadPoolExecutor;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.MultiCoreConfig;

import net.minecraftforge.common.chunkio.ChunkIOExecutor;

/** Forge sizes its chunk IO pool at one thread per 50 players, at least one; this raises the floor. */
@Mixin(value = ChunkIOExecutor.class, remap = false)
public abstract class ChunkIOExecutorMixin {

    @Shadow @Final private static ThreadPoolExecutor pool;

    @Inject(method = "adjustPoolSize", at = @At("HEAD"), cancellable = true)
    private static void multicore$adjust(int players, CallbackInfo ci) {
        pool.setCorePoolSize(Math.max(MultiCoreConfig.resolvedIoThreads(), (int) Math.ceil(players / 50.0)));
        ci.cancel();
    }
}
