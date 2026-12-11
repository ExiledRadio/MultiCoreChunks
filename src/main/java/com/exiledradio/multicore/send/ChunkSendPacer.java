/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.send;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;

/**
 * chunks.sendPacing: a chunk's first send to a player waits while that player's allowance for the tick is spent, as
 * 1.20.2 paces chunk sending by what the client says it can take. The client reports a rate (chunks per tick, from
 * how long its main thread spends on each chunk and how many sections wait to be built, see ChunkRateClient); each
 * tick adds the rate to the player's allowance. Held chunks stay in 1.12's pending list, which is sorted nearest
 * first, so the nearest go when allowance returns. A held chunk is not marked sent, so no block, entity or tile
 * entity update reaches the client before it. Players whose client does not report get chunks.sendRateUnreported
 * (0: unpaced, as vanilla). Server thread only.
 */
public final class ChunkSendPacer {

    private static final class State {
        double rate;
        double allowance;
        boolean reported;
    }

    private static final Map<EntityPlayerMP, State> STATES = new WeakHashMap<>();
    public static SimpleNetworkWrapper channel;
    public static long held;
    public static long sent;
    private static boolean logged;

    private ChunkSendPacer() {
    }

    /** preInit, both sides: the channel the client reports on. */
    public static void init() {
        channel = NetworkRegistry.INSTANCE.newSimpleChannel("multicore");
        channel.registerMessage(RateMessage.Handler.class, RateMessage.class, 0, Side.SERVER);
        if (MultiCoreConfig.sendPacing) {
            MinecraftForge.EVENT_BUS.register(new Ticker());
        }
    }

    public static final class Ticker {
        @SubscribeEvent
        public void tick(TickEvent.ServerTickEvent e) {
            if (e.phase != TickEvent.Phase.START) {
                return;
            }
            for (State s : STATES.values()) {
                s.allowance = Math.min(s.allowance + s.rate, Math.max(1.0, s.rate));
            }
        }
    }

    static void setRate(EntityPlayerMP player, float rate) {
        if (!MultiCoreConfig.sendPacing) {
            return;
        }
        State s = STATES.computeIfAbsent(player, p -> new State());
        s.rate = Math.max(0.25, Math.min(128.0, rate));
        s.reported = true;
        if (!logged) {
            logged = true;
            Log.LOGGER.info("Multi-Core: chunk sends paced by the client's rate (chunks.sendPacing), first rate {} per tick",
                    String.format("%.1f", s.rate));
        }
    }

    private static State state(EntityPlayerMP p) {
        State s = STATES.get(p);
        if (s == null && MultiCoreConfig.sendRateUnreported > 0) {
            s = new State();
            s.rate = MultiCoreConfig.sendRateUnreported;
            s.allowance = s.rate;
            STATES.put(p, s);
        }
        return s;
    }

    /** True when the first send of a chunk to these players should wait; otherwise charges each one chunk. */
    public static boolean holdFirstSend(List<EntityPlayerMP> players) {
        if (!MultiCoreConfig.sendPacing || players.isEmpty()) {
            return false;
        }
        for (EntityPlayerMP p : players) {
            State s = state(p);
            if (s != null && s.allowance < 1.0) {
                held++;
                return true;
            }
        }
        for (EntityPlayerMP p : players) {
            State s = STATES.get(p);
            if (s != null) {
                s.allowance -= 1.0;
            }
        }
        sent++;
        return false;
    }

    public static String stats() {
        StringBuilder b = new StringBuilder("chunk send pacing: sent ").append(sent).append(", held ").append(held).append(" times");
        for (Map.Entry<EntityPlayerMP, State> e : STATES.entrySet()) {
            b.append(", ").append(e.getKey().getName()).append(' ').append(String.format("%.1f", e.getValue().rate))
                    .append(e.getValue().reported ? "/tick" : "/tick (unreported)");
        }
        return b.toString();
    }
}
