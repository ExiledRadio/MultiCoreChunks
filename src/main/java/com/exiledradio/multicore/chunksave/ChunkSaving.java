/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunksave;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import com.exiledradio.multicore.api.Job;
import com.exiledradio.multicore.pool.WorkerPool;
import com.exiledradio.multicore.terrain.TerrainSafety;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.World;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

/**
 * Chunk saving with the block arrays encoded off the server thread (plan 3.1). Vanilla builds a chunk's whole NBT on
 * the server thread and hands it to the file IO thread; the bulk of that is turning each section's palette container
 * into the Blocks/Data/Add arrays (4,096 lookups a section). Here {@code writeChunkToNBT} runs as usual except that
 * its section loop sees no sections; this class writes the "Sections" list instead, with the arrays left to a worker
 * (see {@link DeferredSections}). Entities, tile entities, ticks, Forge's data and the Save event stay as they are.
 *
 * <p>The list object goes through vanilla's pending-save map like any tag, so save order, loads of a chunk waiting to
 * be saved, and flushes need nothing new: whoever reads the list first waits for (or does) the encoding.
 *
 * <p>Off when another mod's mixin touches the classes involved, and switched off for good if the first sections
 * encoded do not match vanilla's own encoding.
 */
public final class ChunkSaving {

    static final AtomicLong DEFERRED = new AtomicLong();
    static final AtomicLong STOLEN = new AtomicLong();
    static final AtomicLong VANILLA = new AtomicLong();
    static final AtomicLong VERIFIED = new AtomicLong();
    /** Global-palette sections verified; they get a startup window of their own. */
    static final AtomicLong VERIFIED_GLOBAL = new AtomicLong();

    private static final ExtendedBlockStorage[] NO_SECTIONS = new ExtendedBlockStorage[0];
    private static final int STARTUP_CHECKS = 256;
    private static final int STARTUP_GLOBAL_CHECKS = 64;
    private static final String[] CLASSES = {
            "net.minecraft.world.chunk.storage.AnvilChunkLoader",
            "net.minecraft.world.chunk.storage.ExtendedBlockStorage",
            "net.minecraft.world.chunk.BlockStateContainer",
            "net.minecraft.world.chunk.BlockStatePaletteLinear",
            "net.minecraft.world.chunk.BlockStatePaletteHashMap",
            "net.minecraft.world.chunk.BlockStatePaletteRegistry",
            "net.minecraft.util.BitArray",
            "net.minecraft.world.chunk.NibbleArray",
    };

    private static final ThreadLocal<Save> CURRENT = new ThreadLocal<>();
    private static volatile Boolean safe;
    private static volatile boolean disabled;

    private ChunkSaving() {
    }

    /** HEAD of writeChunkToNBT. */
    public static void begin(World world) {
        CURRENT.set(enabled() ? new Save(world.provider.hasSkyLight()) : null);
    }

    /** The section array writeChunkToNBT is about to loop over: empty when this class takes over the sections. */
    public static ExtendedBlockStorage[] sections(ExtendedBlockStorage[] array) {
        Save s = CURRENT.get();
        if (s == null || array == null) {
            return array;
        }
        if (!s.take(array)) {
            CURRENT.remove();
            VANILLA.incrementAndGet();
            return array;
        }
        return NO_SECTIONS;
    }

    /** RETURN of writeChunkToNBT. */
    public static void finish(NBTTagCompound level) {
        Save s = CURRENT.get();
        CURRENT.remove();
        if (s == null || s.sections == null) {
            return;
        }
        NBTTagList list = new NBTTagList();
        if (s.sections.length == 0) {
            level.setTag("Sections", list);
            return;
        }
        DeferredSections d = new DeferredSections(list, s.sections);
        ((DeferredList) list).multicore$pending(d);
        level.setTag("Sections", list);
        DEFERRED.incrementAndGet();
        WorkerPool.get().execute(d);
    }

    public static String stats() {
        return "chunkSaving deferred=" + DEFERRED.get() + " stolen=" + STOLEN.get() + " vanilla=" + VANILLA.get()
                + " verified=" + VERIFIED.get() + " (global " + VERIFIED_GLOBAL.get() + ")" + (disabled ? " DISABLED" : "");
    }

    private static boolean enabled() {
        if (disabled) {
            return false;
        }
        Boolean s = safe;
        if (s == null) {
            synchronized (ChunkSaving.class) {
                s = safe;
                if (s == null) {
                    s = checkClasses();
                    safe = s;
                }
            }
        }
        return s;
    }

    private static boolean checkClasses() {
        if (!DeferredList.class.isAssignableFrom(NBTTagList.class)) {
            Log.LOGGER.warn("Multi-Core: chunk saving stays vanilla; NBTTagList was loaded before it could be patched");
            return false;
        }
        List<String> found = new ArrayList<>();
        for (String c : CLASSES) {
            String foreign = TerrainSafety.foreignMixins(c, Job.CHUNK_SAVING, MultiCoreConfig.chunkSavingAllowedMixins);
            if (foreign != null) {
                found.add(c + ": " + foreign);
            }
        }
        if (!found.isEmpty()) {
            Log.LOGGER.warn("Multi-Core: chunk saving stays vanilla; other mods' mixins on {}", found);
            return false;
        }
        Log.LOGGER.info("Multi-Core: chunk saving encodes block arrays on workers");
        return true;
    }

    private static final class Save {
        final boolean skyLight;
        DeferredSections.Section[] sections;

        Save(boolean skyLight) {
            this.skyLight = skyLight;
        }

        /** Builds the section snapshots; false (nothing taken) when any section is not plain vanilla. */
        boolean take(ExtendedBlockStorage[] array) {
            List<DeferredSections.Section> out = new ArrayList<>(array.length);
            for (ExtendedBlockStorage e : array) {
                if (e == null) {
                    continue;
                }
                if (e.getClass() != ExtendedBlockStorage.class || e.getData().getClass() != BlockStateContainer.class) {
                    return false;
                }
                NBTTagCompound tag = new NBTTagCompound();
                tag.setByte("Y", (byte) (e.getYLocation() >> 4 & 255));
                tag.setByteArray("BlockLight", e.getBlockLight().getData());
                if (skyLight) {
                    tag.setByteArray("SkyLight", e.getSkyLight().getData());
                } else {
                    tag.setByteArray("SkyLight", new byte[e.getBlockLight().getData().length]);
                }
                DeferredSections.Section s = DeferredSections.snapshot(tag, e.getData());
                if (s == null) {
                    return false;
                }
                if (MultiCoreConfig.verifySave || (s.ids == null
                        ? VERIFIED_GLOBAL.get() < STARTUP_GLOBAL_CHECKS
                        : VERIFIED.get() - VERIFIED_GLOBAL.get() < STARTUP_CHECKS)) {
                    if (!verify(s, e.getData())) {
                        return false;
                    }
                }
                out.add(s);
            }
            sections = out.toArray(new DeferredSections.Section[0]);
            return true;
        }
    }

    /** Encodes the section both ways on this thread; on any difference, chunk saving turns off for good. */
    private static boolean verify(DeferredSections.Section s, BlockStateContainer container) {
        byte[] blocks = new byte[4096];
        NibbleArray data = new NibbleArray();
        NibbleArray add = container.getDataForNBT(blocks, data);
        NBTTagCompound mine = new NBTTagCompound();
        DeferredSections.encode(s, mine);
        boolean same = Arrays.equals(blocks, mine.getByteArray("Blocks"))
                && Arrays.equals(data.getData(), mine.getByteArray("Data"))
                && (add == null ? !mine.hasKey("Add") : Arrays.equals(add.getData(), mine.getByteArray("Add")));
        if (!same) {
            disabled = true;
            Log.LOGGER.error("Multi-Core: off-thread chunk saving gave different block arrays from vanilla "
                    + "(bits={}, palette={}); chunk saving is vanilla from now on", s.bits,
                    s.ids == null ? "registry" : "local " + s.ids.length);
            return false;
        }
        if (s.ids == null) {
            VERIFIED_GLOBAL.incrementAndGet();
        }
        VERIFIED.incrementAndGet();
        return true;
    }
}
