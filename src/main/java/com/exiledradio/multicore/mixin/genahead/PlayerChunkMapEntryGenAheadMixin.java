/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.genahead;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.genahead.GenAhead;

import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.server.management.PlayerChunkMapEntry;

/** chunks.genAhead: counts chunks entering a player's view and whether they were generated already. */
@Mixin(PlayerChunkMapEntry.class)
public abstract class PlayerChunkMapEntryGenAheadMixin {

    @Inject(method = "<init>", at = @At("RETURN"))
    private void multicore$entered(PlayerChunkMap map, int x, int z, CallbackInfo ci) {
        GenAhead.entered(map.getWorldServer(), x, z);
    }
}
