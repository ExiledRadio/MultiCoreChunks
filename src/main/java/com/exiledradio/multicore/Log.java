/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/** The logger, in a class of its own: coremod-time code must not load the @Mod class (it references game classes). */
public final class Log {

    public static final Logger LOGGER = LogManager.getLogger("Multi-Core");

    private Log() {
    }
}
