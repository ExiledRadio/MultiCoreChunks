/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.compat.potioncore;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import com.exiledradio.multicore.compat.potioncore.PotionCoreHealthTag;

import net.minecraft.nbt.NBTTagCompound;

/** entities.potionCoreHealthTag: see {@link PotionCoreHealthTag}. Potion Core 1.9 only. */
@Mixin(targets = "com.tmtravlr.potioncore.PotionCoreEventHandler", remap = false)
public abstract class PotionCoreEventHandlerMixin {

    @Redirect(method = "onLivingUpdate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/nbt/NBTTagCompound;func_74776_a(Ljava/lang/String;F)V"))
    private static void multicore$setFloat(NBTTagCompound tag, String key, float value) {
        PotionCoreHealthTag.setFloat(tag, key, value);
    }
}
