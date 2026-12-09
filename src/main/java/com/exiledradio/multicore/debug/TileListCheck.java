/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package com.exiledradio.multicore.debug;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.mixin.workers.WorldgenThreadTilesAccessor;
import com.exiledradio.multicore.population.WorldgenThread;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

/**
 * A world's tile list (tickable, added, to be removed) that logs, with the stack, every structural change made off
 * the server thread while the server is not parked for that thread, and (tickable only) one the server makes inside
 * its tile loop other than the loop's own removals: the ConcurrentModificationException in World.updateEntities.
 * Such an add or remove is deferred to the world's next entity tick, so the loop survives it.
 */
public final class TileListCheck extends ArrayList<TileEntity> {

    private static final Map<String, AtomicInteger> SITES = new ConcurrentHashMap<>();
    private static final AtomicInteger LOGGED = new AtomicInteger();

    private final transient World world;
    private final transient String name;
    private final transient boolean tickable;
    /** Deferred changes: {true, tile} adds, {false, tile} removes; applied at the world's next entity tick. */
    private final transient ConcurrentLinkedQueue<Object[]> deferred = new ConcurrentLinkedQueue<>();

    private TileListCheck(World world, String name, boolean tickable, Collection<TileEntity> from) {
        super(from);
        this.world = world;
        this.name = name;
        this.tickable = tickable;
    }

    /** Server thread, HEAD of World.updateEntities: puts the checking lists on the world, applies deferred changes. */
    public static void install(World world) {
        WorldgenThreadTilesAccessor a = (WorldgenThreadTilesAccessor) world;
        if (!(a.multicore$tickable() instanceof TileListCheck)) {
            a.multicore$setTickable(new TileListCheck(world, "tickable", true, a.multicore$tickable()));
        }
        if (!(a.multicore$added() instanceof TileListCheck)) {
            a.multicore$setAdded(new TileListCheck(world, "added", false, a.multicore$added()));
        }
        if (!(a.multicore$toRemove() instanceof TileListCheck)) {
            a.multicore$setToRemove(new TileListCheck(world, "to be removed", false, a.multicore$toRemove()));
        }
        ((TileListCheck) a.multicore$tickable()).drain();
        ((TileListCheck) a.multicore$added()).drain();
        ((TileListCheck) a.multicore$toRemove()).drain();
    }

    private void drain() {
        Object[] op;
        while ((op = deferred.poll()) != null) {
            if ((Boolean) op[0]) {
                super.add((TileEntity) op[1]);
            } else {
                super.remove(op[1]);
            }
        }
    }

    /** inLoop: the server's own tile loop makes this change (its iterator's remove, the removal prelude). */
    private boolean check(String op, boolean inLoop) {
        boolean server = WorldgenThread.onServerThread();
        boolean loop = ((WorldgenThreadTilesAccessor) world).multicore$processing();
        if (server && (!tickable || !loop || inLoop)) {
            return false;
        }
        if (!server && WorldgenThread.parkedForThisThread()) {
            // The server is parked for this thread: tick end, or a wait (its tile loop's flag routes the change).
            return false;
        }
        Throwable t = new Throwable(name + " tile list " + op + " on " + Thread.currentThread().getName()
                + (loop ? " during the tile loop" : "") + "; " + WorldgenThread.debugState());
        StringBuilder key = new StringBuilder(name).append(op).append(server).append(loop);
        StackTraceElement[] st = t.getStackTrace();
        for (int i = 2; i < Math.min(st.length, 14); i++) {
            key.append('|').append(st[i]);
        }
        int n = SITES.computeIfAbsent(key.toString(), k -> new AtomicInteger()).incrementAndGet();
        if (n == 1 && LOGGED.incrementAndGet() <= 60) {
            Log.LOGGER.error("Multi-Core tile list check: dimension {}", world.provider.getDimension(), t);
        }
        return true;
    }

    /** Off-thread or in-loop changes seen, by site. */
    public static String stats() {
        if (SITES.isEmpty()) {
            return "tile list check: no off-thread or in-loop changes";
        }
        int total = 0;
        for (AtomicInteger i : SITES.values()) {
            total += i.get();
        }
        return "tile list check: " + total + " off-thread or in-loop changes at " + SITES.size() + " sites (stacks logged)";
    }

    @Override
    public boolean add(TileEntity e) {
        if (check("add", false)) {
            deferred.add(new Object[] {true, e});
            return true;
        }
        return super.add(e);
    }

    @Override
    public void add(int index, TileEntity e) {
        check("add", false);
        super.add(index, e);
    }

    @Override
    public boolean addAll(Collection<? extends TileEntity> c) {
        if (check("addAll", false)) {
            for (TileEntity e : c) {
                deferred.add(new Object[] {true, e});
            }
            return !c.isEmpty();
        }
        return super.addAll(c);
    }

    @Override
    public TileEntity remove(int index) {
        check("remove", true);
        return super.remove(index);
    }

    @Override
    public boolean remove(Object o) {
        if (check("remove", false)) {
            deferred.add(new Object[] {false, o});
            return true;
        }
        return super.remove(o);
    }

    @Override
    public boolean removeAll(Collection<?> c) {
        check("removeAll", true);
        return super.removeAll(c);
    }

    @Override
    public boolean removeIf(Predicate<? super TileEntity> filter) {
        check("removeIf", true);
        return super.removeIf(filter);
    }

    @Override
    public void clear() {
        check("clear", false);
        super.clear();
    }
}
