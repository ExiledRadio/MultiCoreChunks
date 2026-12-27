/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore;

import java.util.ArrayList;
import java.util.List;

import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;

/**
 * Mixins on other mods' classes, once Forge knows the mods and before it builds them: asked for by MixinBooter
 * (MultiCoreLateMixins) or FermiumBooter (MultiCorePlugin). Other Mixin loaders have no such moment.
 */
public final class LateCompat {

    private static final CompatMixins.Mods INSTALLED = new CompatMixins.Mods() {
        @Override
        public boolean has(String modid) {
            return Loader.isModLoaded(modid);
        }

        @Override
        public String version(String modid) {
            ModContainer c = Loader.instance().getIndexedModList().get(modid);
            return c != null ? c.getVersion() : "none";
        }
    };

    private static boolean registered;

    private LateCompat() {
    }

    /** The configs for the installed mods; their setup is run. */
    public static List<String> configs() {
        MultiCoreConfig.load();
        List<Runnable> inits = new ArrayList<>();
        List<String> configs = CompatMixins.select(INSTALLED, inits);
        for (Runnable r : inits) {
            r.run();
        }
        registered = true;
        return configs;
    }

    /** FermiumBooter: hands the configs to Mixin; FermiumBooter has Mixin read them right after. */
    public static void addConfigs() {
        for (String config : configs()) {
            org.spongepowered.asm.mixin.Mixins.addConfiguration(config);
        }
    }

    /** Whether the mixins on other mods' classes were registered. */
    static boolean registered() {
        return registered;
    }

    /** preInit: without those mixins, no worldgen off the server thread for mods that are only safe with them. */
    static void check() {
        if (registered || !MultiCoreConfig.worldgenThread && !MultiCoreConfig.parallel) {
            return;
        }
        if (CompatMixins.threads(INSTALLED).isEmpty()) {
            return;
        }
        MultiCoreConfig.worldgenThread = false;
        MultiCoreConfig.parallel = false;
        MultiCoreConfig.changed().add("worldgen.thread turned off (no late mixins)");
        Log.LOGGER.warn("Multi-Core: the worldgen thread is off: this Mixin loader can't load the fixes the backport mods need to run "
                + "with it. With MixinBooter, FermiumBooter or Cleanroom it stays on");
    }
}
