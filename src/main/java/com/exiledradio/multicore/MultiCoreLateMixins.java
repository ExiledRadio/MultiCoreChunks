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
        List<Runnable> inits = new ArrayList<>();
        List<String> configs = CompatMixins.select(new CompatMixins.Mods() {
            @Override
            public boolean has(String modid) {
                return Loader.isModLoaded(modid);
            }

            @Override
            public String version(String modid) {
                net.minecraftforge.fml.common.ModContainer c = Loader.instance().getIndexedModList().get(modid);
                return c != null ? c.getVersion() : "none";
            }
        }, inits);
        for (Runnable r : inits) {
            r.run();
        }
        return configs;
    }
}
