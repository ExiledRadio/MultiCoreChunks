/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore;

import java.util.ArrayList;
import java.util.List;

/**
 * Mixins on other mods' classes, each only for a mod version it was checked against. Free of MixinBooter and FML
 * Loader types so MultiCorePlugin can use it at coremod time (MixinBootstrap packs, versions read from the mods'
 * mcmod.info) as well as MultiCoreLateMixins under MixinBooter (versions from FML). The setup each mixin needs runs
 * later, in preInit for the coremod path, because it loads Minecraft and mod classes.
 */
public final class CompatMixins {

    /** The installed mods: lower-case modid to version. */
    public interface Mods {
        boolean has(String modid);

        String version(String modid);
    }

    private static final List<Runnable> PENDING = new ArrayList<>();

    private CompatMixins() {
    }

    /** The configs to register; the setup they need goes into inits. */
    public static List<String> select(Mods mods, List<Runnable> inits) {
        List<String> configs = new ArrayList<>();
        if ((MultiCoreConfig.guarded || MultiCoreConfig.worldgenThread) && mods.has("cavesandcliffsbackport")) {
            configs.add("mixins.multicore.compat.ccguard.json");
        }
        if (MultiCoreConfig.terrain && mods.has("updateaquaticbackport")) {
            configs.add("mixins.multicore.compat.uab.json");
        }
        configs.addAll(threads(mods));
        if (MultiCoreConfig.terrain && mods.has("openterraingenerator")) {
            configs.add("mixins.multicore.compat.otg.json");
        }
        if (MultiCoreConfig.lightStats && mods.has("alfheim")) {
            configs.add("mixins.multicore.compat.alfheim.json");
        }
        if (MultiCoreConfig.rcValueCache && mods.has("reccomplex")) {
            // The mixin's target is IvToolkit's; checked against 1.3.3 only.
            String version = mods.has("ivtoolkit") ? mods.version("ivtoolkit") : "none";
            if (version.startsWith("1.3.3")) {
                configs.add("mixins.multicore.compat.reccomplex.json");
                Log.LOGGER.info("Multi-Core: Recurrent Complex value cache on (IvToolkit {})", version);
                inits.add(() -> com.exiledradio.multicore.compat.reccomplex.RcValueCache.init(MultiCoreConfig.verifyRcValueCache));
                inits.add(() -> com.exiledradio.multicore.compat.reccomplex.RcFieldCells.init(MultiCoreConfig.rcFieldCells, MultiCoreConfig.verifyRcFieldCells));
            } else {
                Log.LOGGER.info("Multi-Core: Recurrent Complex value cache off: IvToolkit {} not checked", version);
            }
        }
        if (MultiCoreConfig.quarkStoneClusters && mods.has("quark")) {
            // Checked builds: Vazkii's last 1.12.2 release (r1.6-179) and Quark RotN r1.6-192 (Dregora's), 193, 194. The
            // stone cluster code (StoneInfoBasedGenerator, forEachChunkBlock, StoneInfo) is the same bytecode in all.
            String version = mods.version("quark");
            if (java.util.Arrays.asList("r1.6-179", "r1.6-192", "r1.6-193", "r1.6-194").contains(version)) {
                configs.add("mixins.multicore.compat.quark.json");
                Log.LOGGER.info("Multi-Core: Quark stone clusters box loop on (Quark {})", version);
                inits.add(() -> com.exiledradio.multicore.compat.quark.QuarkStoneClusters.init(MultiCoreConfig.verifyQuarkStoneClusters));
            } else {
                Log.LOGGER.info("Multi-Core: Quark stone clusters box loop off: Quark {} not checked", version);
            }
        }
        if (MultiCoreConfig.qualityToolsModifiers && mods.has("qualitytools")) {
            String version = mods.version("qualitytools");
            if ("1.0.7_for_1.12.2".equals(version)) {
                configs.add("mixins.multicore.compat.qualitytools.json");
                inits.add(() -> com.exiledradio.multicore.compat.qualitytools.QualityToolsModifiers.verify = MultiCoreConfig.verifyQualityToolsModifiers);
                Log.LOGGER.info("Multi-Core: Quality Tools modifier lookup on (Quality Tools {})", version);
            } else {
                Log.LOGGER.info("Multi-Core: Quality Tools modifier lookup off: Quality Tools {} not checked", version);
            }
        }
        if (MultiCoreConfig.iceAndFireCaveNoUpdates && mods.has("iceandfire")) {
            // Checked against Ice and Fire 2.0.9 (RLCraft's fork, Dregora's): WorldGenDragonCave's generate, setOres
            // and setGoldPile place every block with flag 3.
            String version = mods.version("iceandfire");
            if ("2.0.9".equals(version)) {
                configs.add("mixins.multicore.compat.iceandfire.json");
                Log.LOGGER.info("Multi-Core: Ice and Fire dragon caves placed without neighbor updates (Ice and Fire {})", version);
            } else {
                Log.LOGGER.info("Multi-Core: Ice and Fire dragon cave updates kept: Ice and Fire {} not checked", version);
            }
        }
        if (MultiCoreConfig.potionCoreHealthTag && mods.has("potioncore")) {
            String version = mods.version("potioncore");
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

    /** The configs without which a mod is not safe with worldgen off the server thread. */
    static List<String> threads(Mods mods) {
        List<String> configs = new ArrayList<>();
        if ((MultiCoreConfig.worldgenThread || MultiCoreConfig.parallel) && mods.has("updateaquaticbackport")) {
            // RequiredWater.check from population off the server thread. Checked against 1.3.1 and 1.5.1; the config is not
            // required, so a version without the class only logs a warning.
            configs.add("mixins.multicore.compat.uabwater.json");
        }
        if ((MultiCoreConfig.worldgenThread || MultiCoreConfig.parallel) && mods.has("backportcore")) {
            // DeferredPlacement.queue from generators off the server thread (Core 1.8.1 and older queue without a lock).
            configs.add("mixins.multicore.compat.coredeferred.json");
        }
        if ((MultiCoreConfig.worldgenThread || MultiCoreConfig.parallel) && mods.has("netherupdatebackport")) {
            // NetherLightRepair.queue from nether population and chunk loads off the server thread (checked against 1.4.2).
            configs.add("mixins.multicore.compat.nublight.json");
        }
        if (MultiCoreConfig.worldgenThread || MultiCoreConfig.parallel) {
            // Family handlers that fill plain "server thread only" collections from chunk load, chunk data and population
            // events: off the server thread they run at the server's next tick (checked against the live versions).
            String[][] threads = {{"cavesandcliffsbackport", "ccthreads"}, {"villagerbackport", "vbthreads"},
                    {"trailsandtalesbackport", "ttthreads"}, {"buzzybeesbackport", "bbthreads"}, {"backportcore", "corethreads"}};
            for (String[] t : threads) {
                if (mods.has(t[0])) {
                    configs.add("mixins.multicore.compat." + t[1] + ".json");
                }
            }
        }
        if ((MultiCoreConfig.worldgenThread || MultiCoreConfig.parallel) && mods.has("wildupdatebackport")
                && olderThan(mods.version("wildupdatebackport"), 1, 4, 2)) {
            // DeepDarkPending's waiting map, filled by population (1.4.2 locks it itself).
            configs.add("mixins.multicore.compat.wuthreads.json");
        }
        if ((MultiCoreConfig.worldgenThread || MultiCoreConfig.parallel) && mods.has("trickytrialsbackport")
                && olderThan(mods.version("trickytrialsbackport"), 1, 4, 1)) {
            // FarmAnimals.tell builds a packet off the server thread (1.4.1 sends it from the server thread itself).
            configs.add("mixins.multicore.compat.trickythreads.json");
        }
        return configs;
    }

    /** Coremod path: the setup waits for preInit. */
    static synchronized void defer(List<Runnable> inits) {
        PENDING.addAll(inits);
    }

    /** From preInit. */
    static synchronized void runPending() {
        for (Runnable r : PENDING) {
            r.run();
        }
        PENDING.clear();
    }

    /** @return true if a dotted version is below major.minor.patch (an unreadable one counts as older). */
    static boolean olderThan(String version, int major, int minor, int patch) {
        int[] want = {major, minor, patch};
        String[] parts = version == null ? new String[0] : version.split("[^0-9]+");
        for (int i = 0; i < 3; i++) {
            int v;
            try {
                v = i < parts.length ? Integer.parseInt(parts[i]) : 0;
            } catch (NumberFormatException e) {
                return true;
            }
            if (v != want[i]) {
                return v < want[i];
            }
        }
        return false;
    }
}
