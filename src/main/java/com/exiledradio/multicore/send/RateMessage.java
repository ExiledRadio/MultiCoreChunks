/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.send;

import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;

/** Client to server: how many new chunks per tick this client takes in without falling behind (chunks.sendPacing). */
public final class RateMessage implements IMessage {

    float chunksPerTick;

    public RateMessage() {
    }

    public RateMessage(float chunksPerTick) {
        this.chunksPerTick = chunksPerTick;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        chunksPerTick = buf.readFloat();
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeFloat(chunksPerTick);
    }

    public static final class Handler implements IMessageHandler<RateMessage, IMessage> {

        @Override
        public IMessage onMessage(RateMessage m, MessageContext ctx) {
            EntityPlayerMP player = ctx.getServerHandler().player;
            float rate = m.chunksPerTick;
            if (player != null && !Float.isNaN(rate)) {
                player.getServerWorld().addScheduledTask(() -> ChunkSendPacer.setRate(player, rate));
            }
            return null;
        }
    }
}
