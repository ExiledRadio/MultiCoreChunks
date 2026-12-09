/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.reccomplex;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.compat.reccomplex.RcFieldCells;
import com.exiledradio.multicore.compat.reccomplex.RcValueCache;

import ivorius.ivtoolkit.random.BlurredValueField;

import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;

/** population.rcValueCache: see {@link RcValueCache}. IvToolkit 1.3.3 (Recurrent Complex's library). */
@Mixin(targets = "ivorius.ivtoolkit.random.BlurredValueField", remap = false)
public abstract class BlurredValueFieldMixin {

    @Unique
    private Long2DoubleOpenHashMap multicore$values;

    @Unique
    private long multicore$key = Long.MIN_VALUE;

    /** population.rcFieldCells: see {@link RcFieldCells}; built on the first miss after a change. */
    @Unique
    private RcFieldCells.State multicore$cells;

    @Unique
    private final boolean[] multicore$ok = new boolean[1];

    /** Compare mode: the cell's answer, checked against IvToolkit's at RETURN. */
    @Unique
    private double multicore$cellValue;

    @Unique
    private boolean multicore$cellSet;

    @Inject(method = "getValue([I)D", at = @At("HEAD"), cancellable = true)
    private void multicore$cached(int[] position, CallbackInfoReturnable<Double> cir) {
        multicore$key = Long.MIN_VALUE;
        if (!RcValueCache.usable()) {
            return;
        }
        long key = RcValueCache.key(position);
        if (key == Long.MIN_VALUE) {
            RcValueCache.uncached();
            return;
        }
        if (multicore$values != null) {
            double v = multicore$values.get(key);
            if (!Double.isNaN(v) || multicore$values.containsKey(key)) {
                RcValueCache.hit();
                if (!RcValueCache.verify) {
                    cir.setReturnValue(v);
                    return;
                }
                // Compare mode: compute it again below and check at RETURN.
            } else {
                RcValueCache.miss();
            }
        } else {
            RcValueCache.miss();
        }
        multicore$key = key;
        if (RcFieldCells.enabled) {
            if (multicore$cells == null) {
                multicore$cells = RcFieldCells.state((BlurredValueField) (Object) this, position.length);
            }
            double v = RcFieldCells.value((BlurredValueField) (Object) this, multicore$cells, position, multicore$ok);
            if (multicore$ok[0]) {
                if (RcFieldCells.verify) {
                    multicore$cellValue = v;
                    multicore$cellSet = true;
                    return;
                }
                multicore$key = Long.MIN_VALUE;
                if (multicore$values == null) {
                    multicore$values = RcValueCache.newMap();
                }
                if (!multicore$values.containsKey(key) && multicore$values.size() < RcValueCache.MAX_ENTRIES) {
                    multicore$values.put(key, v);
                }
                cir.setReturnValue(v);
            }
        }
    }

    @Inject(method = "getValue([I)D", at = @At("RETURN"))
    private void multicore$keep(int[] position, CallbackInfoReturnable<Double> cir) {
        long key = multicore$key;
        if (key == Long.MIN_VALUE) {
            return;
        }
        multicore$key = Long.MIN_VALUE;
        double fresh = cir.getReturnValueD();
        if (multicore$cellSet) {
            multicore$cellSet = false;
            RcFieldCells.checked();
            if (Double.doubleToRawLongBits(multicore$cellValue) != Double.doubleToRawLongBits(fresh)) {
                RcFieldCells.mismatch(multicore$cellValue, fresh);
            }
        }
        if (multicore$values == null) {
            multicore$values = RcValueCache.newMap();
        } else if (multicore$values.containsKey(key)) {
            double cached = multicore$values.get(key);
            if (Double.doubleToRawLongBits(cached) != Double.doubleToRawLongBits(fresh)) {
                RcValueCache.mismatch(cached, fresh);
            }
            return;
        }
        if (multicore$values.size() < RcValueCache.MAX_ENTRIES) {
            multicore$values.put(key, fresh);
        }
    }

    @Inject(method = "addValue(Livorius/ivtoolkit/random/BlurredValueField$Value;)Z", at = @At("HEAD"))
    private void multicore$changed(CallbackInfoReturnable<Boolean> cir) {
        multicore$values = null;
        multicore$cells = null;
    }

    @Inject(method = "readFromNBT", at = @At("HEAD"))
    private void multicore$read(CallbackInfo ci) {
        multicore$values = null;
        multicore$cells = null;
    }
}
