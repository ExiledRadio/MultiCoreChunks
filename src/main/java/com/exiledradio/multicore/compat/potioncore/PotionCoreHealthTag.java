/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.potioncore;

import java.util.concurrent.atomic.AtomicLong;

import net.minecraft.nbt.NBTTagCompound;

/**
 * entities.potionCoreHealthTag (docs/ENTITIES.md). Every tick, for every living entity, Potion Core 1.9's
 * {@code onLivingUpdate} writes the entity's health into its persistent data as a float tag. The health rarely
 * changes, but each write replaces the tag, and with LoliASM's tag maps a put into a large compound rebuilds part of
 * the map. When the tag already holds exactly that float (same bits), the write is skipped: the compound ends up
 * with an equal tag either way.
 */
public final class PotionCoreHealthTag {

    public static final AtomicLong WRITES = new AtomicLong();
    public static final AtomicLong SKIPPED = new AtomicLong();

    private PotionCoreHealthTag() {
    }

    public static void setFloat(NBTTagCompound tag, String key, float value) {
        if (tag.hasKey(key, 5) && Float.floatToRawIntBits(tag.getFloat(key)) == Float.floatToRawIntBits(value)) {
            SKIPPED.incrementAndGet();
            return;
        }
        WRITES.incrementAndGet();
        tag.setFloat(key, value);
    }

    public static String stats() {
        return "potionCoreHealthTag writes=" + WRITES.get() + " skipped=" + SKIPPED.get();
    }
}
