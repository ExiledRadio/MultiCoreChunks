/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.entities;

import java.util.Map;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import net.minecraft.network.datasync.EntityDataManager;

/**
 * entities.dataArray (docs/ENTITIES.md): {@code EntityDataManager.getEntry} looks an entity's synced value up in a
 * {@code HashMap<Integer, DataEntry>} on every {@code get}, several times per entity per tick (2.3% of the Dregora fly
 * bench's slow ticks). The same entries are also kept in an array by id (ids are 0 to 254), filled where vanilla puts (setEntry)
 * into the map, under the same write lock. A lookup reads the array, and falls back to the map for an id the array
 * does not hold, so it returns the same entry object the map would. The map itself is unchanged.
 */
@Mixin(EntityDataManager.class)
public abstract class EntityDataManagerMixin {

    @Unique
    private Object[] multicore$byId = new Object[0];

    @Redirect(method = "setEntry", at = @At(value = "INVOKE", target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"), require = 0)
    private Object multicore$put(Map<Object, Object> map, Object key, Object value) {
        Object old = map.put(key, value);
        if (key instanceof Integer) {
            int id = (Integer) key;
            if (id >= 0 && id < 256) {
                Object[] a = multicore$byId;
                if (id >= a.length) {
                    a = java.util.Arrays.copyOf(a, Math.max(id + 1, Math.min(256, a.length * 2)));
                }
                a[id] = value;
                multicore$byId = a;
            }
        }
        return old;
    }

    @Redirect(method = "getEntry", at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"), require = 0)
    private Object multicore$get(Map<Object, Object> map, Object key) {
        int id = (Integer) key;
        Object[] a = multicore$byId;
        if (id >= 0 && id < a.length) {
            Object e = a[id];
            if (e != null) {
                return e;
            }
        }
        return map.get(key);
    }
}
