/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.population.WorldgenThread;

import net.minecraft.server.management.PlayerChunkMap;

/** worldgen.thread: chunk updates held last tick (WorldgenThreadSendMixin) are marked dirty again before this tick's. */
@Mixin(PlayerChunkMap.class)
public abstract class WorldgenThreadSendMapMixin {

    @Inject(method = "tick", at = @At("HEAD"))
    private void multicore$redoHeldUpdates(CallbackInfo ci) {
        WorldgenThread.redoHeldUpdates((PlayerChunkMap) (Object) this);
    }
}
