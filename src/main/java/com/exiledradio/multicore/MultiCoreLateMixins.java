/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore;

import java.util.ArrayList;
import java.util.List;

import zone.rong.mixinbooter.ILateMixinLoader;

import net.minecraftforge.fml.common.Loader;

/** Mixins on other mods' classes: registered late, once those mods are on the class path, and only if present. */
public class MultiCoreLateMixins implements ILateMixinLoader {

    @Override
    public List<String> getMixinConfigs() {
        MultiCoreConfig.load();
        List<String> configs = new ArrayList<>();
        if (MultiCoreConfig.guarded && Loader.isModLoaded("cavesandcliffsbackport")) {
            configs.add("mixins.multicore.compat.ccguard.json");
        }
        if (MultiCoreConfig.terrain && Loader.isModLoaded("updateaquaticbackport")) {
            configs.add("mixins.multicore.compat.uab.json");
        }
        if (MultiCoreConfig.terrain && Loader.isModLoaded("openterraingenerator")) {
            configs.add("mixins.multicore.compat.otg.json");
        }
        if (MultiCoreConfig.lightStats && Loader.isModLoaded("alfheim")) {
            configs.add("mixins.multicore.compat.alfheim.json");
        }
        if (MultiCoreConfig.rcValueCache && Loader.isModLoaded("reccomplex")) {
            // The mixin's target is IvToolkit's; checked against 1.3.3 only.
            net.minecraftforge.fml.common.ModContainer iv = Loader.instance().getIndexedModList().get("ivtoolkit");
            String version = iv != null ? iv.getVersion() : "none";
            if (version.startsWith("1.3.3")) {
                configs.add("mixins.multicore.compat.reccomplex.json");
                Log.LOGGER.info("Multi-Core: Recurrent Complex value cache on (IvToolkit {})", version);
                com.exiledradio.multicore.compat.reccomplex.RcValueCache.init(MultiCoreConfig.verifyRcValueCache);
                com.exiledradio.multicore.compat.reccomplex.RcFieldCells.init(MultiCoreConfig.rcFieldCells, MultiCoreConfig.verifyRcFieldCells);
            } else {
                Log.LOGGER.info("Multi-Core: Recurrent Complex value cache off: IvToolkit {} not checked", version);
            }
        }
        if (MultiCoreConfig.quarkStoneClusters && Loader.isModLoaded("quark")) {
            // Checked builds: Vazkii's last 1.12.2 release (r1.6-179) and Quark RotN r1.6-192 (Dregora's), 193, 194. The
            // stone cluster code (StoneInfoBasedGenerator, forEachChunkBlock, StoneInfo) is the same bytecode in all.
            String version = Loader.instance().getIndexedModList().get("quark").getVersion();
            if (java.util.Arrays.asList("r1.6-179", "r1.6-192", "r1.6-193", "r1.6-194").contains(version)) {
                configs.add("mixins.multicore.compat.quark.json");
                Log.LOGGER.info("Multi-Core: Quark stone clusters box loop on (Quark {})", version);
                com.exiledradio.multicore.compat.quark.QuarkStoneClusters.init(MultiCoreConfig.verifyQuarkStoneClusters);
            } else {
                Log.LOGGER.info("Multi-Core: Quark stone clusters box loop off: Quark {} not checked", version);
            }
        }
        if (MultiCoreConfig.qualityToolsModifiers && Loader.isModLoaded("qualitytools")) {
            String version = Loader.instance().getIndexedModList().get("qualitytools").getVersion();
            if ("1.0.7_for_1.12.2".equals(version)) {
                configs.add("mixins.multicore.compat.qualitytools.json");
                com.exiledradio.multicore.compat.qualitytools.QualityToolsModifiers.verify = MultiCoreConfig.verifyQualityToolsModifiers;
                Log.LOGGER.info("Multi-Core: Quality Tools modifier lookup on (Quality Tools {})", version);
            } else {
                Log.LOGGER.info("Multi-Core: Quality Tools modifier lookup off: Quality Tools {} not checked", version);
            }
        }
        if (MultiCoreConfig.iceAndFireCaveNoUpdates && Loader.isModLoaded("iceandfire")) {
            // Checked against Ice and Fire 2.0.9 (RLCraft's fork, Dregora's): WorldGenDragonCave's generate, setOres
            // and setGoldPile place every block with flag 3.
            String version = Loader.instance().getIndexedModList().get("iceandfire").getVersion();
            if ("2.0.9".equals(version)) {
                configs.add("mixins.multicore.compat.iceandfire.json");
                Log.LOGGER.info("Multi-Core: Ice and Fire dragon caves placed without neighbor updates (Ice and Fire {})", version);
            } else {
                Log.LOGGER.info("Multi-Core: Ice and Fire dragon cave updates kept: Ice and Fire {} not checked", version);
            }
        }
        if (MultiCoreConfig.potionCoreHealthTag && Loader.isModLoaded("potioncore")) {
            String version = Loader.instance().getIndexedModList().get("potioncore").getVersion();
            if ("1.9_for_1.12.2".equals(version)) {
                configs.add("mixins.multicore.compat.potioncore.json");
                Log.LOGGER.info("Multi-Core: Potion Core health tag write skip on (Potion Core {})", version);
            } else {
                Log.LOGGER.info("Multi-Core: Potion Core health tag write skip off: Potion Core {} not checked", version);
            }
        }
        if (!configs.isEmpty()) {
            Log.LOGGER.info("Multi-Core late mixin configs: {}", configs);
        }
        return configs;
    }
}
