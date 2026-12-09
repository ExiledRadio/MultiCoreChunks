/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.chunksave;

import com.exiledradio.multicore.mixin.chunksave.BlockStateContainerAccessor;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.BitArray;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.BlockStatePaletteHashMap;
import net.minecraft.world.chunk.BlockStatePaletteLinear;
import net.minecraft.world.chunk.IBlockStatePalette;
import net.minecraft.world.chunk.NibbleArray;

/**
 * A chunk's "Sections" list whose block arrays (Blocks, Data, Add) a worker encodes. The server thread copies each
 * section's packed block array and resolves its palette to state ids (both cheap), and builds the rest of the section
 * tag (Y and the light arrays, as vanilla does: by reference). Anything that touches the list first waits for the
 * worker, or encodes it itself when no worker has started; the region-file writer is the usual first reader.
 */
public final class DeferredSections implements Runnable {

    private final NBTTagList list;
    private final Section[] sections;
    private Thread owner;
    private boolean done;

    DeferredSections(NBTTagList list, Section[] sections) {
        this.list = list;
        this.sections = sections;
    }

    static final class Section {
        final NBTTagCompound tag;
        final long[] longs;
        final int bits;
        /** State id per palette index, or null when the container uses the global palette. */
        final int[] ids;

        Section(NBTTagCompound tag, long[] longs, int bits, int[] ids) {
            this.tag = tag;
            this.longs = longs;
            this.bits = bits;
            this.ids = ids;
        }
    }

    /**
     * Server thread: the section's packed array and palette ids, or null when the container is not one this code
     * knows (the caller then writes the section the vanilla way).
     */
    static Section snapshot(NBTTagCompound tag, BlockStateContainer container) {
        BlockStateContainerAccessor a = (BlockStateContainerAccessor) container;
        BitArray storage = a.multicore$storage();
        IBlockStatePalette palette = a.multicore$palette();
        int bits = a.multicore$bits();
        long[] longs = storage.getBackingLongArray().clone();
        int[] ids;
        Class<?> pc = palette.getClass();
        if (pc == BlockStatePaletteLinear.class || pc == BlockStatePaletteHashMap.class) {
            ids = new int[1 << bits];
            for (int i = 0; i < ids.length; i++) {
                ids[i] = stateId(palette.getBlockState(i));
            }
        } else if (palette == BlockStateContainerAccessor.multicore$registryPalette()) {
            ids = null;
        } else {
            return null;
        }
        return new Section(tag, longs, bits, ids);
    }

    private static int stateId(IBlockState state) {
        // BlockStateContainer.get gives air for an index the palette does not hold.
        return Block.BLOCK_STATE_IDS.get(state == null ? Blocks.AIR.getDefaultState() : state);
    }

    @Override
    public void run() {
        synchronized (this) {
            if (done || owner != null) {
                return;
            }
            owner = Thread.currentThread();
        }
        encodeAll();
    }

    /** Called by every NBTTagList method of the list: returns once its entries are in place. */
    public void ensure() {
        synchronized (this) {
            if (done || owner == Thread.currentThread()) {
                return;
            }
            if (owner != null) {
                boolean interrupted = false;
                while (!done) {
                    try {
                        wait();
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                }
                if (interrupted) {
                    Thread.currentThread().interrupt();
                }
                return;
            }
            owner = Thread.currentThread();
            ChunkSaving.STOLEN.incrementAndGet();
        }
        encodeAll();
    }

    private void encodeAll() {
        try {
            for (Section s : sections) {
                encode(s, s.tag);
                list.appendTag(s.tag);
            }
        } finally {
            ((DeferredList) list).multicore$pending(null);
            synchronized (this) {
                done = true;
                notifyAll();
            }
        }
    }

    /** BlockStateContainer.getDataForNBT and the Blocks/Data/Add tags of AnvilChunkLoader.writeChunkToNBT. */
    static void encode(Section s, NBTTagCompound tag) {
        BitArray bits = new BitArray(s.bits, 4096);
        long[] dst = bits.getBackingLongArray();
        System.arraycopy(s.longs, 0, dst, 0, dst.length);
        int[] ids = s.ids;
        byte[] blocks = new byte[4096];
        NibbleArray data = new NibbleArray();
        NibbleArray add = null;
        int lastRaw = -1;
        int lastId = 0;
        for (int i = 0; i < 4096; i++) {
            int raw = bits.getAt(i);
            int j;
            if (ids != null) {
                j = ids[raw];
            } else if (raw == lastRaw) {
                j = lastId;
            } else {
                j = stateId(Block.BLOCK_STATE_IDS.getByValue(raw));
                lastRaw = raw;
                lastId = j;
            }
            int x = i & 15;
            int y = i >> 8 & 15;
            int z = i >> 4 & 15;
            if ((j >> 12 & 15) != 0) {
                if (add == null) {
                    add = new NibbleArray();
                }
                add.set(x, y, z, j >> 12 & 15);
            }
            blocks[i] = (byte) (j >> 4 & 255);
            data.set(x, y, z, j & 15);
        }
        tag.setByteArray("Blocks", blocks);
        tag.setByteArray("Data", data.getData());
        if (add != null) {
            tag.setByteArray("Add", add.getData());
        }
    }
}
