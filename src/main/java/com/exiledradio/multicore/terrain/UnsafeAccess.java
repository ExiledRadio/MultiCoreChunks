/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.terrain;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;

/**
 * sun.misc.Unsafe through method handles. The jar is compiled with --release 8, which hides sun.misc from the
 * compiler, but the class is there at run time on Java 8 (Forge) and on Java 21+ (Cleanroom, jdk.unsupported).
 * Used only to set up worker copies, never per block.
 */
final class UnsafeAccess {

    private static final Object UNSAFE;
    private static final MethodHandle ALLOCATE;
    private static final MethodHandle OFFSET;
    private static final MethodHandle[] GET = new MethodHandle[9];
    private static final MethodHandle[] PUT = new MethodHandle[9];
    private static final Class<?>[] TYPES = {int.class, long.class, boolean.class, double.class, float.class,
            short.class, byte.class, char.class, Object.class};
    private static final String[] NAMES = {"Int", "Long", "Boolean", "Double", "Float", "Short", "Byte", "Char",
            "Object"};

    static {
        try {
            Class<?> k = Class.forName("sun.misc.Unsafe");
            Field f = k.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            UNSAFE = f.get(null);
            MethodHandles.Lookup l = MethodHandles.publicLookup();
            ALLOCATE = l.findVirtual(k, "allocateInstance", MethodType.methodType(Object.class, Class.class))
                    .bindTo(UNSAFE);
            OFFSET = l.findVirtual(k, "objectFieldOffset", MethodType.methodType(long.class, Field.class))
                    .bindTo(UNSAFE);
            for (int i = 0; i < TYPES.length; i++) {
                GET[i] = l.findVirtual(k, "get" + NAMES[i],
                        MethodType.methodType(TYPES[i], Object.class, long.class)).bindTo(UNSAFE);
                PUT[i] = l.findVirtual(k, "put" + NAMES[i],
                        MethodType.methodType(void.class, Object.class, long.class, TYPES[i])).bindTo(UNSAFE);
            }
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private UnsafeAccess() {
    }

    static Object allocateInstance(Class<?> type) throws InstantiationException {
        try {
            return ALLOCATE.invoke(type);
        } catch (InstantiationException | RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** Copies instance field {@code f} from {@code from} to {@code to}, raw; object fields go through {@code map}. */
    static void copyField(Field f, Object from, Object to, java.util.function.UnaryOperator<Object> map) {
        try {
            long off = (long) OFFSET.invoke(f);
            Class<?> t = f.getType();
            int i = 8;
            for (int j = 0; j < 8; j++) {
                if (TYPES[j] == t) {
                    i = j;
                    break;
                }
            }
            Object v = GET[i].invoke(from, off);
            PUT[i].invoke(to, off, i == 8 ? map.apply(v) : v);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }
}
