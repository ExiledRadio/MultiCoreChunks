/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;

/**
 * Coremod entry: picks the mixin configs of the features that are switched on and registers them in injectData,
 * once every coremod is constructed. Every target is vanilla or Forge, so early registration is right (other mods'
 * classes go through MultiCoreLateMixins). Registering directly, not as a MixinBooter IEarlyMixinLoader, keeps this
 * class free of MixinBooter types: the same jar then loads with MixinBooter, Cleanroom's built-in MixinBooter, or
 * the older MixinBootstrap/MixinCompat that packs such as RLCraft 2.9 ship (where MixinBooter breaks Phosphor).
 */
@IFMLLoadingPlugin.Name("Multi-Core")
@IFMLLoadingPlugin.MCVersion("1.12.2")
@IFMLLoadingPlugin.SortingIndex(1001)
public class MultiCorePlugin implements IFMLLoadingPlugin {

    /** The early configs of the features that are on. */
    public static List<String> getMixinConfigs() {
        MultiCoreConfig.load();
        List<String> configs = new ArrayList<>();
        if (MultiCoreConfig.chunkLoading) {
            configs.add("mixins.multicore.chunkio.json");
        }
        if (MultiCoreConfig.chunkSaving) {
            configs.add("mixins.multicore.chunksave.json");
        }
        if (MultiCoreConfig.fastWrites) {
            configs.add("mixins.multicore.writes.json");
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
        if (MultiCoreConfig.optifineChunkUpdateScale != 1 || MultiCoreConfig.prebuildNearby > 0
                || MultiCoreConfig.waitForNeighbors
                || MultiCoreConfig.buildQueueWindow > 0 || MultiCoreConfig.chunkRateReport
                || MultiCoreConfig.threadedNearBuilds) {
            configs.add("mixins.multicore.client.json");
        }
        if (MultiCoreConfig.sendPacing) {
            configs.add("mixins.multicore.send.json");
        }
        if (MultiCoreConfig.beaconFix) {
            configs.add("mixins.multicore.fixes.json");
        }
        if (MultiCoreConfig.rconFix) {
            configs.add("mixins.multicore.rcon.json");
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
        // Forge's block snapshot capture, per thread off the server's (see SnapshotFields).
        // NBTTagList: the wait for a saved chunk's sections (a transformer, as other coremods load the class before Mixin is ready).
        return new String[] {"com.exiledradio.multicore.asm.SnapshotTransformer", "com.exiledradio.multicore.asm.TagListTransformer",
                "com.exiledradio.multicore.asm.NbtKeyTransformer"};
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
        if (registered) {
            return;
        }
        registered = true;
        ClassLoader cl = MultiCorePlugin.class.getClassLoader();
        if (!present(cl, "org.spongepowered.asm.mixin.Mixins")) {
            throw new IllegalStateException("Multi-Core Chunks needs Mixin on Forge: install MixinBooter "
                    + "(https://www.curseforge.com/minecraft/mc-mods/mixin-booter), or use Cleanroom, which has it built in");
        }
        boolean booter = present(cl, "zone.rong.mixinbooter.ILateMixinLoader");
        List<String> configs = getMixinConfigs();
        // FermiumBooter has a late loader of its own. With neither (MixinBootstrap), mixins into other mods stay off and
        // LateCompat.check turns the worldgen thread off if one is needed. Registered here, at coremod time, they
        // made Mixin load their target classes before the mods' jars were on the class path; in RLCraft 2.9.3 Potion
        // Core's PotionCoreEventHandler then failed to load (RLTweaker read null bytes) and the server stopped.
        // CompatMixins.select and installedMods stay for a later loader-time registration.
        for (String config : configs) {
            org.spongepowered.asm.mixin.Mixins.addConfiguration(config);
        }
        boolean fermium = !booter && enqueueLate(cl);
        Log.LOGGER.info("Multi-Core: mixins registered through {}", booter ? "MixinBooter" : fermium ? "FermiumBooter"
                : "another Mixin loader (MixinBootstrap?); mixins into other mods are off");
    }

    /** modid (lower case) to version, from mcmod.info in mods/ and mods/1.12.2/. First one wins. */
    static CompatMixins.Mods installedMods(java.io.File home) {
        java.util.Map<String, String> found = new java.util.HashMap<>();
        java.util.regex.Pattern pair = java.util.regex.Pattern.compile(
                "\"modid\"\\s*:\\s*\"([^\"]*)\"(?:[^{}]*?\"version\"\\s*:\\s*\"([^\"]*)\")?");
        for (java.io.File dir : new java.io.File[] {new java.io.File(home, "mods"), new java.io.File(home, "mods/1.12.2")}) {
            java.io.File[] jars = dir.listFiles((d, n) -> n.endsWith(".jar"));
            if (jars == null) {
                continue;
            }
            for (java.io.File jar : jars) {
                try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(jar)) {
                    java.util.zip.ZipEntry e = z.getEntry("mcmod.info");
                    if (e == null) {
                        continue;
                    }
                    String text;
                    try (java.io.InputStream in = z.getInputStream(e)) {
                        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[8192];
                        for (int n; (n = in.read(buf)) > 0;) {
                            out.write(buf, 0, n);
                        }
                        text = new String(out.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
                    }
                    java.util.regex.Matcher m = pair.matcher(text);
                    while (m.find()) {
                        found.putIfAbsent(m.group(1).toLowerCase(java.util.Locale.ROOT), m.group(2) == null ? "none" : m.group(2));
                    }
                } catch (java.io.IOException | RuntimeException ex) {
                    // not a readable mod jar
                }
            }
        }
        return new CompatMixins.Mods() {
            @Override
            public boolean has(String modid) {
                return found.containsKey(modid);
            }

            @Override
            public String version(String modid) {
                return found.getOrDefault(modid, "none");
            }
        };
    }

    /** FermiumBooter without MixinBooter (1.4 and newer): it asks its late entries when Forge knows the mods. */
    private static boolean enqueueLate(ClassLoader cl) {
        try {
            Class<?> api = Class.forName("fermiumbooter.FermiumRegistryAPI", true, cl);
            java.util.function.Supplier<Boolean> entry = () -> {
                LateCompat.addConfigs();
                return Boolean.FALSE; // added above, for the mods installed
            };
            api.getMethod("enqueueMixin", boolean.class, String.class, java.util.function.Supplier.class)
                    .invoke(null, true, "mixins.multicore.compat (for the installed mods)", entry);
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        } catch (ReflectiveOperationException | LinkageError e) {
            Log.LOGGER.warn("Multi-Core: FermiumBooter's late mixins not usable", e);
            return false;
        }
    }

    private static boolean registered;

    private static boolean present(ClassLoader cl, String name) {
        try {
            Class.forName(name, false, cl);
            return true;
        } catch (ClassNotFoundException | LinkageError e) {
            return false;
        }
    }

    @Override
    public String getAccessTransformerClass() {
        return null;
    }
}
