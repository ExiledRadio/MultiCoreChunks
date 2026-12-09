/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.debug;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.Arrays;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * The current thread's stack as a lazy stream, innermost frame first. On Java 9+ (Cleanroom) it is StackWalker,
 * reached through method handles so the jar still compiles for Java 8; on Java 8 (Forge) it is a captured stack
 * trace. This class's own frames are in com.exiledradio.multicore.debug, which every caller already skips.
 */
public final class Stacks {

    private static final MethodHandle WALK;
    private static final MethodHandle TO_ELEMENT;

    static {
        MethodHandle walk = null;
        MethodHandle toElement = null;
        try {
            Class<?> walker = Class.forName("java.lang.StackWalker");
            Class<?> frame = Class.forName("java.lang.StackWalker$StackFrame");
            MethodHandles.Lookup l = MethodHandles.publicLookup();
            Object instance = l.findStatic(walker, "getInstance", MethodType.methodType(walker)).invoke();
            walk = l.findVirtual(walker, "walk", MethodType.methodType(Object.class, Function.class)).bindTo(instance);
            toElement = l.findVirtual(frame, "toStackTraceElement", MethodType.methodType(StackTraceElement.class));
        } catch (Throwable t) {
            walk = null;
            toElement = null;
        }
        WALK = walk;
        TO_ELEMENT = toElement;
    }

    private Stacks() {
    }

    @SuppressWarnings("unchecked")
    public static <T> T walk(Function<Stream<StackTraceElement>, T> fn) {
        if (WALK == null) {
            return fn.apply(Arrays.stream(new Throwable().getStackTrace()));
        }
        Function<Stream<Object>, Object> adapter = s -> fn.apply(s.map(Stacks::element));
        try {
            return (T) WALK.invoke(adapter);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void forEach(java.util.function.Consumer<StackTraceElement> action) {
        walk(s -> {
            s.forEach(action);
            return null;
        });
    }

    private static StackTraceElement element(Object frame) {
        try {
            return (StackTraceElement) TO_ELEMENT.invoke(frame);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new IllegalStateException(t);
        }
    }
}
