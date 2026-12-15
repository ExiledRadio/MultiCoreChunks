/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.familythreads;

import java.util.Collections;
import java.util.Map;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import net.minecraft.nbt.NBTTagCompound;

/**
 * Wild Update Backport 1.4.1 and older: DeepDarkPending's waiting map is a plain LinkedHashMap that population fills
 * and works through while the world tick copies its keys; from the worldgen thread that crashed the server
 * (ArrayIndexOutOfBoundsException in LinkedHashMap.keysToArray, 8-hour soak). The map becomes a synchronized one (same
 * order, each call locked, the tick's key copy too), and its save walks it holding that lock. 1.4.2 locks the map itself
 * and is left alone.
 */
@SuppressWarnings({"rawtypes", "unchecked"})
@Mixin(targets = "com.exiledradio.wildupdatebackport.deepdark.DeepDarkPending", remap = false)
public abstract class DeepDarkPendingMixin {

    private static final ThreadLocal<Boolean> MULTICORE$SAVING = new ThreadLocal<>();

    @Shadow
    @Final
    @Mutable
    private Map entries;

    @Shadow
    public abstract NBTTagCompound func_189551_b(NBTTagCompound tag);

    @Inject(method = "<init>", at = @At("RETURN"))
    private void multicore$lockedMap(String name, CallbackInfo ci) {
        this.entries = Collections.synchronizedMap(this.entries);
    }

    @Inject(method = "func_189551_b", at = @At("HEAD"), cancellable = true)
    private void multicore$saveLocked(NBTTagCompound tag, CallbackInfoReturnable<NBTTagCompound> cir) {
        if (MULTICORE$SAVING.get() != null) {
            return;
        }
        synchronized (this.entries) {
            MULTICORE$SAVING.set(Boolean.TRUE);
            try {
                cir.setReturnValue(func_189551_b(tag));
            } finally {
                MULTICORE$SAVING.remove();
            }
        }
    }
}
