/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.qualitytools;

import java.util.Collection;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.exiledradio.multicore.compat.qualitytools.QualityToolsModifiers;

import net.minecraft.entity.ai.attributes.AttributeModifier;
import net.minecraft.entity.ai.attributes.IAttributeInstance;

/** entities.qualityToolsModifiers: see {@link QualityToolsModifiers}. Quality Tools 1.0.7 only. */
@Mixin(targets = "com.tmtravlr.qualitytools.CommonEventHandler", remap = false)
public abstract class CommonEventHandlerMixin {

    @Redirect(method = "onLivingUpdate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/ai/attributes/IAttributeInstance;func_111122_c()Ljava/util/Collection;"))
    private static Collection<AttributeModifier> multicore$byName(IAttributeInstance attribute) {
        return QualityToolsModifiers.modifiers(attribute, QualityToolsModifiers.vanilla(attribute)
                ? ((ModifiableAttributeInstanceAccessor) attribute).multicore$byName() : null);
    }
}
