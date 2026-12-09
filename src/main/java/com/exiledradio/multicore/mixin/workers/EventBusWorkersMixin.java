/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.exiledradio.multicore.population.GeneratorGuard;

import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.IEventListener;

/**
 * worldgen.parallel (P7 W2): a job's escape passing through an event is not an error (the job is undone and rerun):
 * the bus logs nothing for it (it logged ~140 lines per escape, which cost more than the work).
 */
@Mixin(value = EventBus.class, remap = false)
public abstract class EventBusWorkersMixin {

    @Inject(method = "handleException", at = @At("HEAD"), cancellable = true, remap = false)
    private void multicore$quietEscape(EventBus bus, Event event, IEventListener[] listeners, int index, Throwable throwable,
                                       CallbackInfo ci) {
        if (GeneratorGuard.isEscape(throwable)) {
            ci.cancel();
        }
    }
}
