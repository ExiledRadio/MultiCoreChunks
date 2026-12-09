/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.qualitytools;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import com.exiledradio.multicore.Log;

import net.minecraft.entity.ai.attributes.AttributeModifier;
import net.minecraft.entity.ai.attributes.IAttributeInstance;
import net.minecraft.entity.ai.attributes.ModifiableAttributeInstance;

/**
 * entities.qualityToolsModifiers (docs/ENTITIES.md). Every 7 ticks, for every living entity,
 * Quality Tools 1.0.7's {@code CommonEventHandler.onLivingUpdate} walks every attribute's {@code getModifiers()} (a
 * fresh HashSet of all modifiers, per attribute) only to keep the ones named "qualitytools". A vanilla
 * {@code ModifiableAttributeInstance} already keeps its modifiers by name, so the handler is handed that set
 * instead (read-only): the same modifiers (the loop only reads them), without copying every modifier of every attribute.
 */
public final class QualityToolsModifiers {

    public static boolean verify;
    public static final AtomicLong CALLS = new AtomicLong();
    public static final AtomicLong FALLBACK = new AtomicLong();
    public static final AtomicLong MISMATCHES = new AtomicLong();

    private QualityToolsModifiers() {
    }

    /** What the handler's loop gets in place of {@code attribute.getModifiers()}. */
    public static Collection<AttributeModifier> modifiers(IAttributeInstance attribute, Map<String, Set<AttributeModifier>> byName) {
        CALLS.incrementAndGet();
        if (byName == null) {
            FALLBACK.incrementAndGet();
            return attribute.getModifiers();
        }
        Set<AttributeModifier> own = byName.get("qualitytools");
        // The handler's loop only reads the collection (it fills a multimap of its own), so the set itself is handed over,
        // read-only.
        Collection<AttributeModifier> result = own == null ? Collections.<AttributeModifier>emptySet() : Collections.unmodifiableSet(own);
        if (verify) {
            Set<AttributeModifier> expect = new HashSet<>();
            for (AttributeModifier m : attribute.getModifiers()) {
                if (m.getName().equals("qualitytools")) {
                    expect.add(m);
                }
            }
            if (!expect.equals(new HashSet<>(result)) && MISMATCHES.incrementAndGet() <= 10) {
                Log.LOGGER.warn("Multi-Core qualityToolsModifiers mismatch on {}: {} vs {}", attribute.getAttribute().getName(), result, expect);
            }
        }
        return result;
    }

    public static boolean vanilla(IAttributeInstance attribute) {
        return attribute.getClass() == ModifiableAttributeInstance.class;
    }

    public static String stats() {
        return "qualityToolsModifiers calls=" + CALLS.get() + " fallback=" + FALLBACK.get() + " mismatched=" + MISMATCHES.get()
                + (verify ? " (verified)" : "");
    }
}
