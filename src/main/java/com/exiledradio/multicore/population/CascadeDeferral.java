package com.exiledradio.multicore.population;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Set;

import com.exiledradio.multicore.Log;

import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;

/**
 * population.deferCascades. A mod populating one chunk often writes into a neighbor that does not exist yet; 1.12 then
 * generates that neighbor on the spot and, in {@code Chunk.populate(provider, generator)}, populates it and any
 * neighbor its arrival completes, inside the first population, which can chain on for seconds. With this on, the
 * neighbor still gets its terrain at once (the structure is built the same), but the population check its arrival
 * starts is queued here and run on a later tick within a time budget: the same check (vanilla's, on the chunk as it
 * is then), outside any other population. A queued chunk that unloads first is checked again when it next loads, as
 * vanilla does for every loaded chunk.
 */
public final class CascadeDeferral {

    /** Server-thread population depth (Chunk.populate(generator) entered and not left). */
    private static int depth;
    private static final ArrayDeque<Entry> QUEUE = new ArrayDeque<>();
    private static final Set<Entry> QUEUED = new HashSet<>();
    private static final long BUDGET_NANOS = 15_000_000L;

    public static long deferred;
    public static long ran;
    public static long gone;
    public static int maxQueued;

    private CascadeDeferral() {
    }

    public static void enter() {
        depth++;
    }

    public static void leave() {
        if (depth > 0) {
            depth--;
        }
    }

    /** Whether this population check, asked for while another population runs, goes to the queue (true) instead. */
    public static boolean defer(Chunk chunk) {
        if (depth == 0 || !(chunk.getWorld() instanceof WorldServer)) {
            return false;
        }
        WorldServer world = (WorldServer) chunk.getWorld();
        if (!world.getMinecraftServer().isCallingFromMinecraftThread()) {
            return false;
        }
        Entry e = new Entry(world, chunk.x, chunk.z);
        if (QUEUED.add(e)) {
            QUEUE.add(e);
            deferred++;
            maxQueued = Math.max(maxQueued, QUEUE.size());
        }
        return true;
    }

    /** End of each server tick: run queued checks, oldest first, for up to the budget (at least one). */
    public static void drain() {
        depth = 0; // a population that threw never left
        if (QUEUE.isEmpty()) {
            return;
        }
        long end = System.nanoTime() + BUDGET_NANOS;
        do {
            Entry e = QUEUE.poll();
            QUEUED.remove(e);
            ChunkProviderServer provider = e.world.getChunkProvider();
            Chunk chunk = provider.getLoadedChunk(e.x, e.z);
            if (chunk == null) {
                gone++;
                continue;
            }
            ran++;
            chunk.populate(provider, provider.chunkGenerator);
        } while (!QUEUE.isEmpty() && System.nanoTime() < end);
    }

    /** A world unloading: its queued checks go (its chunks are checked again on load). */
    public static void forget(WorldServer world) {
        QUEUE.removeIf(e -> e.world == world);
        QUEUED.removeIf(e -> e.world == world);
    }

    public static String stats() {
        return "deferCascades deferred=" + deferred + " ran=" + ran + " unloadedFirst=" + gone + " queued=" + QUEUE.size()
                + " maxQueued=" + maxQueued;
    }

    public static void logStats() {
        Log.LOGGER.info("Multi-Core {}", stats());
    }

    private static final class Entry {
        final WorldServer world;
        final int x;
        final int z;

        Entry(WorldServer world, int x, int z) {
            this.world = world;
            this.x = x;
            this.z = z;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Entry && ((Entry) o).world == world && ((Entry) o).x == x && ((Entry) o).z == z;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(world) * 31 + Long.hashCode(ChunkPos.asLong(x, z));
        }
    }
}
