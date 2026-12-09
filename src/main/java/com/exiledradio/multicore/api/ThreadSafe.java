/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares a class safe to run on Multi-Core's worker threads for the listed jobs. Applies to that exact class only:
 * a subclass may override anything, so it must declare itself. Mods that do not want a compile dependency can send
 * an IMC message instead (see {@link MultiCoreAPI}).
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface ThreadSafe {
    Job[] value();
}
