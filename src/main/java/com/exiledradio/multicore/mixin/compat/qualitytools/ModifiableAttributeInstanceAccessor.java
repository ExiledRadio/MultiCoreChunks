/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.qualitytools;

import java.util.Map;
import java.util.Set;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.entity.ai.attributes.AttributeModifier;
import net.minecraft.entity.ai.attributes.ModifiableAttributeInstance;

@Mixin(ModifiableAttributeInstance.class)
public interface ModifiableAttributeInstanceAccessor {

    @Accessor("mapByName")
    Map<String, Set<AttributeModifier>> multicore$byName();
}
