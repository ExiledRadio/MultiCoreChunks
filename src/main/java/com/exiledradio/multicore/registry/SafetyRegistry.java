/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.registry;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.EnumMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import com.exiledradio.multicore.MultiCore;
import com.exiledradio.multicore.api.Job;
import com.exiledradio.multicore.api.Safety;
import com.exiledradio.multicore.api.ThreadSafe;

import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.versioning.DefaultArtifactVersion;
import net.minecraftforge.fml.common.versioning.InvalidVersionSpecificationException;
import net.minecraftforge.fml.common.versioning.VersionRange;

/**
 * Who may run where. Four layers per (class name, job), highest first:
 * <ol>
 * <li>the user's {@code config/multicore-registry.json};</li>
 * <li>the class's own declaration: {@link ThreadSafe}, {@code MultiCoreAPI.declare}, or IMC;</li>
 * <li>Multi-Core's bundled {@code assets/multicore/registry.json}, entries limited to a mod version range;</li>
 * <li>otherwise {@link Safety#UNKNOWN}, which every job treats as "server thread".</li>
 * </ol>
 * Exact class names only: a subclass of a safe class is unknown until declared.
 */
public final class SafetyRegistry {

    public static final SafetyRegistry INSTANCE = new SafetyRegistry();

    private final Map<Job, Map<String, Safety>> user = layer();
    private final Map<Job, Map<String, Safety>> declared = layer();
    private final Map<Job, Map<String, Safety>> bundled = layer();
    private final Map<Job, Map<String, Object>> adapters = new EnumMap<>(Job.class);

    private SafetyRegistry() {
        for (Job j : Job.values()) {
            adapters.put(j, new ConcurrentHashMap<>());
        }
    }

    private static Map<Job, Map<String, Safety>> layer() {
        Map<Job, Map<String, Safety>> m = new EnumMap<>(Job.class);
        for (Job j : Job.values()) {
            m.put(j, new ConcurrentHashMap<>());
        }
        return m;
    }

    public void declare(String className, Job job, Safety safety, String source) {
        declared.get(job).put(className, safety);
        MultiCore.LOGGER.debug("{} declared {} for {} ({})", className, safety, job, source);
    }

    public void registerAdapter(String className, Job job, Object adapter) {
        adapters.get(job).put(className, adapter);
    }

    public Object adapterByName(String className, Job job) {
        return adapters.get(job).get(className);
    }

    public Object adapter(Class<?> type, Job job) {
        return adapters.get(job).get(type.getName());
    }

    public Safety safety(Class<?> type, Job job) {
        String name = type.getName();
        Safety s = user.get(job).get(name);
        if (s != null) {
            return s;
        }
        s = declared.get(job).get(name);
        if (s != null) {
            return s;
        }
        ThreadSafe a = type.getAnnotation(ThreadSafe.class);
        if (a != null) {
            for (Job j : a.value()) {
                if (j == job) {
                    return Safety.SAFE;
                }
            }
        }
        s = bundled.get(job).get(name);
        if (s == Safety.SAFE_WITH_ADAPTER && adapters.get(job).get(name) == null) {
            return Safety.UNSAFE;
        }
        return s != null ? s : Safety.UNKNOWN;
    }

    /** By class name only (no annotation lookup): for listeners and other classes Multi-Core must not load. */
    public Safety safety(String name, Job job) {
        Safety s = user.get(job).get(name);
        if (s == null) {
            s = declared.get(job).get(name);
        }
        if (s == null) {
            s = bundled.get(job).get(name);
            if (s == Safety.SAFE_WITH_ADAPTER && adapters.get(job).get(name) == null) {
                return Safety.UNSAFE;
            }
        }
        return s != null ? s : Safety.UNKNOWN;
    }

    /** Handles an IMC "declare" value: {@code "<class>|<JOB>|<SAFETY>"}. */
    public void declareFromImc(String sender, String value) {
        String[] parts = value.split("\\|");
        if (parts.length != 3) {
            MultiCore.LOGGER.warn("Bad Multi-Core IMC declare from {}: '{}' (want class|JOB|SAFETY)", sender, value);
            return;
        }
        try {
            declare(parts[0].trim(), Job.valueOf(parts[1].trim()), Safety.valueOf(parts[2].trim()), "imc:" + sender);
        } catch (IllegalArgumentException e) {
            MultiCore.LOGGER.warn("Bad Multi-Core IMC declare from {}: '{}'", sender, value);
        }
    }

    /** Loads the bundled registry (filtered by installed mod versions) and the user's override file. */
    public void load() {
        try (InputStream in = SafetyRegistry.class.getResourceAsStream("/assets/multicore/registry.json")) {
            if (in != null) {
                int n = read(new InputStreamReader(in, StandardCharsets.UTF_8), bundled, true);
                MultiCore.LOGGER.info("Multi-Core bundled registry: {} entries apply", n);
            }
        } catch (IOException | RuntimeException e) {
            MultiCore.LOGGER.error("Could not read the bundled Multi-Core registry", e);
        }
        Path file = Paths.get("config", "multicore-registry.json");
        if (Files.isRegularFile(file)) {
            try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                int n = read(r, user, false);
                MultiCore.LOGGER.info("Multi-Core user registry {}: {} entries", file, n);
            } catch (IOException | RuntimeException e) {
                MultiCore.LOGGER.error("Could not read {}", file, e);
            }
        }
    }

    private static int read(Reader reader, Map<Job, Map<String, Safety>> into, boolean checkVersions) {
        JsonObject root = new JsonParser().parse(reader).getAsJsonObject();
        JsonArray entries = root.getAsJsonArray("entries");
        int n = 0;
        for (JsonElement e : entries) {
            JsonObject o = e.getAsJsonObject();
            if (checkVersions && !applies(o)) {
                continue;
            }
            String cls = o.get("class").getAsString();
            Job job = Job.valueOf(o.get("job").getAsString());
            Safety safety = Safety.valueOf(o.get("safety").getAsString());
            into.get(job).put(cls, safety);
            n++;
        }
        return n;
    }

    /** An entry applies when its mod is loaded at a version in its range ("minecraft" always applies). */
    private static boolean applies(JsonObject o) {
        String mod = o.has("mod") ? o.get("mod").getAsString() : "minecraft";
        if (mod.equals("minecraft") || mod.equals("forge")) {
            return true;
        }
        ModContainer c = Loader.instance().getIndexedModList().get(mod);
        if (c == null) {
            return false;
        }
        String range = o.has("versions") ? o.get("versions").getAsString() : "*";
        if (range.equals("*")) {
            return true;
        }
        try {
            VersionRange r = VersionRange.createFromVersionSpec(range);
            // Some mods report only the Minecraft version from @Mod (Better Caves: "1.12.2"); mcmod.info has the release.
            String meta = c.getMetadata() == null ? null : c.getMetadata().version;
            return r.containsVersion(new DefaultArtifactVersion(c.getVersion()))
                    || (meta != null && !meta.equals(c.getVersion()) && r.containsVersion(new DefaultArtifactVersion(meta)));
        } catch (InvalidVersionSpecificationException ex) {
            MultiCore.LOGGER.warn("Bad version range '{}' for {} in the Multi-Core registry", range, mod);
            return false;
        }
    }
}
