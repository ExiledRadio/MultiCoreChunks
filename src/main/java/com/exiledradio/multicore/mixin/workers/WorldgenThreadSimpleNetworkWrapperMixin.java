/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.workers;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.population.GeneratorGuard;

import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;

/**
 * worldgen.thread: FML's packet channels are not thread-safe. A packet two threads build at once damages the channel for
 * the rest of the session, so a mod that sends one while land generates waits for the server thread's safe point.
 */
@Mixin(value = SimpleNetworkWrapper.class, remap = false)
public abstract class WorldgenThreadSimpleNetworkWrapperMixin {

    @Inject(method = {
            "sendToAll(Lnet/minecraftforge/fml/common/network/simpleimpl/IMessage;)V",
            "sendTo(Lnet/minecraftforge/fml/common/network/simpleimpl/IMessage;Lnet/minecraft/entity/player/EntityPlayerMP;)V",
            "sendToAllAround(Lnet/minecraftforge/fml/common/network/simpleimpl/IMessage;Lnet/minecraftforge/fml/common/network/NetworkRegistry$TargetPoint;)V",
            "sendToAllTracking(Lnet/minecraftforge/fml/common/network/simpleimpl/IMessage;Lnet/minecraftforge/fml/common/network/NetworkRegistry$TargetPoint;)V",
            "sendToAllTracking(Lnet/minecraftforge/fml/common/network/simpleimpl/IMessage;Lnet/minecraft/entity/Entity;)V",
            "sendToDimension(Lnet/minecraftforge/fml/common/network/simpleimpl/IMessage;I)V"}, at = @At("HEAD"))
    private void multicore$send(CallbackInfo ci) {
        GeneratorGuard.modPacket();
    }

    /** The packet a mod builds itself to send goes through the same channel. */
    @Inject(method = "getPacketFrom", at = @At("HEAD"))
    private void multicore$build(CallbackInfoReturnable<?> cir) {
        GeneratorGuard.modPacket();
    }
}
