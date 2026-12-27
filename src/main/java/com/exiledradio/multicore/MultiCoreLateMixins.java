/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore;

import java.util.List;

import zone.rong.mixinbooter.ILateMixinLoader;

/** Mixins on other mods' classes: registered late, once those mods are on the class path, and only if present. */
public class MultiCoreLateMixins implements ILateMixinLoader {

    @Override
    public List<String> getMixinConfigs() {
        return LateCompat.configs();
    }
}
