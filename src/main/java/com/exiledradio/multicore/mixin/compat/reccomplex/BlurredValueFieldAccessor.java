/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.reccomplex;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import ivorius.ivtoolkit.random.BlurredValueField;

/** The private parts of IvToolkit's {@code BlurredValueField} that population.rcFieldCells reads. */
@Mixin(targets = "ivorius.ivtoolkit.random.BlurredValueField", remap = false)
public interface BlurredValueFieldAccessor {

    @Accessor(value = "chunks", remap = false)
    BlurredValueField[] multicore$chunks();

    @Accessor(value = "values", remap = false)
    List<BlurredValueField.Value> multicore$values();

    @Accessor(value = "neighborP1", remap = false)
    int[] multicore$neighborP1();

    @Accessor(value = "neighborP2", remap = false)
    int[] multicore$neighborP2();
}
