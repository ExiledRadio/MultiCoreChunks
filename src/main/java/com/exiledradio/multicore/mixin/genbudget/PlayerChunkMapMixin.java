/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.genbudget;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;

import net.minecraft.server.management.PlayerChunkMap;
import net.minecraft.server.management.PlayerChunkMapEntry;

/**
 * chunks.genBudgetMs: a token bucket on the chunks players wait for. Each tick adds the budget (up to one budget);
 * every chunk vanilla's loop provides (loaded, or generated and populated) spends what it took. With nothing left the
 * loop provides no chunk this tick, so one chunk that took 400 ms (a dungeon, a city part) is paid back over the next
 * ticks instead of every tick spending 50 ms more. The chunks come in the order vanilla's loop has them (nearest first).
 */
@Mixin(PlayerChunkMap.class)
public abstract class PlayerChunkMapMixin {

    @Unique
    private long multicore$credit;

    @Unique
    private long multicore$ticks;

    @Unique
    private long multicore$provided;

    @Unique
    private long multicore$deferredTicks;

    @Unique
    private long multicore$spent;

    @Unique
    private long multicore$worst;

    @Unique
    private boolean multicore$deniedThisTick;

    @Inject(method = "tick", at = @At("HEAD"))
    private void multicore$refill(CallbackInfo ci) {
        long budget = MultiCoreConfig.genBudgetMs * 1_000_000L;
        multicore$credit = Math.min(multicore$credit + budget, budget);
        multicore$deniedThisTick = false;
        if (++multicore$ticks % 600 == 0 && MultiCoreConfig.stats && multicore$provided > 0) {
            Log.LOGGER.info("chunks.genBudgetMs: last 600 ticks provided {} chunks in {} ms (worst {} ms), {} ticks deferred",
                    multicore$provided, multicore$spent / 1_000_000L, multicore$worst / 1_000_000L, multicore$deferredTicks);
            multicore$provided = 0;
            multicore$spent = 0;
            multicore$worst = 0;
            multicore$deferredTicks = 0;
        }
    }

    @Redirect(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/management/PlayerChunkMapEntry;providePlayerChunk(Z)Z"))
    private boolean multicore$budgeted(PlayerChunkMapEntry entry, boolean canGenerate) {
        if (multicore$credit <= 0) {
            if (!multicore$deniedThisTick) {
                multicore$deniedThisTick = true;
                multicore$deferredTicks++;
            }
            return false;
        }
        long t = System.nanoTime();
        boolean done = entry.providePlayerChunk(canGenerate);
        long spent = System.nanoTime() - t;
        multicore$credit -= spent;
        if (done) {
            multicore$provided++;
            multicore$spent += spent;
            multicore$worst = Math.max(multicore$worst, spent);
        }
        return done;
    }
}
