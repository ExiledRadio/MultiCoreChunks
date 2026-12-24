/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunkio;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.atomic.LongAdder;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;

/**
 * fixes.shareNbtKeys: names read from saved data are shared. 1.12 makes a new String for every name in every tag it
 * reads, and the saved structure data it keeps in memory has millions of them, a few dozen different ones.
 *
 * <p>A fixed table, two places a name, no locks: threads may overwrite each other's entries, which only means that a
 * name is not shared once. It holds at most 2,048 short names, so nothing needs to be freed.
 */
public final class NbtKeys {

    private static final int MASK = 2047;
    private static final int LONGEST = 48;
    private static final String[] TABLE = new String[MASK + 1];
    private static final boolean ON = on();

    private NbtKeys() {
    }

    /** Called by NBTTagCompound on each name it reads (put there by NbtKeyTransformer). */
    public static String share(String key) {
        if (!ON || key.length() > LONGEST) {
            return key;
        }
        int h = key.hashCode();
        int a = (h ^ h >>> 15) & MASK;
        String s = TABLE[a];
        if (key.equals(s)) {
            return s;
        }
        int b = (h * 0x9E3779B9 >>> 18) & MASK;
        String t = TABLE[b];
        if (key.equals(t)) {
            return t;
        }
        TABLE[s == null || t != null ? a : b] = key;
        return key;
    }

    private static boolean on() {
        MultiCoreConfig.load();
        if (!MultiCoreConfig.shareNbtKeys) {
            return false;
        }
        // LoliASM, Censored ASM and their NormalASM fork (FermiumASM) share the same names themselves unless told not to.
        if (shares("zone/rong/loliasm/core/LoliLoadingPlugin.class", "loliasm.cfg")
                || shares("mirror/normalasm/core/NormalLoadingPlugin.class", "normalasm.cfg")) {
            Log.LOGGER.info("Multi-Core: saved data names are left to the installed ASM optimizer, which shares them too");
            return false;
        }
        return true;
    }

    private static boolean shares(String plugin, String config) {
        if (NbtKeys.class.getClassLoader().getResource(plugin) == null) {
            return false;
        }
        Path cfg = Paths.get("config", config);
        try {
            return !Files.isRegularFile(cfg) || !new String(Files.readAllBytes(cfg), StandardCharsets.UTF_8)
                    .contains("nbtBackingMapStringCanonicalization=false");
        } catch (IOException e) {
            return true; // Unreadable: theirs is on by default.
        }
    }
}
