/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.population.WorldgenBiomes;

import net.minecraft.init.Biomes;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeProvider;

/**
 * worldgen.threadBiomes: on the worldgen thread, a world answers with the thread's own copy of its biome provider,
 * also in World.getBiome (Forge's getBiomeForCoordsBody reads the provider field, not the getter).
 */
@Mixin(World.class)
public abstract class WorldgenThreadBiomesMixin {

    @Inject(method = "getBiomeProvider", at = @At("HEAD"), cancellable = true)
    private void multicore$threadBiomes(CallbackInfoReturnable<BiomeProvider> cir) {
        BiomeProvider p = WorldgenBiomes.forThread((World) (Object) this);
        if (p != null) {
            cir.setReturnValue(p);
        }
    }

    @Inject(method = "getBiomeForCoordsBody", at = @At("HEAD"), cancellable = true, remap = false)
    private void multicore$threadBiome(BlockPos pos, CallbackInfoReturnable<Biome> cir) {
        World w = (World) (Object) this;
        BiomeProvider p = WorldgenBiomes.forThread(w);
        if (p != null) {
            // Vanilla's body with the copy in place of the world's provider.
            cir.setReturnValue(w.isBlockLoaded(pos) ? w.getChunk(pos).getBiome(pos, p) : p.getBiome(pos, Biomes.PLAINS));
        }
    }
}
