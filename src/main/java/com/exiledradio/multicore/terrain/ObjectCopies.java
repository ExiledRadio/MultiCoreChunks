/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.terrain;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Copies of objects made without their constructors, for worker-side state of other mods' generators.
 * {@link #copyGraph} copies an object and, recursively, every object reachable through its fields that
 * {@code copyType} accepts; everything else is shared (it must be read-only while workers run).
 */
public final class ObjectCopies {

    private static final sun.misc.Unsafe UNSAFE;

    static {
        try {
            Field f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            UNSAFE = (sun.misc.Unsafe) f.get(null);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private ObjectCopies() {
    }

    @SuppressWarnings("unchecked")
    public static <T> T allocate(Class<T> type) {
        try {
            return (T) UNSAFE.allocateInstance(type);
        } catch (InstantiationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A copy of {@code root}; objects {@code copyType} accepts are copied once each (shared structure kept). */
    @SuppressWarnings("unchecked")
    public static <T> T copyGraph(T root, Predicate<Object> copyType) {
        return (T) copy(root, copyType, new IdentityHashMap<>());
    }

    private static Object copyArray(Object o) {
        int n = java.lang.reflect.Array.getLength(o);
        Object c = java.lang.reflect.Array.newInstance(o.getClass().getComponentType(), n);
        System.arraycopy(o, 0, c, 0, n);
        return c;
    }

    private static Object copy(Object o, Predicate<Object> copyType, Map<Object, Object> done) {
        // Enum constants are compared by identity (Better Caves' CavernType): always shared.
        if (o == null || o instanceof Enum || !copyType.test(o)) {
            return o;
        }
        Object known = done.get(o);
        if (known != null) {
            return known;
        }
        if (o.getClass().isArray()) {
            Object c = copyArray(o);
            done.put(o, c);
            if (c instanceof Object[]) {
                Object[] a = (Object[]) c;
                for (int i = 0; i < a.length; i++) {
                    a[i] = copy(a[i], copyType, done);
                }
            }
            return c;
        }
        Object c = allocate(o.getClass());
        done.put(o, c);
        for (Class<?> k = o.getClass(); k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                long off = UNSAFE.objectFieldOffset(f);
                Class<?> t = f.getType();
                if (t == int.class) {
                    UNSAFE.putInt(c, off, UNSAFE.getInt(o, off));
                } else if (t == long.class) {
                    UNSAFE.putLong(c, off, UNSAFE.getLong(o, off));
                } else if (t == boolean.class) {
                    UNSAFE.putBoolean(c, off, UNSAFE.getBoolean(o, off));
                } else if (t == double.class) {
                    UNSAFE.putDouble(c, off, UNSAFE.getDouble(o, off));
                } else if (t == float.class) {
                    UNSAFE.putFloat(c, off, UNSAFE.getFloat(o, off));
                } else if (t == short.class) {
                    UNSAFE.putShort(c, off, UNSAFE.getShort(o, off));
                } else if (t == byte.class) {
                    UNSAFE.putByte(c, off, UNSAFE.getByte(o, off));
                } else if (t == char.class) {
                    UNSAFE.putChar(c, off, UNSAFE.getChar(o, off));
                } else {
                    UNSAFE.putObject(c, off, copy(UNSAFE.getObject(o, off), copyType, done));
                }
            }
        }
        return c;
    }
}
