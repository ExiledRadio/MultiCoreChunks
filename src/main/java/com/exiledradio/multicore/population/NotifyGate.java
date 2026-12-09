package com.exiledradio.multicore.population;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.ChunkProviderServer;

/**
 * population.skipUngeneratedNotify. A block placed with updates tells its six neighbors ({@code World.neighborChanged},
 * and {@code observedNeighborChanged} for observers); each reads the neighbor's block, and a neighbor in a chunk that
 * was never generated makes 1.12 generate that chunk on the spot, and populate it and what its arrival completes: a
 * structure built during population (Roguelike Dungeons, Ice and Fire caves, Defiled Lands) drags in every chunk its
 * walls touch. A chunk never generated holds no block that could react, so with this on the notice is skipped there;
 * the chunk is generated later, when it is needed, from the same terrain. Chunks that exist (loaded or saved) are
 * told as vanilla tells them.
 */
public final class NotifyGate {

    public static long skipped;

    private NotifyGate() {
    }

    public static boolean skip(World world, BlockPos pos) {
        if (world.isRemote || !(world instanceof WorldServer)) {
            return false;
        }
        int cx = pos.getX() >> 4;
        int cz = pos.getZ() >> 4;
        ChunkProviderServer provider = ((WorldServer) world).getChunkProvider();
        if (provider.getLoadedChunk(cx, cz) != null || provider.isChunkGeneratedAt(cx, cz)) {
            return false;
        }
        if (!world.getMinecraftServer().isCallingFromMinecraftThread()) {
            return false;
        }
        skipped++;
        return true;
    }

    public static String stats() {
        return "skipUngeneratedNotify skipped=" + skipped;
    }
}
