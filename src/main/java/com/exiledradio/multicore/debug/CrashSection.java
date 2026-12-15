/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.debug;

import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.population.ServerSide;
import com.exiledradio.multicore.population.WorldgenThread;

import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.ICrashCallable;
import net.minecraftforge.fml.common.Loader;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** What a bug report needs: in every crash report's system details, and as /multicore status. */
public final class CrashSection implements ICrashCallable {

    private CrashSection() {
    }

    public static void register() {
        FMLCommonHandler.instance().registerCrashCallable(new CrashSection());
    }

    @Override
    public String getLabel() {
        return "Multi-Core Chunks";
    }

    @Override
    public String call() {
        StringBuilder b = new StringBuilder();
        for (String s : lines(true)) {
            b.append(System.lineSeparator()).append("\t\t").append(s);
        }
        return b.toString();
    }

    /** @param threads with what each Multi-Core thread is doing */
    public static List<String> lines(boolean threads) {
        List<String> out = new ArrayList<>();
        part(out, () -> "Version " + Loader.instance().getIndexedModList().get("multicore").getVersion() + ", " + loader() + ", Java "
                + System.getProperty("java.version") + ", " + Runtime.getRuntime().availableProcessors() + " threads");
        part(out, () -> "Settings changed: " + (MultiCoreConfig.changed().isEmpty() ? "none" : String.join(", ", MultiCoreConfig.changed())));
        part(out, () -> "Worldgen thread: " + WorldgenThread.brief());
        part(out, () -> "Moved to the server thread: " + (ServerSide.list().isEmpty() ? "none" : String.join("; ", ServerSide.list())));
        if (threads) {
            for (Map.Entry<Thread, StackTraceElement[]> e : Thread.getAllStackTraces().entrySet()) {
                Thread t = e.getKey();
                StackTraceElement[] st = e.getValue();
                if (!t.getName().startsWith("Multi-Core") || idle(st)) {
                    continue;
                }
                StringBuilder b = new StringBuilder(t.getName()).append(" (").append(t.getState()).append("):");
                for (int i = 0; i < Math.min(st.length, 16); i++) {
                    b.append(System.lineSeparator()).append("\t\t\tat ").append(st[i]);
                }
                out.add(b.toString());
            }
        }
        return out;
    }

    private static String loader() {
        try {
            Class<?> c = Class.forName("com.cleanroommc.common.CleanroomVersion");
            return "Cleanroom " + c.getMethod("getVersion").invoke(null);
        } catch (ReflectiveOperationException | LinkageError e) {
            return (Loader.isModLoaded("cleanroom") ? "Cleanroom " + Loader.instance().getIndexedModList().get("cleanroom").getVersion()
                    : "Forge " + ForgeVersion.getVersion());
        }
    }

    /** A pool thread waiting for work. */
    private static boolean idle(StackTraceElement[] st) {
        for (StackTraceElement f : st) {
            String c = f.getClassName();
            if (!c.startsWith("java.") && !c.startsWith("jdk.") && !c.startsWith("sun.")) {
                return false;
            }
        }
        return true;
    }

    private static void part(List<String> out, java.util.function.Supplier<String> s) {
        try {
            out.add(s.get());
        } catch (Throwable t) {
            out.add("(" + t + ")");
        }
    }
}
