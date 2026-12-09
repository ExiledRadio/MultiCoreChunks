/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.api;

import net.minecraft.world.World;

/**
 * Adapter for a ReplaceBiomeBlocks listener class declared {@link Safety#SAFE_WITH_ADAPTER} for {@link Job#TERRAIN}:
 * the listener is safe on terrain workers for a given world only when this says so (for example, only where the mod
 * has nothing configured to generate). Checked on the server thread when a world's pipeline starts.
 */
@FunctionalInterface
public interface TerrainListenerCondition {

    boolean safeFor(World world);
}
