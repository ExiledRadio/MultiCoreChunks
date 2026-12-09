/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.chunksave;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.chunksave.DeferredList;
import com.exiledradio.multicore.chunksave.DeferredSections;

import net.minecraft.nbt.NBTTagList;

/**
 * A list with a pending worker job waits for it at the start of every method that reads or changes it. The field is
 * set before the list is published (through the chunk loader's synchronized pending map) and cleared once the job is
 * done (volatile, so a reader that sees it cleared also sees the entries).
 */
@Mixin(NBTTagList.class)
public abstract class NBTTagListMixin implements DeferredList {

    @Unique
    private volatile DeferredSections multicore$pending;

    @Override
    public void multicore$pending(DeferredSections pending) {
        multicore$pending = pending;
    }

    @Inject(method = {"write", "appendTag", "set"}, at = @At("HEAD"))
    private void multicore$waitVoid(CallbackInfo ci) {
        DeferredSections p = multicore$pending;
        if (p != null) {
            p.ensure();
        }
    }

    @Inject(method = {"removeTag", "isEmpty", "getCompoundTagAt", "getIntAt", "getIntArrayAt", "getDoubleAt", "getFloatAt",
            "getStringTagAt", "get", "tagCount", "copy", "getTagType"}, at = @At("HEAD"))
    private void multicore$wait(CallbackInfoReturnable<?> cir) {
        DeferredSections p = multicore$pending;
        if (p != null) {
            p.ensure();
        }
    }

    @Inject(method = {"toString", "equals", "hashCode", "iterator"}, remap = false, at = @At("HEAD"), require = 0)
    private void multicore$waitObject(CallbackInfoReturnable<?> cir) {
        DeferredSections p = multicore$pending;
        if (p != null) {
            p.ensure();
        }
    }
}
