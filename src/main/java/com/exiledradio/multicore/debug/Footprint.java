package com.exiledradio.multicore.debug;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.exiledradio.multicore.Log;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

/**
 * debug.footprint (P6 step 0, tests only). While a chunk populates on the server thread, records what the population
 * touches, per generator: the innermost frame that is not Minecraft,
 * Forge, Java or a known pass-through hook (Caves &amp; Cliffs' ore hook, Backport Core's gates). The populating
 * chunk's area is the 2x2 chunks from it (blocks x..x+31, z..z+31); nested populations use the innermost one.
 * In-area block writes are sampled (one in 64 is attributed); everything else is attributed every time: reads and
 * writes outside the area (with the furthest distance in chunks), chunks loaded or generated, entities spawned,
 * tile entities set, scheduled ticks, world saved data asked for. Logged as a table at server stop.
 */
public final class Footprint {

    private static final int SAMPLE = 64;

    private static final class Area {
        final World world;
        final int x0;
        final int z0;

        Area(World world, int cx, int cz) {
            this.world = world;
            this.x0 = cx << 4;
            this.z0 = cz << 4;
        }

        /** Chunks outside the 2x2 (0 = inside). */
        int distance(BlockPos pos) {
            int cx = pos.getX() >> 4;
            int cz = pos.getZ() >> 4;
            int ax = x0 >> 4;
            int az = z0 >> 4;
            int dx = cx < ax ? ax - cx : cx > ax + 1 ? cx - ax - 1 : 0;
            int dz = cz < az ? az - cz : cz > az + 1 ? cz - az - 1 : 0;
            return Math.max(dx, dz);
        }
    }

    public static final class Row {
        long populations;
        long writesIn;
        long writesOut;
        long readsOut;
        int maxOut;
        long chunks;
        long entities;
        long tiles;
        long ticks;
        long worldData;
        int farLogged;
    }

    private static final List<Area> STACK = new ArrayList<>();
    private static final Map<String, Row> ROWS = new HashMap<>();
    private static int writeCount;
    private static boolean busy;

    private Footprint() {
    }

    private static boolean active(World world) {
        return !STACK.isEmpty() && !busy && world instanceof WorldServer
                && STACK.get(STACK.size() - 1).world == world
                && ((WorldServer) world).getMinecraftServer().isCallingFromMinecraftThread();
    }

    public static void enter(World world, int cx, int cz) {
        if (world instanceof WorldServer && ((WorldServer) world).getMinecraftServer().isCallingFromMinecraftThread()) {
            STACK.add(new Area(world, cx, cz));
        }
    }

    public static void leave(World world) {
        if (!STACK.isEmpty() && STACK.get(STACK.size() - 1).world == world) {
            STACK.remove(STACK.size() - 1);
        }
    }

    /** Start of each server tick: a population that threw never left. */
    public static void tick() {
        STACK.clear();
    }

    private static Area area() {
        return STACK.get(STACK.size() - 1);
    }

    public static void write(World world, BlockPos pos) {
        if (!active(world)) {
            return;
        }
        int d = area().distance(pos);
        if (d == 0) {
            if (++writeCount % SAMPLE == 0) {
                row().writesIn += SAMPLE;
            }
            return;
        }
        Row r = row();
        r.writesOut++;
        r.maxOut = Math.max(r.maxOut, d);
        if (d > 32 && r.farLogged < 3) {
            r.farLogged++;
            far("write", pos);
        }
    }

    public static void read(World world, BlockPos pos) {
        if (!active(world)) {
            return;
        }
        int d = area().distance(pos);
        if (d == 0) {
            return;
        }
        Row r = row();
        r.readsOut++;
        r.maxOut = Math.max(r.maxOut, d);
        if (d > 32 && r.farLogged < 3) {
            r.farLogged++;
            far("read", pos);
        }
    }

    /** First few accesses more than 32 chunks out, per owner: the position and the stack. */
    private static void far(String kind, BlockPos pos) {
        Area a = area();
        StringBuilder b = new StringBuilder("FOOTPRINT far ").append(kind).append(' ').append(pos)
                .append(" from chunk ").append(a.x0 >> 4).append(',').append(a.z0 >> 4);
        WALKER.forEach(f -> {
            if (b.length() < 4000) {
                b.append(" <- ").append(f.getClassName()).append('.').append(f.getMethodName()).append(':')
                        .append(f.getLineNumber());
            }
        });
        Log.LOGGER.info(b.toString());
    }

    public static void chunk(World world) {
        if (active(world)) {
            row().chunks++;
        }
    }

    public static void entity(World world) {
        if (active(world)) {
            row().entities++;
        }
    }

    public static void tile(World world) {
        if (active(world)) {
            row().tiles++;
        }
    }

    public static void tick(World world) {
        if (active(world)) {
            row().ticks++;
        }
    }

    public static void worldData(World world) {
        if (active(world)) {
            row().worldData++;
        }
    }

    /** One population started (attributed to whoever runs at its first touch is not possible; counted per area). */
    public static void populated() {
        // counted in enter via the generator rows' first touch would need a walk per population; kept as a total
        populations++;
    }

    private static long populations;

    private static final String[] PASS = {"net.minecraft.", "net.minecraftforge.", "java.", "jdk.", "sun.",
            "org.spongepowered.", "com.exiledradio.multicore.", "com.exiledradio.cavesandcliffsbackport.ores.OreHeights",
            "com.exiledradio.backportcore.spacing.", "com.exiledradio.structurespacing.", "git.jbredwards.fluidlogged_api.",
            "com.google.", "it.unimi."};

    private static boolean pass(String c) {
        for (String p : PASS) {
            if (c.startsWith(p)) {
                return true;
            }
        }
        return false;
    }

    private static Row row() {
        busy = true;
        try {
            String owner = owner();
            return ROWS.computeIfAbsent(owner, k -> new Row());
        } finally {
            busy = false;
        }
    }

    private static final StackWalker WALKER = StackWalker.getInstance();

    /**
     * The innermost frame that is not Minecraft, Forge, Java or a pass-through hook: the mod code that made the
     * access (a vanilla feature a mod runs counts as that mod's). A short walk from the top, cheap enough to run on
     * every access outside the area.
     */
    private static String owner() {
        return WALKER.walk(frames -> frames.limit(96).map(StackWalker.StackFrame::getClassName)
                .filter(c -> !pass(c)).findFirst().orElse("minecraft"));
    }

    public static void log() {
        List<Map.Entry<String, Row>> rows = new ArrayList<>(ROWS.entrySet());
        rows.sort((a, b) -> Long.compare(b.getValue().writesIn + b.getValue().readsOut + b.getValue().writesOut,
                a.getValue().writesIn + a.getValue().readsOut + a.getValue().writesOut));
        StringBuilder b = new StringBuilder("Multi-Core footprint (populations ").append(populations).append(")\n");
        b.append("FOOTPRINT owner | writesIn~ | writesOut | readsOut | maxOut | chunksLoaded | entities | tiles | ticks | worldData\n");
        for (Map.Entry<String, Row> e : rows) {
            Row r = e.getValue();
            b.append("FOOTPRINT ").append(e.getKey()).append(" | ").append(r.writesIn).append(" | ").append(r.writesOut)
                    .append(" | ").append(r.readsOut).append(" | ").append(r.maxOut).append(" | ").append(r.chunks)
                    .append(" | ").append(r.entities).append(" | ").append(r.tiles).append(" | ").append(r.ticks)
                    .append(" | ").append(r.worldData).append('\n');
        }
        Log.LOGGER.info(b.toString());
    }
}
