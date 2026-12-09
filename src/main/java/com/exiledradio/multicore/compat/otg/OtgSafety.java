/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.otg;

import java.util.ArrayList;
import java.util.List;

import com.pg85.otg.forge.generator.OTGChunkGenerator;

import com.exiledradio.multicore.terrain.TerrainSafety;

import net.minecraft.world.WorldServer;

/** World-level checks for the OTG module: other mods' mixins on classes a worker runs, ReplaceBiomeBlocks listeners. */
final class OtgSafety {

    private static final String[] WORKER_CLASSES = {
        "com.pg85.otg.generator.ChunkProviderOTG",
        "com.pg85.otg.generator.GeneratingChunk",
        "com.pg85.otg.forge.generator.ForgeChunkBuffer",
        "com.pg85.otg.generator.biome.BiomeGenerator",
        "com.pg85.otg.generator.biome.LayeredBiomeGenerator",
        "com.pg85.otg.generator.biome.FromImageBiomeGenerator",
        "com.pg85.otg.generator.biome.NormalBiomeGenerator",
        "com.pg85.otg.generator.biome.ArraysCache",
        "com.pg85.otg.configuration.biome.BiomeGroupManager",
        "com.pg85.otg.generator.surface.SimpleSurfaceGenerator",
        "com.pg85.otg.generator.surface.MultipleLayersSurfaceGenerator",
        "com.pg85.otg.generator.surface.LayerChoice",
        "com.pg85.otg.generator.noise.NoiseGeneratorPerlinOctaves",
        "com.pg85.otg.generator.noise.NoiseGeneratorPerlinMesaBlocks",
        "com.pg85.otg.generator.biome.layers.Layer",
        "com.pg85.otg.generator.biome.layers.LayerBiome",
        "com.pg85.otg.generator.biome.layers.LayerBiomeBeforeGroups",
        "com.pg85.otg.generator.biome.layers.LayerBiomeBorder",
        "com.pg85.otg.generator.biome.layers.LayerBiomeGroups",
        "com.pg85.otg.generator.biome.layers.LayerBiomeInBiome",
        "com.pg85.otg.generator.biome.layers.LayerEmpty",
        "com.pg85.otg.generator.biome.layers.LayerFromImage",
        "com.pg85.otg.generator.biome.layers.LayerIce",
        "com.pg85.otg.generator.biome.layers.LayerLand",
        "com.pg85.otg.generator.biome.layers.LayerLandRandom",
        "com.pg85.otg.generator.biome.layers.LayerMix",
        "com.pg85.otg.generator.biome.layers.LayerMixWithRiver",
        "com.pg85.otg.generator.biome.layers.LayerRiver",
        "com.pg85.otg.generator.biome.layers.LayerRiverInit",
        "com.pg85.otg.generator.biome.layers.LayerSmooth",
        "com.pg85.otg.generator.biome.layers.LayerZoom",
        "com.pg85.otg.generator.biome.layers.LayerZoomFuzzy",
        "com.pg85.otg.generator.biome.layers.LayerZoomVoronoi",
    };

    private OtgSafety() {
    }

    private static final String[] CAVE_CLASSES = {
        "com.yungnickyoung.minecraft.bettercaves.world.MapGenBetterCaves",
        "com.yungnickyoung.minecraft.bettercaves.world.CaveCarverController",
        "com.yungnickyoung.minecraft.bettercaves.world.CavernCarverController",
        "com.yungnickyoung.minecraft.bettercaves.world.WaterRegionController",
        "com.yungnickyoung.minecraft.bettercaves.world.carver.cave.CaveCarver",
        "com.yungnickyoung.minecraft.bettercaves.world.carver.cavern.CavernCarver",
        "com.yungnickyoung.minecraft.bettercaves.world.carver.vanilla.VanillaCaveCarver",
        "com.yungnickyoung.minecraft.bettercaves.world.carver.CarverUtils",
        "com.yungnickyoung.minecraft.bettercaves.util.BetterCavesUtils",
        "com.yungnickyoung.minecraft.bettercaves.world.bedrock.FlattenBedrock",
        "com.yungnickyoung.minecraft.bettercaves.noise.NoiseGen",
        "com.yungnickyoung.minecraft.bettercaves.noise.FastNoise",
        "net.minecraft.world.gen.MapGenCaves",
        "net.minecraft.world.gen.MapGenBase",
    };

    /** Why the world's modded cave generator must stay on the server thread (empty: workers may carve). */
    static List<String> caveReasons(net.minecraft.world.gen.MapGenBase real) {
        List<String> reasons = new ArrayList<>();
        com.exiledradio.multicore.api.Safety s = com.exiledradio.multicore.registry.SafetyRegistry.INSTANCE.safety(real.getClass(),
                com.exiledradio.multicore.api.Job.TERRAIN);
        if (s != com.exiledradio.multicore.api.Safety.SAFE_WITH_ADAPTER) {
            reasons.add(real.getClass().getName() + " is " + s + " for TERRAIN");
            return reasons;
        }
        for (String c : CAVE_CLASSES) {
            String foreign = TerrainSafety.foreignMixins(c);
            if (foreign != null) {
                reasons.add(c + " has mixins " + foreign);
            }
        }
        return reasons;
    }

    static List<String> check(WorldServer world, OTGChunkGenerator gen) {
        List<String> reasons = new ArrayList<>();
        if (gen.getClass() != OTGChunkGenerator.class) {
            reasons.add("generator is " + gen.getClass().getName());
        }
        for (String c : WORKER_CLASSES) {
            String foreign = TerrainSafety.foreignMixins(c);
            if (foreign != null) {
                reasons.add(c + " has mixins " + foreign);
            }
        }
        String listeners = TerrainSafety.replaceBiomeBlocksListeners(world, gen);
        if (listeners != null) {
            reasons.add("ReplaceBiomeBlocks listeners: " + listeners);
        }
        return reasons;
    }
}
