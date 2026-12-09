/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import java.util.Map;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.storage.MapStorage;
import net.minecraft.world.storage.WorldSavedData;

/** worldgen.thread (P8.3): whether a world-data key is loaded already. */
@Mixin(MapStorage.class)
public interface WorldgenThreadMapStorageMixin {

    @Accessor("loadedDataMap")
    Map<String, WorldSavedData> multicore$loaded();
}
