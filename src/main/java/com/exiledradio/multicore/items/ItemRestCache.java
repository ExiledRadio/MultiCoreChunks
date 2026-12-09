/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.items;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.GetCollisionBoxesEvent;

/**
 * entities.itemRestCache (docs/ENTITIES.md). Every tick an item calls vanilla's {@code pushOutOfBlocks}, which first
 * asks {@code World.collidesWithAnyBlock} over the item's box padded by a block on every side (about 64 block reads):
 * for an item lying on the ground the answer is "no" and the method returns false having changed nothing. That
 * answer can only change if the item's box changes or a block near it does. So after a "no", the item keeps its box
 * and the chunks within two blocks of it (the padding, plus a block for shapes that read their neighbors, like
 * fences) with each chunk's change counter. While the box is the same, every one of those chunks is the same loaded
 * chunk object and none of their counters moved, the next call returns false without the scan.
 *
 * <p>A chunk's counter moves on {@code Chunk.setBlockState} (every block change in a loaded world goes through it:
 * players, pistons, explosions, fluids, mods), on block entities added or removed, and on
 * {@code World.notifyBlockUpdate} (what mods call when a block entity's data changes what the block is). An unloaded
 * or reloaded chunk is a different object (or none), which counts as a change. Off when a mod listens to Forge's
 * {@code GetCollisionBoxesEvent} (which can add boxes the blocks don't have), unless the listener is one read to do
 * nothing for an entity-less check ({@link #NULL_ENTITY_NO_OPS}).
 */
public final class ItemRestCache {

    public static long hits;
    public static long misses;
    public static long mismatches;
    private static Boolean eventFree;

    private ItemRestCache() {
    }

    /** Per item: its box and the chunks (with their counters) last time the check said "no". */
    public static final class State {
        double minX, minY, minZ, maxX, maxY, maxZ;
        Chunk[] chunks = new Chunk[4];
        int[] counts = new int[4];
        int n = -1;
    }

    /**
     * GetCollisionBoxesEvent listeners read to do nothing when the event has no entity ({@code collidesWithAnyBlock}
     * posts it with none): class, method, mod id, mod version. Any other listener turns the cache off.
     */
    private static final String[][] NULL_ENTITY_NO_OPS = {
            // Fish's Undead Rising: only for its Wendigo (off the ground) and flying mobs
            {"com.Fishmod.mod_LavaCow.util.ModEventHandler", "onCollidBox", "mod_lavacow", "1.4.2"},
            // iChunUtil world portals: returns at once when the entity is null
            {"me.ichun.mods.ichunutil.common.module.worldportals.common.core.EventHandlerWorldPortal", "onGetCollisionBoxesEvent",
                    "ichunutil", "1.12.2-7.2.2"},
    };

    private static boolean eventFree() {
        if (eventFree == null) {
            net.minecraftforge.fml.common.eventhandler.IEventListener[] listeners =
                    new GetCollisionBoxesEvent(null, null, new AxisAlignedBB(0, 0, 0, 0, 0, 0), new java.util.ArrayList<>())
                            .getListenerList().getListeners(busId());
            boolean free = true;
            int known = 0;
            for (net.minecraftforge.fml.common.eventhandler.IEventListener l : listeners) {
                if (l instanceof net.minecraftforge.fml.common.eventhandler.EventPriority) {
                    continue; // priority markers the bus keeps in the list
                }
                if (knownNoOp(l.toString())) {
                    known++;
                } else {
                    free = false;
                    Log.LOGGER.info("Multi-Core itemRestCache: GetCollisionBoxesEvent listener not known to ignore entity-less checks: {}", l);
                }
            }
            eventFree = free;
            Log.LOGGER.info("Multi-Core itemRestCache: {} ({} known listeners)", free ? "on" : "off", known);
        }
        return eventFree;
    }

    private static boolean knownNoOp(String listener) {
        for (String[] k : NULL_ENTITY_NO_OPS) {
            if (listener.startsWith("ASM: ") && listener.contains(k[0] + "@") && listener.contains(" " + k[1] + "(")) {
                net.minecraftforge.fml.common.ModContainer mod = net.minecraftforge.fml.common.Loader.instance().getIndexedModList().get(k[2]);
                if (mod != null && k[3].equals(mod.getVersion())) {
                    return true;
                }
                Log.LOGGER.info("Multi-Core itemRestCache: {} {} is not the version read ({})", k[2],
                        mod == null ? "missing" : mod.getVersion(), k[3]);
            }
        }
        return false;
    }

    private static int busId() {
        try {
            java.lang.reflect.Field f = net.minecraftforge.fml.common.eventhandler.EventBus.class.getDeclaredField("busID");
            f.setAccessible(true);
            return f.getInt(MinecraftForge.EVENT_BUS);
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    /** In place of {@code item.pushOutOfBlocks(x, y, z)} in {@code EntityItem.onUpdate}. */
    public static boolean pushOutOfBlocks(EntityItem item, State s, double x, double y, double z, java.util.function.BooleanSupplier vanilla) {
        World world = item.world;
        if (world.isRemote || !eventFree()) {
            return vanilla.getAsBoolean();
        }
        AxisAlignedBB bb = item.getEntityBoundingBox();
        if (s.n >= 0 && same(s, bb) && unchanged(world, s)) {
            hits++;
            if (MultiCoreConfig.verifyItemRestCache && world.collidesWithAnyBlock(bb) && ++mismatches <= 10) {
                Log.LOGGER.warn("Multi-Core itemRestCache mismatch: {} at {} collides", item, bb);
            }
            return false;
        }
        misses++;
        boolean pushed = vanilla.getAsBoolean();
        if (pushed) {
            s.n = -1;
        } else {
            remember(world, s, item.getEntityBoundingBox());
        }
        return pushed;
    }

    private static boolean same(State s, AxisAlignedBB bb) {
        return bb.minX == s.minX && bb.minY == s.minY && bb.minZ == s.minZ && bb.maxX == s.maxX && bb.maxY == s.maxY && bb.maxZ == s.maxZ;
    }

    private static boolean unchanged(World world, State s) {
        for (int i = 0; i < s.n; i++) {
            Chunk c = s.chunks[i];
            Chunk now = world.getChunkProvider().getLoadedChunk(c.x, c.z);
            if (now != c || ((ChunkChanges) c).multicore$changes() != s.counts[i]) {
                return false;
            }
        }
        return true;
    }

    private static void remember(World world, State s, AxisAlignedBB bb) {
        int x0 = (MathHelper.floor(bb.minX) - 2) >> 4;
        int x1 = (MathHelper.ceil(bb.maxX) + 2) >> 4;
        int z0 = (MathHelper.floor(bb.minZ) - 2) >> 4;
        int z1 = (MathHelper.ceil(bb.maxZ) + 2) >> 4;
        if ((x1 - x0 + 1) * (z1 - z0 + 1) > 4) {
            s.n = -1;
            return;
        }
        int n = 0;
        for (int cx = x0; cx <= x1; cx++) {
            for (int cz = z0; cz <= z1; cz++) {
                Chunk c = world.getChunkProvider().getLoadedChunk(cx, cz);
                if (c == null) {
                    s.n = -1; // an unloaded chunk counts as a collision for vanilla; don't remember around one
                    return;
                }
                s.chunks[n] = c;
                s.counts[n] = ((ChunkChanges) c).multicore$changes();
                n++;
            }
        }
        s.minX = bb.minX;
        s.minY = bb.minY;
        s.minZ = bb.minZ;
        s.maxX = bb.maxX;
        s.maxY = bb.maxY;
        s.maxZ = bb.maxZ;
        s.n = n;
    }

    public static void blockUpdate(World world, net.minecraft.util.math.BlockPos pos) {
        Chunk c = world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
        if (c != null) {
            ((ChunkChanges) c).multicore$changed();
        }
    }

    public static String stats() {
        return "itemRestCache hits=" + hits + " misses=" + misses + " mismatched=" + mismatches
                + (MultiCoreConfig.verifyItemRestCache ? " (verified)" : "");
    }
}
