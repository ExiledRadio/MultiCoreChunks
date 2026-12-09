/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.otg;

import com.pg85.otg.forge.world.ForgeWorld;
import com.pg85.otg.generator.biome.BiomeGenerator;

/** What the ForgeWorld mixin asks: the shaping thread's own objects, when this thread is shaping for that world. */
public final class OtgWorkerView {

    private OtgWorkerView() {
    }

    public static boolean active(ForgeWorld world) {
        OtgPipeline.Worker w = OtgPipeline.CURRENT.get();
        return w != null && w.world == world;
    }

    public static BiomeGenerator biomes(ForgeWorld world) {
        OtgPipeline.Worker w = OtgPipeline.CURRENT.get();
        return w != null && w.world == world ? w.biomes : null;
    }

    public static double biomeBlocksNoise(int x, int z) {
        return OtgPipeline.CURRENT.get().provider.getBiomeBlocksNoiseValue(x, z);
    }
}
