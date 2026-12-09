/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.entities;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.CRC32;

import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.ICapabilityProvider;

/**
 * entities.capabilityCandidates (docs/ENTITIES.md): Forge's {@code CapabilityDispatcher.getCapability} asks every
 * provider in turn (13 on a Dregora mob) until one answers, and mods' living-update handlers look their capability up
 * every tick. Most providers are known to answer one fixed capability and null for every other: their
 * {@code hasCapability(cap, side)} is exactly {@code cap == K} and their {@code getCapability} returns null whenever
 * {@code cap != K}, for a K that never changes (a static field filled at startup, or a final field). Such a provider
 * can be skipped for any other capability without changing the answer.
 *
 * <p>Per dispatcher and capability, the providers that can answer are kept: every provider not known, and the known
 * ones whose {@code hasCapability} says yes. They are still asked, in the same order, so the result is the same
 * object. A provider counts as known only if its class and every superclass is listed below with the CRC-32 of the
 * class file it was checked in: another version of the mod is simply asked every time. A change of the provider
 * array (LoliASM can add or strip providers) starts the dispatcher's list over.
 */
public final class CapabilityCandidates {

    /** Classes checked by hand: hasCapability is cap == K, getCapability is cap == K ? instance : null, K fixed. */
    private static final Map<String, Long> KNOWN = new HashMap<>();

    static {
        known("bettercombat.mod.capability.CapabilityOffhandHurtResistance", 0x3da5e18bL); // RLCombat 2.2.4
        known("c4.champions.common.capability.CapabilityChampionship$Provider", 0x8dcdf9b4L); // Champions 1.0.11.10
        known("com.exiledradio.rlcraftvillagertomes.capability.CapabilityTomeKnowledge$Provider", 0xf07d0a06L); // Villager Tomes 1.0.0
        known("com.github.alexthe666.iceandfire.capability.entityeffect.EntityEffectProvider", 0xb45985b7L); // Ice and Fire 2.0.9
        known("com.lycanitesmobs.GameEventListener$1", 0x3a77fa60L); // Lycanites Mobs 2.0.8.10
        known("com.mujmajnkraft.bettersurvival.capabilities.nunchakucombo.NunchakuComboProvider", 0x9bffad27L); // Better Survival 1.5.4
        known("com.mujmajnkraft.bettersurvival.capabilities.spearsinentity.SpearsInProvider", 0x6c7e1960L);
        known("de.mennomax.astikorcarts.capabilities.PullProvider", 0x3cb5eac6L); // AstikorCarts 0.1.2.8
        known("nc.capability.radiation.entity.EntityRadsProvider", 0xa26116c3L); // NuclearCraft 2.19a
        known("net.ilexiconn.llibrary.server.capability.EntityDataCapabilityImplementation", 0x4dbffe58L); // LLibrary 1.7.20
        known("net.mcft.copy.backpacks.misc.BackpackCapability$Provider", 0x5e729f1eL); // Wearable Backpacks RLCraft 3.2.6
        known("org.orecruncher.lib.capability.CapabilityProviderSerializable", 0x34035f16L); // OreLib 3.6.0.1
        known("org.orecruncher.lib.capability.CapabilityProviderSimple", 0x38502fc8L);
        known("tschipp.callablehorses.common.capabilities.storedhorse.HorseProvider", 0x8bd328b0L); // Callable Horses 1.1.1
        known("xzeroair.trinkets.capabilities.CapabilityProviderBase", 0xbe187f21L); // Trinkets and Baubles 0.32.5
        known("com.exiledradio.backportcore.attachment.AttachmentEvents$Provider", 0xfec7a04dL); // Backport Core 1.8.0
        // Not listed: Epic Siege Mod's providers (hasCapability also needs a handler), anything with a facing rule.
    }

    public static boolean enabled = com.exiledradio.multicore.MultiCoreConfig.capabilityCandidates;
    public static boolean verify = com.exiledradio.multicore.MultiCoreConfig.verifyCapabilityCandidates;

    private static final ConcurrentHashMap<Class<?>, Boolean> CHECKED = new ConcurrentHashMap<>();
    private static long builds;
    private static long lookups;
    private static long asked;
    private static long skipped;
    private static long mismatches;

    private CapabilityCandidates() {
    }

    private static void known(String name, long crc) {
        KNOWN.put(name, crc);
    }

    /** One dispatcher's lists, for one provider array. Replaced whole, never changed, so any thread may read it. */
    public static final class State {
        public final ICapabilityProvider[] caps;
        final Capability<?>[] keys;
        final int[][] candidates;

        State(ICapabilityProvider[] caps, Capability<?>[] keys, int[][] candidates) {
            this.caps = caps;
            this.keys = keys;
            this.candidates = candidates;
        }
    }

    /** The providers that may answer {@code cap}, by index; {@code state} is the dispatcher's, or null. */
    public static int[] lookup(State state, Capability<?> cap) {
        lookups++;
        Capability<?>[] keys = state.keys;
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] == cap) {
                return state.candidates[i];
            }
        }
        return null;
    }

    /** A new state with {@code cap}'s list added (or a fresh one for a new provider array). */
    public static State add(State state, ICapabilityProvider[] caps, Capability<?> cap) {
        builds++;
        int n = caps.length;
        int[] list = new int[n];
        int m = 0;
        for (int i = 0; i < n; i++) {
            ICapabilityProvider p = caps[i];
            if (!known(p.getClass()) || p.hasCapability(cap, null)) {
                list[m++] = i;
            }
        }
        list = java.util.Arrays.copyOf(list, m);
        if (state == null || state.caps != caps) {
            return new State(caps, new Capability<?>[] {cap}, new int[][] {list});
        }
        int k = state.keys.length;
        Capability<?>[] keys = java.util.Arrays.copyOf(state.keys, k + 1);
        int[][] cands = java.util.Arrays.copyOf(state.candidates, k + 1);
        keys[k] = cap;
        cands[k] = list;
        return new State(caps, keys, cands);
    }

    public static void counted(int providers, int candidates) {
        asked += candidates;
        skipped += providers - candidates;
    }

    public static void mismatch(Object fast, Object full, Capability<?> cap) {
        if (mismatches++ < 5) {
            com.exiledradio.multicore.Log.LOGGER.error("Capability candidates: {} gave {} but every provider gives {}", cap.getName(), fast, full);
        }
    }

    /** True when the class and its superclasses are all listed with the class file they were checked in. */
    static boolean known(Class<?> c) {
        Boolean b = CHECKED.get(c);
        if (b == null) {
            b = check(c);
            CHECKED.put(c, b);
        }
        return b;
    }

    private static boolean check(Class<?> c) {
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            Long want = KNOWN.get(k.getName());
            if (want == null || crc(k) != want) {
                return false;
            }
        }
        return true;
    }

    private static long crc(Class<?> c) {
        ClassLoader loader = c.getClassLoader() != null ? c.getClassLoader() : ClassLoader.getSystemClassLoader();
        try (InputStream in = loader.getResourceAsStream(c.getName().replace('.', '/') + ".class")) {
            if (in == null) {
                return -1;
            }
            CRC32 crc = new CRC32();
            byte[] buf = new byte[8192];
            for (int r; (r = in.read(buf)) > 0; ) {
                crc.update(buf, 0, r);
            }
            return crc.getValue();
        } catch (IOException e) {
            return -1;
        }
    }

    public static String stats() {
        StringBuilder known = new StringBuilder();
        for (Map.Entry<Class<?>, Boolean> e : CHECKED.entrySet()) {
            if (e.getValue()) {
                known.append(known.length() == 0 ? "" : ",").append(e.getKey().getSimpleName());
            }
        }
        return "capabilityCandidates lookups=" + lookups + " builds=" + builds + " asked=" + asked + " skipped=" + skipped
                + (verify ? " mismatches=" + mismatches : "") + " known=[" + known + "]";
    }
}
