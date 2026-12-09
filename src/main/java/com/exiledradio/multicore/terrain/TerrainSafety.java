/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.terrain;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.mixin.transformer.ClassInfo;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.api.Job;
import com.exiledradio.multicore.mixin.terrain.ChunkGeneratorEndAccessor;
import com.exiledradio.multicore.mixin.terrain.ChunkGeneratorHellAccessor;
import com.exiledradio.multicore.mixin.terrain.ChunkGeneratorOverworldAccessor;
import com.exiledradio.multicore.registry.SafetyRegistry;

import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeMesa;
import net.minecraft.world.chunk.ChunkPrimer;
import net.minecraft.world.gen.ChunkGeneratorEnd;
import net.minecraft.world.gen.ChunkGeneratorHell;
import net.minecraft.world.gen.ChunkGeneratorOverworld;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraft.world.gen.NoiseGeneratorOctaves;
import net.minecraft.world.gen.NoiseGeneratorPerlin;
import net.minecraft.world.gen.NoiseGeneratorSimplex;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.terraingen.ChunkGeneratorEvent;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import net.minecraftforge.fml.common.eventhandler.IEventListener;

/**
 * Whether a world's vanilla generator (overworld, Nether, End) may shape on workers, decided once per world, and
 * which biomes may.
 *
 * <p>World-level, all must hold: the generator is exactly ChunkGeneratorOverworld; its noise generators and carvers
 * are vanilla's own classes (mods swap them through InitNoiseGensEvent / InitMapGenEvent); nobody listens to
 * ReplaceBiomeBlocks (it fires on the worker); and no mixin other than Multi-Core's is applied to a class the worker
 * runs. Biome-level: vanilla's biome classes, or classes declared SAFE for TERRAIN, also without foreign mixins.
 * ASM transformers that are not mixins cannot be seen from here; the byte-identical tests are the check for those.
 */
public final class TerrainSafety {

    private static final String[] WORKER_CLASSES = {
        "net.minecraft.world.gen.ChunkGeneratorOverworld",
        "net.minecraft.world.gen.MapGenBase",
        "net.minecraft.world.gen.MapGenCaves",
        "net.minecraft.world.gen.MapGenRavine",
        "net.minecraft.world.gen.NoiseGeneratorOctaves",
        "net.minecraft.world.gen.NoiseGeneratorImproved",
        "net.minecraft.world.gen.NoiseGeneratorPerlin",
        "net.minecraft.world.gen.NoiseGeneratorSimplex",
        "net.minecraft.world.chunk.ChunkPrimer",
        "net.minecraft.world.biome.Biome",
    };

    private static final String[] NETHER_WORKER_CLASSES = {
        "net.minecraft.world.gen.ChunkGeneratorHell",
        "net.minecraft.world.gen.MapGenBase",
        "net.minecraft.world.gen.MapGenCavesHell",
        "net.minecraft.world.gen.NoiseGeneratorOctaves",
        "net.minecraft.world.gen.NoiseGeneratorImproved",
        "net.minecraft.world.chunk.ChunkPrimer",
    };

    private static final String[] END_WORKER_CLASSES = {
        "net.minecraft.world.gen.ChunkGeneratorEnd",
        "net.minecraft.world.gen.NoiseGeneratorOctaves",
        "net.minecraft.world.gen.NoiseGeneratorImproved",
        "net.minecraft.world.gen.NoiseGeneratorSimplex",
        "net.minecraft.world.chunk.ChunkPrimer",
    };

    private final List<String> reasons = new ArrayList<>();
    private final Map<Class<?>, Boolean> biomeClasses = new IdentityHashMap<>();
    private final Map<Biome, Boolean> biomes = new IdentityHashMap<>();

    boolean eligible() {
        return reasons.isEmpty();
    }

    String reasons() {
        return String.join("; ", reasons);
    }

    static TerrainSafety check(WorldServer world, ChunkGeneratorOverworld gen) {
        TerrainSafety s = new TerrainSafety();
        if (gen.getClass() != ChunkGeneratorOverworld.class) {
            s.reasons.add("generator is " + gen.getClass().getName());
        }
        ChunkGeneratorOverworldAccessor a = (ChunkGeneratorOverworldAccessor) gen;
        exact(s, "noise", a.multicore$minLimit(), NoiseGeneratorOctaves.class);
        exact(s, "noise", a.multicore$maxLimit(), NoiseGeneratorOctaves.class);
        exact(s, "noise", a.multicore$main(), NoiseGeneratorOctaves.class);
        exact(s, "noise", gen.depthNoise, NoiseGeneratorOctaves.class);
        exact(s, "noise", a.multicore$surface(), NoiseGeneratorPerlin.class);
        if (TerrainCarvers.copy(a.multicore$caves()) == null) {
            s.reasons.add("caves are " + TerrainCarvers.describe(a.multicore$caves()) + " (no adapter)");
        }
        if (TerrainCarvers.copy(a.multicore$ravines()) == null) {
            s.reasons.add("ravines are " + TerrainCarvers.describe(a.multicore$ravines()) + " (no adapter)");
        }
        for (String c : WORKER_CLASSES) {
            String foreign = foreignMixins(c);
            if (foreign != null) {
                s.reasons.add(c + " has mixins " + foreign);
            }
        }
        String listeners = replaceBiomeBlocksListeners(world, gen);
        if (listeners != null) {
            s.reasons.add("ReplaceBiomeBlocks listeners: " + listeners);
        }
        return s;
    }

    /**
     * The Nether generator: exactly vanilla's, vanilla noise and nether carver, no foreign mixins on what the worker
     * runs, no listeners of ReplaceBiomeBlocks or InitNoiseField (both fire on the worker). It reads no biomes.
     */
    static TerrainSafety checkNether(WorldServer world, ChunkGeneratorHell gen) {
        TerrainSafety s = new TerrainSafety();
        if (gen.getClass() != ChunkGeneratorHell.class) {
            s.reasons.add("generator is " + gen.getClass().getName());
        }
        ChunkGeneratorHellAccessor a = (ChunkGeneratorHellAccessor) gen;
        exact(s, "noise", a.multicore$lPerlin1(), NoiseGeneratorOctaves.class);
        exact(s, "noise", a.multicore$lPerlin2(), NoiseGeneratorOctaves.class);
        exact(s, "noise", a.multicore$perlin1(), NoiseGeneratorOctaves.class);
        exact(s, "noise", a.multicore$slowsandGravel(), NoiseGeneratorOctaves.class);
        exact(s, "noise", a.multicore$netherrackExclusivity(), NoiseGeneratorOctaves.class);
        exact(s, "noise", gen.scaleNoise, NoiseGeneratorOctaves.class);
        exact(s, "noise", gen.depthNoise, NoiseGeneratorOctaves.class);
        if (TerrainCarvers.copy(a.multicore$caves()) == null) {
            s.reasons.add("caves are " + TerrainCarvers.describe(a.multicore$caves()) + " (no adapter)");
        }
        s.workerClassesAndListeners(world, gen, NETHER_WORKER_CLASSES);
        return s;
    }

    /** The End generator: as the Nether's, with the island noise; it carves nothing and reads no biomes. */
    static TerrainSafety checkEnd(WorldServer world, ChunkGeneratorEnd gen) {
        TerrainSafety s = new TerrainSafety();
        if (gen.getClass() != ChunkGeneratorEnd.class) {
            s.reasons.add("generator is " + gen.getClass().getName());
        }
        ChunkGeneratorEndAccessor a = (ChunkGeneratorEndAccessor) gen;
        exact(s, "noise", a.multicore$lPerlin1(), NoiseGeneratorOctaves.class);
        exact(s, "noise", a.multicore$lPerlin2(), NoiseGeneratorOctaves.class);
        exact(s, "noise", a.multicore$perlin1(), NoiseGeneratorOctaves.class);
        exact(s, "noise", gen.noiseGen5, NoiseGeneratorOctaves.class);
        exact(s, "noise", gen.noiseGen6, NoiseGeneratorOctaves.class);
        exact(s, "noise", a.multicore$islandNoise(), NoiseGeneratorSimplex.class);
        s.workerClassesAndListeners(world, gen, END_WORKER_CLASSES);
        return s;
    }

    private void workerClassesAndListeners(WorldServer world, IChunkGenerator gen, String[] classes) {
        for (String c : classes) {
            String foreign = foreignMixins(c);
            if (foreign != null) {
                reasons.add(c + " has mixins " + foreign);
            }
        }
        String listeners = replaceBiomeBlocksListeners(world, gen);
        if (listeners != null) {
            reasons.add("ReplaceBiomeBlocks listeners: " + listeners);
        }
        listeners = listeners(world, new ChunkGeneratorEvent.InitNoiseField(gen, null, 0, 0, 0, 1, 1, 1));
        if (listeners != null) {
            reasons.add("InitNoiseField listeners: " + listeners);
        }
    }

    private static void exact(TerrainSafety s, String what, Object o, Class<?> expected) {
        if (o == null || o.getClass() != expected) {
            s.reasons.add(what + " is " + (o == null ? "null" : o.getClass().getName()));
        }
    }

    /**
     * Other mods' mixins applied to the class, or null. Two sources, because neither alone is complete (Mixin's
     * ClassInfo missed noisethreader's late mixins on OTG and vanilla noise classes): ClassInfo's applied list, and the
     * {@code @MixinMerged} markers Mixin leaves on every method it merged. Allowed: Multi-Core's own, configs listed in
     * {@code terrain.allowedMixins}, and mixin classes declared SAFE for TERRAIN in the registry (after an audit).
     */
    public static String foreignMixins(String className) {
        return foreignMixins(className, Job.TERRAIN, MultiCoreConfig.terrainAllowedMixins);
    }

    /**
     * Other mods' mixins on the class, or null if there are none, leaving out mixin configs in {@code allowedConfigs}
     * and mixin classes declared SAFE for {@code job} in the registry.
     */
    public static String foreignMixins(String className, Job job, java.util.Set<String> allowedConfigs) {
        java.util.Set<String> found = new java.util.TreeSet<>();
        ClassInfo info = ClassInfo.forName(className.replace('.', '/'));
        if (info != null) {
            for (IMixinInfo m : info.getAppliedMixins()) {
                String config = m.getConfig().getName();
                if (!config.startsWith("mixins.multicore.") && !allowedConfigs.contains(config)) {
                    found.add(m.getClassName() + " (" + config + ")");
                }
            }
        }
        try {
            Class<?> c = Class.forName(className, false, TerrainSafety.class.getClassLoader());
            for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                org.spongepowered.asm.mixin.transformer.meta.MixinMerged merged =
                        m.getAnnotation(org.spongepowered.asm.mixin.transformer.meta.MixinMerged.class);
                if (merged != null) {
                    found.add(merged.mixin());
                }
            }
        } catch (ClassNotFoundException | LinkageError e) {
            // Not loadable: nothing merged into it that could run.
        }
        found.removeIf(n -> n.startsWith("com.exiledradio.multicore.")
                || SafetyRegistry.INSTANCE.safety(n.replaceAll(" [(].*", ""), job).offThread());
        return found.isEmpty() ? null : String.join(", ", found);
    }

    /** Owners of ReplaceBiomeBlocks listeners on the Forge bus, or null if there are none. */
    public static String replaceBiomeBlocksListeners(WorldServer world, IChunkGenerator gen) {
        return listeners(world, new ChunkGeneratorEvent.ReplaceBiomeBlocks(gen, 0, 0, new ChunkPrimer(), world));
    }

    /** Owners of the event's listeners on the Forge bus that are not declared safe, or null if there are none. */
    static String listeners(WorldServer world, net.minecraftforge.fml.common.eventhandler.Event e) {
        try {
            Field busId = EventBus.class.getDeclaredField("busID");
            busId.setAccessible(true);
            IEventListener[] listeners = e.getListenerList().getListeners(busId.getInt(MinecraftForge.EVENT_BUS));
            List<String> owners = new ArrayList<>();
            for (IEventListener l : listeners) {
                String n = l.toString();
                // Priority markers are listeners too.
                if (l instanceof net.minecraftforge.fml.common.eventhandler.EventPriority) {
                    continue;
                }
                String owner = listenerOwner(n);
                if (owner != null && listenerSafe(owner, world)) {
                    continue;
                }
                owners.add(n);
            }
            return owners.isEmpty() ? null : String.join(", ", owners);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            return "could not list them (" + ex + ")";
        }
    }

    /**
     * The listener's owner class from Forge's description: "ASM: class com.example.Foo method(...)" for static
     * handlers, "ASM: com.example.Foo@1a2b3c method(...)" for instance ones. Null if the form is unknown.
     */
    static String listenerOwner(String described) {
        if (!described.startsWith("ASM: ")) {
            return null;
        }
        String rest = described.substring(5);
        if (rest.startsWith("class ")) {
            rest = rest.substring(6);
        }
        int space = rest.indexOf(' ');
        if (space >= 0) {
            rest = rest.substring(0, space);
        }
        int at = rest.indexOf('@');
        return at >= 0 ? rest.substring(0, at) : rest;
    }

    /** SAFE, or SAFE_WITH_ADAPTER with a condition that holds for this world. */
    private static boolean listenerSafe(String owner, WorldServer world) {
        com.exiledradio.multicore.api.Safety s = SafetyRegistry.INSTANCE.safety(owner, Job.TERRAIN);
        if (s == com.exiledradio.multicore.api.Safety.SAFE) {
            return true;
        }
        if (s == com.exiledradio.multicore.api.Safety.SAFE_WITH_ADAPTER) {
            Object a = SafetyRegistry.INSTANCE.adapterByName(owner, Job.TERRAIN);
            if (a instanceof com.exiledradio.multicore.api.TerrainListenerCondition) {
                try {
                    return ((com.exiledradio.multicore.api.TerrainListenerCondition) a).safeFor(world);
                } catch (RuntimeException e) {
                    Log.LOGGER.warn("Multi-Core: listener condition for {} failed", owner, e);
                }
            }
        }
        return false;
    }

    /** Every biome in the grid is safe to surface on a worker. */
    boolean biomesSafe(Biome[] grid, int count) {
        for (int i = 0; i < count; i++) {
            Biome b = grid[i];
            Boolean ok = biomes.get(b);
            if (ok == null) {
                ok = biomeSafe(b);
                biomes.put(b, ok);
            }
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    private boolean biomeSafe(Biome b) {
        if (b == null) {
            return false;
        }
        Class<?> c = b.getClass();
        Boolean ok = biomeClasses.get(c);
        if (ok == null) {
            boolean vanilla = c.getName().startsWith("net.minecraft.world.biome.");
            boolean declared = SafetyRegistry.INSTANCE.safety(c, Job.TERRAIN).offThread();
            String foreign = foreignMixins(c.getName());
            ok = (vanilla || declared) && foreign == null;
            if (!ok) {
                Log.LOGGER.info("Multi-Core terrain: chunks with biome class {} stay on the server thread ({})", c.getName(),
                        foreign != null ? "mixins " + foreign : "not declared safe for TERRAIN");
            }
            biomeClasses.put(c, ok);
        }
        return ok;
    }

    /**
     * Mesa biomes set up their clay bands and pillar noise lazily, for the first world seed they see: do it here,
     * on the server thread, so workers only ever read them.
     */
    void warmUp(WorldServer world) {
        for (Biome b : Biome.REGISTRY) {
            if (b instanceof BiomeMesa) {
                b.genTerrainBlocks(world, new Random(0), new ChunkPrimer(), 0, 0, 0.0);
            }
        }
    }
}
