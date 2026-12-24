/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.population;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * World generators that broke off the server thread (threw, or blocked) and run on it from then on. Remembered in
 * {@code config/multicore-server-thread.txt}, one name a line: a generator's class, {@code populate:} or
 * {@code generate:} and a chunk generator's class for the whole populate or terrain step. A line taken out gives that
 * generator another try.
 */
public final class ServerSide {

    static final String POPULATE = "populate:";
    static final String GENERATE = "generate:";

    /** Ends each line since 1.0.0; the lines without it are from before. */
    private static final String BY = ", by Multi-Core ";

    private static final Path FILE = Paths.get("config", "multicore-server-thread.txt");
    private static final Set<String> NAMES = ConcurrentHashMap.newKeySet();
    /** Moved since the start, with the reason. Guarded by itself. */
    private static final Map<String, String> MOVED = new LinkedHashMap<>();
    private static boolean loaded;

    private ServerSide() {
    }

    static synchronized void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        if (!Files.isRegularFile(FILE)) {
            return;
        }
        try {
            List<String> keep = new ArrayList<>();
            List<String> again = new ArrayList<>();
            for (String s : new String(Files.readAllBytes(FILE), StandardCharsets.UTF_8).split("\\R")) {
                int c = s.indexOf('#');
                String n = (c < 0 ? s : s.substring(0, c)).trim();
                if (!n.isEmpty() && c >= 0 && s.indexOf(" was blocked", c) > 0 && s.indexOf(BY, c) < 0) {
                    again.add(n);
                    continue;
                }
                keep.add(s);
                if (!n.isEmpty()) {
                    NAMES.add(n);
                }
            }
            if (!again.isEmpty()) {
                // Up to 0.3.0-beta the server and the worldgen thread could block each other over the server's task queue
                // (WorldgenThreadTasksMixin); whichever generator ran then was moved here through no fault of its own.
                Files.write(FILE, keep, StandardCharsets.UTF_8);
                Log.LOGGER.info("Multi-Core: off the server thread again, blocked by a fault of an earlier Multi-Core: {}", again);
            }
        } catch (IOException e) {
            Log.LOGGER.warn("Multi-Core: could not read {}", FILE, e);
        }
        if (!NAMES.isEmpty()) {
            Log.LOGGER.info("Multi-Core: on the server thread, from {}: {}", FILE, NAMES);
        }
    }

    static boolean has(String name) {
        return !NAMES.isEmpty() && NAMES.contains(name);
    }

    /** Remembers the generator, with one log line the first time. @param why what it did, at: where (may be null) */
    static void move(String name, Class<?> type, String why, Throwable at, StackTraceElement[] stack) {
        if (!MultiCoreConfig.moveFailing || !NAMES.add(name)) {
            return;
        }
        String mod = modOf(type.getName());
        if (mod == null || type.getName().startsWith("net.minecraft.")) {
            // A step of the game itself: the mod is whoever it was running (an event listener, a mixin).
            String m = null;
            StackTraceElement[] st = stack != null ? stack : at == null ? new StackTraceElement[0] : at.getStackTrace();
            for (StackTraceElement f : st) {
                if ((m = modOf(f.getClassName())) != null) {
                    break;
                }
            }
            mod = m != null ? m : mod;
        }
        String line = why + (mod == null ? "" : " (" + mod + ")");
        synchronized (MOVED) {
            MOVED.put(name, line);
        }
        Log.LOGGER.warn("Multi-Core: {} off the server thread: {}. It runs on the server thread from now on (remembered in {}). "
                + "Please report this with the log.", line, name, FILE, at);
        synchronized (ServerSide.class) {
            try {
                Files.createDirectories(FILE.getParent());
                List<String> out = new ArrayList<>();
                if (!Files.exists(FILE)) {
                    out.add("# World generators Multi-Core runs on the server thread, because they broke on its worldgen thread.");
                    out.add("# Remove a line to let Multi-Core try that one again at the next start.");
                }
                out.add(name + "  # " + line.replaceAll("\\s+", " ") + BY + net.minecraftforge.fml.common.Loader.instance().getIndexedModList()
                        .get("multicore").getVersion());
                Files.write(FILE, out, StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE,
                        java.nio.file.StandardOpenOption.APPEND);
            } catch (IOException e) {
                Log.LOGGER.warn("Multi-Core: could not write {}", FILE, e);
            }
        }
    }

    /** "Name version" of the mod a class belongs to, by package; null for the game, Forge or unknown. */
    static String modOf(String className) {
        int dot = className.lastIndexOf('.');
        if (dot < 0) {
            return null;
        }
        String pkg = className.substring(0, dot);
        for (ModContainer m : Loader.instance().getActiveModList()) {
            String id = m.getModId();
            if (id.equals("minecraft") || id.equals("mcp") || id.equals("multicore") || id.equalsIgnoreCase("forge") || id.equalsIgnoreCase("fml")) {
                continue;
            }
            if (m.getOwnedPackages().contains(pkg)) {
                return m.getName() + " " + m.getVersion();
            }
        }
        return null;
    }

    /** For crash reports and /multicore status: every name, with the reason if it moved since the start. */
    public static List<String> list() {
        List<String> out = new ArrayList<>();
        synchronized (MOVED) {
            for (String n : new java.util.TreeSet<>(NAMES)) {
                String why = MOVED.get(n);
                out.add(why == null ? n + " (from an earlier start)" : n + ": " + why);
            }
        }
        return out;
    }
}
