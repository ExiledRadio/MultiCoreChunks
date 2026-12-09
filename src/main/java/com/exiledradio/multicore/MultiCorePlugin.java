/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import zone.rong.mixinbooter.IEarlyMixinLoader;

import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

/**
 * Coremod entry: picks the mixin configs of the features that are switched on. Every target is vanilla or Forge,
 * so early registration is right (other mods' classes would need ILateMixinLoader).
 */
@IFMLLoadingPlugin.Name("Multi-Core")
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.SortingIndex(1001)
public class MultiCorePlugin implements IFMLLoadingPlugin, IEarlyMixinLoader {

    @Override
    public List<String> getMixinConfigs() {
        MultiCoreConfig.load();
        List<String> configs = new ArrayList<>();
        if (MultiCoreConfig.chunkLoading) {
            configs.add("mixins.multicore.chunkio.json");
        }
        if (MultiCoreConfig.chunkSaving) {
            configs.add("mixins.multicore.chunksave.json");
        }
        if (MultiCoreConfig.terrain) {
            configs.add("mixins.multicore.terrain.json");
        }
        if (MultiCoreConfig.fastTicks) {
            configs.add("mixins.multicore.ticks.json");
        }
        if (MultiCoreConfig.deferCascades) {
            configs.add("mixins.multicore.population.json");
        }
        if (MultiCoreConfig.skipUngeneratedNotify) {
            configs.add("mixins.multicore.notify.json");
        }
        boolean wg = (MultiCoreConfig.parallel || MultiCoreConfig.worldgenThread) && MultiCoreConfig.stages;
        if (MultiCoreConfig.guarded || wg) {
            configs.add("mixins.multicore.guard.json");
        }
        if (MultiCoreConfig.worldgenThread && MultiCoreConfig.stages) {
            configs.add("mixins.multicore.wgthread.json");
        }
        if (wg) {
            configs.add("mixins.multicore.workers.json");
        }
        if (MultiCoreConfig.optifineChunkUpdates || MultiCoreConfig.prebuildNearby > 0
                || MultiCoreConfig.waitForNeighbors
                || MultiCoreConfig.buildQueueWindow > 0) {
            configs.add("mixins.multicore.client.json");
        }
        if (MultiCoreConfig.beaconFix) {
            configs.add("mixins.multicore.fixes.json");
        }
        if (MultiCoreConfig.dataArray) {
            configs.add("mixins.multicore.entities.json");
        }
        if (MultiCoreConfig.capabilityCandidates) {
            configs.add("mixins.multicore.capabilities.json");
        }
        if (MultiCoreConfig.itemRestCache) {
            configs.add("mixins.multicore.items.json");
        }
        if (MultiCoreConfig.pathNodeCache) {
            configs.add("mixins.multicore.paths.json");
        }
        if (MultiCoreConfig.genAhead) {
            configs.add("mixins.multicore.genahead.json");
        }
        if (MultiCoreConfig.announceUpcoming > 0) {
            configs.add("mixins.multicore.upcoming.json");
        }
        if (MultiCoreConfig.genBudgetMs > 0) {
            configs.add("mixins.multicore.genbudget.json");
        }
        if (MultiCoreConfig.structureStartCache) {
            configs.add("mixins.multicore.structures.json");
        }
        if (MultiCoreConfig.stages) {
            configs.add("mixins.multicore.stages.json");
        }
        if (MultiCoreConfig.footprint) {
            configs.add("mixins.multicore.footprint.json");
        }
        if (MultiCoreConfig.writeChecker) {
            configs.add("mixins.multicore.checker.json");
        }
        Log.LOGGER.info("Multi-Core mixin configs: {}", configs);
        return configs;
    }

    @Override
    public String[] getASMTransformerClass() {
        return new String[0];
    }

    @Override
    public String getModContainerClass() {
        return null;
    }

    @Override
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> data) {
    }

    @Override
    public String getAccessTransformerClass() {
        return null;
    }
}
