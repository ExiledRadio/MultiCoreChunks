package com.exiledradio.multicore.population;

import com.exiledradio.multicore.debug.Stacks;
import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraftforge.fml.common.IWorldGenerator;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * P6.1: one mod world generator run with guards, on the server thread (no threads yet).
 *
 * <p>The generator may touch the 2x2 chunks it populates plus {@code population.guardMargin} chunks around them, only
 * chunks already loaded. Its block writes are journaled (first old state and old tile entity per position). Scheduled
 * ticks, entity spawns, tile entity list adds and block-change notices are held and replayed in their order once it
 * returns. A chunk lookup outside the area (or of a chunk not loaded) or a world data lookup stops it: its writes are
 * undone, held effects dropped, both randoms put back, and it runs again plainly (vanilla). That holds for every
 * generator guarded, whatever any table said about it.
 *
 * <p>{@code debug.verifyGuarded}: every guarded run is undone and the generator runs again plainly; the two are
 * compared (blocks written, tile entities, ticks, spawns, notices). The plain run is the one kept.
 */
public final class GeneratorGuard {

    /**
     * The generators that were identical guarded and plain on the P6.1 Dregora flies (G2v and the plain-vs-plain
     * control G2c, about 1,400-1,500 calls each), with no escape. A starting list only: the guard still checks each one
     * every call. See docs/P6.
     */
    public static final String DEFAULT_LIST = "artifacts.common.worldgen.WorldGenUndergroundChest,cd4017be.api.recipes.OreGenHandler,"
            + "cd4017be.dimstack.worldgen.BlockReplacer,cd4017be.dimstack.worldgen.OreGenHandler,"
            + "cd4017be.dimstack.worldgen.PortalGen,com.chaosthedude.realistictorches.worldgen.TorchGenerator,"
            + "com.charles445.rltweaker.handler.BattleTowersHandler$BTWorldGenerator,"
            + "com.dhanantry.scapeandrunparasites.world.gen.WorldGenCustomStructures,"
            + "com.exiledradio.backportcore.compat.dregora.DregoraLairs,"
            + "com.exiledradio.cavesandcliffsbackport.amethyst.GeodeGenerator,"
            + "com.exiledradio.cavesandcliffsbackport.common.YungsLawCompat,"
            + "com.exiledradio.cavesandcliffsbackport.copper.CopperOreGenerator,"
            + "com.exiledradio.cavesandcliffsbackport.deepslate.DeepslateLayer,"
            + "com.exiledradio.cavesandcliffsbackport.dripstone.DripstoneCaveGenerator,"
            + "com.exiledradio.cavesandcliffsbackport.lush.LushCaveGenerator,"
            + "com.exiledradio.cavesandcliffsbackport.powdersnow.PowderSnowGenerator,"
            + "com.exiledradio.dtbackport.DynamicTreeLitter,com.exiledradio.dtbackport.FungusForests,"
            + "com.exiledradio.gamedropsbackport.icecaves.IceCavesGen,"
            + "com.exiledradio.netherupdatebackport.blocks.NetherGoldGeneration,"
            + "com.exiledradio.netherupdatebackport.netherite.AncientDebrisGeneration,"
            + "com.exiledradio.netherupdatebackport.stone.BlackstoneGeneration,"
            + "com.exiledradio.trailsandtalesbackport.archaeology.Population$Edge,"
            + "com.exiledradio.trailsandtalesbackport.structure.StructuresContent$Generator,"
            + "com.exiledradio.trickytrialsbackport.ghast.DriedGhastSources,"
            + "com.exiledradio.updateaquaticbackport.coral.CoralGenerator,"
            + "com.exiledradio.updateaquaticbackport.kelp.KelpGenerator,"
            + "com.exiledradio.villagerbackport.flora.FloraWorldGen,"
            + "com.exiledradio.villagerbackport.fox.BerryBushGenerator,"
            + "com.exiledradio.wildupdatebackport.allay.AllayStructures$Outposts,"
            + "com.yungnickyoung.minecraft.yungslaw.world.BlockGenerator,nc.worldgen.decoration.BushGenerator,"
            + "nc.worldgen.ore.OreGenerator,rustic.common.world.WorldGeneratorRustic,"
            + "svenhjol.charm.world.generator.NetherGoldDepositGenerator,"
            + "thedarkcolour.futuremc.world.gen.feature.BambooWorldGen,"
            + "thedarkcolour.futuremc.world.gen.feature.FlowerWorldGen,vazkii.quark.world.world.BiotiteGenerator,"
            + "vazkii.quark.world.world.BrokenPortalGenerator,vazkii.quark.world.world.CaveRootGenerator,"
            + "vazkii.quark.world.world.NetherFossilGenerator,vazkii.quark.world.world.ObsidianSpikeGenerator,"
            + "vazkii.quark.world.world.PirateShipGenerator,vazkii.quark.world.world.SmokerGenerator";

    static final class Escape extends RuntimeException {
        Escape() {
            super(null, null, false, false);
        }
    }

    static final Escape ESCAPE = new Escape();

    enum Mode { GUARD, RECORD, UNDO }

    /** One write's first-touch record. */
    static final class Old {
        final IBlockState state;
        final NBTTagCompound tile;

        Old(IBlockState state, NBTTagCompound tile) {
            this.state = state;
            this.tile = tile;
        }
    }

    static final class Guard {
        final WorldServer world;
        final Mode mode;
        final Thread thread = Thread.currentThread();
        final int minX, minZ, maxX, maxZ;
        final Map<Long, Old> journal = new LinkedHashMap<>();
        final List<Object[]> ticks = new ArrayList<>();
        final List<Entity> entities = new ArrayList<>();
        final List<TileEntity> tiles = new ArrayList<>();
        /** World.removeTileEntity: tile entities taken out of their chunk; the world lists drop them at commit. */
        final List<TileEntity> removedTiles = new ArrayList<>();
        /** World.markTileEntityForRemoval: replayed at commit. */
        final List<TileEntity> markedTiles = new ArrayList<>();
        final List<Object[]> notices = new ArrayList<>();
        /** World.notifyLightSet positions, replayed at commit. */
        final List<BlockPos> lightSets = new ArrayList<>();
        /** Forge NeighborNotifyEvents raised off the server thread: {pos, state, sides, forceRedstone}, posted at commit. */
        final List<Object[]> neighborEvents = new ArrayList<>();
        String escapedBy;
        Stat stat;
        String name;
        /** P7 W1: a population job on a worker (lease = the area); its light checks are held in lights. */
        boolean job;
        final List<Object[]> lights = new ArrayList<>();
        /** P7 W1: entities the populate step spawned straight into the world (under its lock), removed on undo. */
        final List<Entity> direct = new ArrayList<>();
        /** P8.3: the job on the worldgen thread (escapes are safe points; nothing is journaled or undone). */
        Workers.Job threadJob;
        /** P8.3: the server thread is parked at a safe point for this guard's thread. */
        boolean exclusive;
        /** P8.3: block writes and tile entity looks so far (a step that failed before any can run again). */
        int writes;
        /** The generator running now, and those begun (server thread reads them once the thread is given up on). */
        volatile IWorldGenerator running;
        final java.util.Set<IWorldGenerator> begun = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        /** The server gave up on this run: its thread may touch nothing more. */
        volatile boolean cancelled;

        int touched() {
            return writes + ticks.size() + entities.size() + tiles.size() + removedTiles.size() + markedTiles.size()
                    + notices.size() + lights.size();
        }

        Guard(WorldServer world, Mode mode, int cx, int cz, int margin) {
            this.world = world;
            this.mode = mode;
            this.minX = cx - margin;
            this.minZ = cz - margin;
            this.maxX = cx + 1 + margin;
            this.maxZ = cz + 1 + margin;
        }

        boolean inArea(int cx, int cz) {
            return cx >= minX && cx <= maxX && cz >= minZ && cz <= maxZ;
        }
    }

    static final class Stat {
        long calls, escapes, verified, mismatched, undoMismatched, hashChecked, hashMismatched, nanos;
        int logged;
        final Map<String, Long> escapeWhy = new TreeMap<>();
    }

    /** The guard of the run on this thread (P6.1: the server thread; P7 W1: population workers too). */
    private static final ThreadLocal<Guard> CURRENT = new ThreadLocal<>();
    /** Guards set on any thread: the hooks look no further while it is 0. */
    private static final java.util.concurrent.atomic.AtomicInteger LIVE = new java.util.concurrent.atomic.AtomicInteger();

    static void setCurrent(Guard g) {
        Guard before = CURRENT.get();
        if (before == null && g != null) {
            LIVE.incrementAndGet();
        } else if (before != null && g == null) {
            LIVE.decrementAndGet();
        }
        if (g == null) {
            CURRENT.remove();
        } else {
            CURRENT.set(g);
        }
    }
    private static String[] prefixes;
    private static boolean all;
    private static Field seedField, gaussField, haveGaussField;
    private static boolean broken;
    private static final Map<Class<?>, Stat> STATS = new LinkedHashMap<>();
    private static final Map<IWorldGenerator, Class<?>> INNER = new IdentityHashMap<>();
    private static long verifyCalls;

    private GeneratorGuard() {
    }

    static synchronized void init() {
        if (prefixes != null) {
            return;
        }
        List<String> list = new ArrayList<>();
        for (String s : MultiCoreConfig.guardGenerators.split(",")) {
            if (s.trim().equals("*")) {
                all = true;
            } else if (!s.trim().isEmpty()) {
                list.add(s.trim());
            }
        }
        prefixes = list.toArray(new String[0]);
        try {
            seedField = Random.class.getDeclaredField("seed");
            gaussField = Random.class.getDeclaredField("nextNextGaussian");
            haveGaussField = Random.class.getDeclaredField("haveNextNextGaussian");
            seedField.setAccessible(true);
            gaussField.setAccessible(true);
            haveGaussField.setAccessible(true);
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken = true;
            Log.LOGGER.warn("Multi-Core: population.guarded off: java.util.Random's state cannot be saved ({})", e.toString());
        }
        Log.LOGGER.info("Multi-Core: guarded generators: {} (margin {}, verify {})", all ? "*" : list,
                MultiCoreConfig.guardMargin, MultiCoreConfig.verifyGuarded);
    }

    /** The generator's own class (Backport Core's spacing wrapper looked through). */
    static Class<?> inner(IWorldGenerator g) {
        synchronized (INNER) {
            return innerLocked(g);
        }
    }

    private static Class<?> innerLocked(IWorldGenerator g) {
        Class<?> c = INNER.get(g);
        if (c == null) {
            Object o = g;
            for (int i = 0; i < 4 && o != null; i++) {
                if (!o.getClass().getName().startsWith("com.exiledradio.backportcore.spacing.")) {
                    break;
                }
                Object next = null;
                try {
                    Field f = o.getClass().getDeclaredField("generator");
                    f.setAccessible(true);
                    next = f.get(o);
                } catch (ReflectiveOperationException | RuntimeException e) {
                    // Not the wrapper we know: keep it.
                }
                if (next == null) {
                    break;
                }
                o = next;
            }
            c = o.getClass();
            INNER.put(g, c);
        }
        return c;
    }

    private static boolean selected(Class<?> c) {
        if (all) {
            return true;
        }
        String n = c.getName();
        for (String p : prefixes) {
            if (n.startsWith(p)) {
                return true;
            }
        }
        return false;
    }

    // ---- the call sites (Forge's GameRegistry.generateWorld, Caves & Cliffs' OreHeights.generateWorld) ----

    public static void generate(IWorldGenerator generator, Random random, int cx, int cz, World world,
                                IChunkGenerator chunkGenerator, IChunkProvider chunkProvider) {
        init();
        if (WorldgenThread.isWorldgenThread() && MultiCoreConfig.moveFailing && world instanceof WorldServer) {
            onThread(generator, random, cx, cz, world, chunkGenerator, chunkProvider);
            return;
        }
        // The mixins are also in for worldgen.parallel (P7 W1): there the server's generators run plainly.
        if (broken || !MultiCoreConfig.guarded || !(world instanceof WorldServer) || active() != null) {
            generator.generate(random, cx, cz, world, chunkGenerator, chunkProvider);
            return;
        }
        Class<?> c = inner(generator);
        if (!selected(c)) {
            generator.generate(random, cx, cz, world, chunkGenerator, chunkProvider);
            return;
        }
        Stat st = STATS.computeIfAbsent(c, k -> new Stat());
        st.calls++;
        long t0 = System.nanoTime();
        try {
            guarded(st, c, generator, random, cx, cz, world, chunkGenerator, chunkProvider);
        } finally {
            st.nanos += System.nanoTime() - t0;
        }
    }

    /**
     * worldgen.moveFailing: one generator on the worldgen thread. One that broke before runs on the server, here and
     * now, with this thread waiting. One that breaks now is remembered; if it had placed nothing yet it runs again on
     * the server, else the chunk keeps what it placed (running it again would place that twice).
     */
    private static void onThread(IWorldGenerator generator, Random random, int cx, int cz, World world,
                                 IChunkGenerator chunkGenerator, IChunkProvider chunkProvider) {
        Guard g = active();
        Class<?> c = inner(generator);
        String name = c.getName();
        if (g == null || g.threadJob == null) {
            // A chunk populated inside a safe point's load: the server is parked, its thread runs the call.
            if (ServerSide.has(name)) {
                WorldgenThread.onServer(() -> {
                    generator.generate(random, cx, cz, world, chunkGenerator, chunkProvider);
                    return null;
                });
            } else {
                generator.generate(random, cx, cz, world, chunkGenerator, chunkProvider);
            }
            return;
        }
        synchronized (g.begun) {
            g.begun.add(generator);
        }
        if (!ServerSide.has(name)) {
            long[] r0 = save(random);
            int before = g.touched();
            g.running = generator;
            WorldgenThread.progress();
            try {
                generator.generate(random, cx, cz, world, chunkGenerator, chunkProvider);
                return;
            } catch (RuntimeException | LinkageError | AssertionError | StackOverflowError e) {
                if (g.cancelled) {
                    throw e;
                }
                Thread.interrupted();
                ServerSide.move(name, c, WorldgenThread.interrupted(e) ? "a world generator was blocked" : "a world generator threw "
                        + e.getClass().getSimpleName(), e, null);
                if (g.touched() != before) {
                    Log.LOGGER.warn("Multi-Core: chunk {},{} keeps what {} had placed", cx, cz, name);
                    return;
                }
                restore(random, r0);
            } finally {
                g.running = null;
            }
        }
        WorldgenThread.safePoint(g, "runs on the server thread");
        WorldgenThread.onServer(() -> {
            generator.generate(random, cx, cz, world, chunkGenerator, chunkProvider);
            return null;
        });
        WorldgenThread.progress();
    }

    private static void guarded(Stat st, Class<?> c, IWorldGenerator generator, Random random, int cx, int cz, World world,
                                IChunkGenerator chunkGenerator, IChunkProvider chunkProvider) {
        WorldServer ws = (WorldServer) world;
        long[] r0 = save(random);
        long[] w0 = save(world.rand);
        boolean hash = MultiCoreConfig.verifyGuarded && (verifyCalls++ & 31) == 0;
        // Control (debug.verifyGuardedControl): the first run is plain too, so what differs is the generator's own
        // memory or randomness, not the guard.
        Mode first = MultiCoreConfig.verifyGuarded && MultiCoreConfig.verifyGuardedControl ? Mode.RECORD : Mode.GUARD;
        Guard g = new Guard(ws, first, cx, cz, Math.max(0, MultiCoreConfig.guardMargin));
        g.stat = st;
        g.name = c.getName();
        long h0 = hash ? areaHash(g) : 0;
        RuntimeException failure = run(g, generator, random, cx, cz, world, chunkGenerator, chunkProvider);
        if (g.escapedBy != null) {
            st.escapes++;
            st.escapeWhy.merge(g.escapedBy, 1L, Long::sum);
            undo(g);
            restore(random, r0);
            restore(world.rand, w0);
            generator.generate(random, cx, cz, world, chunkGenerator, chunkProvider);
            return;
        }
        if (!MultiCoreConfig.verifyGuarded) {
            commit(g);
            if (failure != null) {
                throw failure;
            }
            return;
        }
        // Verify: snapshot the guarded result, undo it, run plainly while recording, compare.
        Map<Long, Object> guardedOut = outcome(g);
        long h1 = hash ? areaHash(g) : 0;
        undo(g);
        if (hash) {
            st.hashChecked++;
            if (areaHash(g) != h0) {
                st.hashMismatched++;
                Log.LOGGER.warn("Multi-Core guard: {} chunk {},{}: area differs after undo (a write not through World?)",
                        c.getName(), cx, cz);
            }
        }
        for (Map.Entry<Long, Old> e : g.journal.entrySet()) {
            BlockPos pos = BlockPos.fromLong(e.getKey());
            Old o = e.getValue();
            if (ws.getBlockState(pos) != o.state || !Objects.equals(tileTag(ws, pos), o.tile)) {
                st.undoMismatched++;
                break;
            }
        }
        restore(random, r0);
        restore(world.rand, w0);
        Guard rec = new Guard(ws, Mode.RECORD, cx, cz, Math.max(0, MultiCoreConfig.guardMargin));
        setCurrent(rec);
        try {
            generator.generate(random, cx, cz, world, chunkGenerator, chunkProvider);
        } finally {
            setCurrent(null);
        }
        Map<Long, Object> plainOut = outcome(rec);
        // Positions either run wrote, compared on their final contents.
        java.util.Set<Long> keys = new java.util.HashSet<>(guardedOut.keySet());
        keys.addAll(plainOut.keySet());
        String diff = null;
        for (Long k : keys) {
            Object a = guardedOut.containsKey(k) ? guardedOut.get(k) : at(ws, k);
            Object b = plainOut.containsKey(k) ? plainOut.get(k) : at(ws, k);
            if (!a.equals(b)) {
                diff = "block " + BlockPos.fromLong(k) + ": guarded " + a + " plain " + b;
                break;
            }
        }
        if (diff == null && !ticks(g.ticks).equals(ticks(rec.ticks))) {
            diff = "ticks: guarded " + ticks(g.ticks) + " plain " + ticks(rec.ticks);
        }
        if (diff == null && !spawns(g.entities).equals(spawns(rec.entities))) {
            diff = "entities: guarded " + spawns(g.entities) + " plain " + spawns(rec.entities);
        }
        if (diff == null && live(g).size() != live(rec).size()) {
            diff = "tile list adds: guarded " + live(g).size() + " plain " + live(rec).size();
        }
        if (diff == null && !notices(g.notices).equals(notices(rec.notices))) {
            diff = "notices: guarded " + g.notices.size() + " plain " + rec.notices.size();
        }
        if (diff == null && hash && areaHash(g) != h1) {
            diff = "area hash after the plain run differs from the guarded run";
        }
        if (diff == null) {
            st.verified++;
        } else {
            if (st.mismatched++ < 3) {
                Log.LOGGER.warn("Multi-Core guard: {} chunk {},{} differs: {}", c.getName(), cx, cz,
                        diff.length() > 600 ? diff.substring(0, 600) : diff);
            }
        }
        if (failure != null) {
            Log.LOGGER.warn("Multi-Core guard: {} threw when guarded: {}", c.getName(), failure.toString());
        }
    }

    private static RuntimeException run(Guard g, IWorldGenerator generator, Random random, int cx, int cz, World world,
                                        IChunkGenerator chunkGenerator, IChunkProvider chunkProvider) {
        setCurrent(g);
        try {
            generator.generate(random, cx, cz, world, chunkGenerator, chunkProvider);
        } catch (Escape e) {
            // escapedBy already set.
        } catch (RuntimeException e) {
            if (g.escapedBy == null) {
                return e;
            }
        } finally {
            setCurrent(null);
        }
        return null;
    }

    // ---- hooks (mixins) ----

    static Guard active() {
        return LIVE.get() == 0 ? null : CURRENT.get();
    }

    /** P7 W1, ChunkProviderServer.getLoadedChunk: a job looking outside its lease stops. */
    public static void loaded(ChunkProviderServer provider, int x, int z) {
        Guard g = active();
        if (g != null && g.job && g.mode == Mode.GUARD && provider.world == g.world && !g.inArea(x, z)
                && !Workers.holdsPopulate()) {
            escape(g, "chunk outside area");
        }
    }

    /** P7 W1: state shared by every world (biome cache, GenLayer int cache) stops a job. */
    public static void shared(String what) {
        Guard g = active();
        if (g != null && g.job && g.mode == Mode.GUARD && !Workers.holdsPopulate() && !WorldgenBiomes.inCopy()) {
            escape(g, what);
        }
    }

    /** P7 W1, World.checkLightFor HEAD: a job's light check is held for the server. @return true to cancel */
    public static boolean light(World world, net.minecraft.world.EnumSkyBlock type, BlockPos pos) {
        Guard g = active();
        if (g == null || !g.job || world != g.world) {
            return false;
        }
        if (g.mode == Mode.GUARD) {
            g.lights.add(new Object[] {type, pos.toImmutable()});
        }
        return true;
    }

    /** ChunkProviderServer.provideChunk / loadChunk: outside the area, or not loaded, stops a guarded run. */
    public static void chunk(ChunkProviderServer provider, int x, int z) {
        Guard g = active();
        if (g == null || g.mode != Mode.GUARD || provider.world != g.world) {
            return;
        }
        if (!g.inArea(x, z) || provider.getLoadedChunk(x, z) == null) {
            escape(g, g.inArea(x, z) ? "chunk not loaded" : "chunk outside area");
        }
    }

    /** World data (MapStorage) stops a guarded run. */
    public static void worldData(World world) {
        Guard g = active();
        if (g != null && g.threadJob != null) {
            // P8.3: getting the storage is fine; loading or creating data in it is a safe point (mapData).
            return;
        }
        if (g != null && g.mode == Mode.GUARD && world == g.world && !(g.job && Workers.holdsPopulate())) {
            // P7 W2: a worker job takes the world-data lock instead (held to the end of its step).
            if (!(g.job && MultiCoreConfig.parallelWorldDataLock && Workers.lockWorldData())) {
                escape(g, "world data");
            }
        }
    }

    /** True for a guard escape (the event bus stays quiet about it). */
    public static boolean isEscape(Throwable t) {
        return t instanceof Escape;
    }

    /** P7 W2: escapes by job step, reason and the first mod frame (not Minecraft, Forge, the JDK or Multi-Core). */
    public static final java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.LongAdder> SITES =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** P8.3: "go on with the real call" from {@link #provide} and {@link #loadedLease}. */
    public static final Object GO_ON = new Object();

    /**
     * P8.3, HEAD of ChunkProviderServer.provideChunk / loadChunk: on the worldgen thread, a leased chunk from the job's
     * table, any other at a safe point, loaded or generated by the server thread. GO_ON: the real call.
     */
    public static Object provide(ChunkProviderServer provider, int x, int z, boolean load) {
        Guard g = active();
        if (g == null) {
            // Most lookups: a loaded chunk, no guarded run. 1.12's answer (loadChunk's too), without the marks below.
            Chunk there = provider.getLoadedChunk(x, z);
            if (there != null) {
                return there;
            }
        }
        if (g == null || g.threadJob == null || provider.world != g.world) {
            chunk(provider, x, z);
            boolean marked = false;
            if (g == null && WorldgenThread.watching()) {
                marked = WorldgenThread.serverProvideHead(provider, x, z);
            }
            if (g == null && !load && WorldgenThread.generating() && WorldgenThread.onServerThread()) {
                // worldgen.threadGenerate: vanilla's provideChunk with its generateChunk on the worldgen thread
                // (a cancelled HEAD: its RETURN hook does not run, so the mark is taken off here).
                try {
                    Chunk c = provider.loadChunk(x, z);
                    if (c == null) {
                        c = WorldgenThread.generate(provider, provider.chunkGenerator, x, z);
                        provider.loadedChunks.put(net.minecraft.util.math.ChunkPos.asLong(x, z), c);
                        c.onLoad();
                        c.populate(provider, provider.chunkGenerator);
                    }
                    return c;
                } finally {
                    if (marked) {
                        WorldgenThread.serverProvideReturn();
                    }
                }
            }
            return GO_ON;
        }
        if (g.cancelled) {
            throw new WorldgenThread.GivenUp();
        }
        Chunk c = g.threadJob.leased(x, z);
        if (c != null) {
            return c;
        }
        java.util.Map<Long, Chunk> view = WorldgenThread.loadedView(provider.world);
        if (view != null) {
            // worldgen.threadReadLoaded: a loaded chunk is taken from the concurrent copy; only a load parks the server.
            Chunk v = view.get(net.minecraft.util.math.ChunkPos.asLong(x, z));
            if (v != null) {
                WorldgenThread.viewRead();
                return v;
            }
        }
        WorldgenThread.safePoint(g, g.inArea(x, z) ? "chunk not loaded" : "chunk outside area");
        // Run here with the server parked, not on the server: this thread may hold a mod's lock (MapGenStructure's
        // synchronized methods) that the server would need to generate the chunk. Unguarded: a chunk it generates
        // is not part of this population.
        setCurrent(null);
        try {
            return load ? provider.loadChunk(x, z) : provider.provideChunk(x, z);
        } finally {
            setCurrent(g);
        }
    }

    /** P8.3, HEAD of ChunkProviderServer.getLoadedChunk: as {@link #provide}, without loading. */
    public static Object loadedLease(ChunkProviderServer provider, int x, int z) {
        Guard g = active();
        if (g == null || g.threadJob == null || provider.world != g.world) {
            loaded(provider, x, z);
            return GO_ON;
        }
        if (g.cancelled) {
            throw new WorldgenThread.GivenUp();
        }
        Chunk c = g.threadJob.leased(x, z);
        if (c != null) {
            return c;
        }
        java.util.Map<Long, Chunk> view = WorldgenThread.loadedView(provider.world);
        if (view != null) {
            // worldgen.threadReadLoaded: the server's loaded chunks from a concurrent copy, without parking it.
            WorldgenThread.viewRead();
            return view.get(net.minecraft.util.math.ChunkPos.asLong(x, z));
        }
        // Outside the lease: the map is read with the server parked.
        WorldgenThread.safePoint(g, "chunk outside area");
        return GO_ON;
    }

    /**
     * worldgen.threadReadLoaded, HEAD of ChunkProviderServer.isChunkGeneratedAt on the worldgen thread: the loaded
     * chunks from the concurrent copy, then the chunk loader (thread-safe: its pending saves are a concurrent map, its
     * region files synchronized). null: the real call.
     */
    public static Boolean generatedAt(ChunkProviderServer provider, int x, int z) {
        Guard g = active();
        if (g == null || g.threadJob == null || provider.world != g.world) {
            return null;
        }
        if (g.threadJob.leased(x, z) != null) {
            return Boolean.TRUE;
        }
        java.util.Map<Long, Chunk> view = WorldgenThread.loadedView(provider.world);
        if (view == null) {
            WorldgenThread.safePoint(g, "chunk outside area");
            return null;
        }
        WorldgenThread.viewRead();
        return view.containsKey(net.minecraft.util.math.ChunkPos.asLong(x, z)) || provider.chunkLoader.isChunkGeneratedAt(x, z);
    }

    /** P8.3, MapStorage.getOrLoadData / setData: on the worldgen thread, data not loaded yet waits for a safe point. */
    public static void mapData(boolean loaded) {
        Guard g = active();
        if (g != null && g.threadJob != null && !loaded) {
            WorldgenThread.safePoint(g, "world data load");
        }
    }

    /** P8.3, World.getEntitiesWithinAABB and its siblings on the worldgen thread: the world's entity lists at a safe point. */
    public static void entities() {
        Guard g = active();
        if (g != null && g.threadJob != null) {
            WorldgenThread.safePoint(g, "entity search");
        }
    }

    /** Mod packet channels on the worldgen thread: FML's are not thread-safe, so the packet waits for a safe point. */
    public static void modPacket() {
        Guard g = active();
        if (g != null && g.threadJob != null) {
            WorldgenThread.safePoint(g, "mod packet");
        }
    }

    static void escape(Guard g, String why) {
        if (g.threadJob != null) {
            WorldgenThread.safePoint(g, why);
            return;
        }
        if (g.escapedBy == null && g.job) {
            String site = Stacks.walk(s -> s.map(f -> f.getClassName() + "." + f.getMethodName())
                    .filter(c -> !c.startsWith("java.") && !c.startsWith("jdk.") && !c.startsWith("net.minecraft.")
                            && !c.startsWith("com.exiledradio.multicore."))
                    .findFirst().orElse("?"));
            SITES.computeIfAbsent(g.name + " | " + why + " | " + site, k -> new java.util.concurrent.atomic.LongAdder()).increment();
        }
        if (g.escapedBy == null) {
            g.escapedBy = why;
            if (g.stat != null && g.stat.logged++ < 2) {
                StringBuilder b = new StringBuilder("Multi-Core guard: ").append(g.name).append(' ').append(why);
                Stacks.forEach(f -> {
                    String c = f.getClassName();
                    if (b.length() < 2500 && !c.startsWith("java.") && !c.startsWith("com.exiledradio.multicore.")) {
                        b.append(" <- ").append(c).append('.').append(f.getMethodName()).append(':').append(f.getLineNumber());
                    }
                });
                Log.LOGGER.info(b.toString());
            }
        }
        throw ESCAPE;
    }

    /** World.setBlockState HEAD. */
    public static void write(World world, BlockPos pos) {
        if (WorldgenThread.watching()) {
            WorldgenThread.beforeServerWrite(world, pos.getX(), pos.getZ());
        }
        Guard g = active();
        if (g == null || g.mode == Mode.UNDO || world != g.world) {
            return;
        }
        journal(g, pos);
    }

    /** World.getTileEntity HEAD: a tile entity already there may be changed in place; keep its data first. */
    public static void tileRead(World world, BlockPos pos) {
        Guard g = active();
        if (g == null || g.mode == Mode.UNDO || world != g.world) {
            return;
        }
        if (g.cancelled) {
            throw new WorldgenThread.GivenUp();
        }
        if (!g.inArea(pos.getX() >> 4, pos.getZ() >> 4)) {
            if (g.mode == Mode.GUARD) {
                escape(g, "tile entity outside area");
            }
            return;
        }
        if (g.threadJob != null) {
            g.writes++;
            return;
        }
        Chunk chunk = g.world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk != null && chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK) != null) {
            journal(g, pos);
        }
    }

    private static void journal(Guard g, BlockPos pos) {
        if (g.threadJob != null) {
            if (g.cancelled) {
                throw new WorldgenThread.GivenUp();
            }
            g.writes++;
            if (!g.inArea(pos.getX() >> 4, pos.getZ() >> 4)) {
                escape(g, "write outside area");
            }
            return;
        }
        long k = pos.toLong();
        if (g.journal.containsKey(k)) {
            return;
        }
        if (!g.inArea(pos.getX() >> 4, pos.getZ() >> 4)) {
            if (g.mode == Mode.GUARD) {
                escape(g, "write outside area");
            }
            return;
        }
        Chunk chunk = g.world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) {
            if (g.mode == Mode.GUARD) {
                escape(g, "chunk not loaded");
            }
            return;
        }
        TileEntity te = chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
        g.journal.put(k, new Old(chunk.getBlockState(pos), te == null ? null : te.writeToNBT(new NBTTagCompound())));
    }

    /** WorldServer.updateBlockTick / scheduleBlockUpdate (not immediate): held. @return true to cancel */
    public static boolean tick(World world, BlockPos pos, Block block, int delay, int priority, boolean schedule) {
        Guard g = active();
        if (g == null || world != g.world) {
            return false;
        }
        Object[] t = {pos.toImmutable(), block, delay, priority, schedule};
        if (g.mode == Mode.UNDO) {
            return true;
        }
        g.ticks.add(t);
        return g.mode == Mode.GUARD;
    }

    private static final ThreadLocal<Boolean> PENDING_INNER = new ThreadLocal<>();

    /**
     * WorldServer.getPendingBlockUpdates(box, remove) under a guard (Trails &amp; Tales takes back the falling-block
     * ticks its structures scheduled). The world's tick lists belong to the server: a safe point first, then the
     * world's answer, plus the ticks this job holds in the box (taken out of the held list when removing).
     *
     * @return the answer (never null under a guard), or null for the method's own path
     */
    @Nullable
    public static List<net.minecraft.world.NextTickListEntry> pendingTicks(net.minecraft.world.WorldServer world,
            net.minecraft.world.gen.structure.StructureBoundingBox box, boolean remove) {
        Guard g = active();
        if (g == null || world != g.world || g.mode != Mode.GUARD || PENDING_INNER.get() != null) {
            return null;
        }
        escape(g, "pending ticks");
        List<net.minecraft.world.NextTickListEntry> list;
        PENDING_INNER.set(Boolean.TRUE);
        try {
            list = world.getPendingBlockUpdates(box, remove);
        } finally {
            PENDING_INNER.remove();
        }
        long now = world.getTotalWorldTime();
        for (Iterator<Object[]> it = g.ticks.iterator(); it.hasNext(); ) {
            Object[] t = it.next();
            BlockPos p = (BlockPos) t[0];
            if (p.getX() >= box.minX && p.getX() < box.maxX && p.getZ() >= box.minZ && p.getZ() < box.maxZ) {
                if (remove) {
                    it.remove();
                }
                net.minecraft.world.NextTickListEntry e = new net.minecraft.world.NextTickListEntry(p, (Block) t[1]);
                e.setScheduledTime(now + (Integer) t[2]);
                e.setPriority((Integer) t[3]);
                if (list == null) {
                    list = new ArrayList<>();
                }
                list.add(e);
            }
        }
        return list != null ? list : new ArrayList<>();
    }

    /** World.spawnEntity: held. @return true to cancel (the call answers true). */
    public static boolean entity(World world, Entity entity) {
        Guard g = active();
        if (g == null || world != g.world) {
            return false;
        }
        if (g.mode == Mode.UNDO) {
            return true;
        }
        if (com.exiledradio.multicore.compat.cc.CcOreHeights.secondRun(world)) {
            // C&C's second ore run: its entities are cancelled on joining, which a held entity does only after the run.
            return true;
        }
        if (g.job && g.mode == Mode.GUARD && Workers.holdsPopulate()) {
            // As vanilla: in the world at once (later spawning code counts it); the world's entity lists are the
            // lock holder's alone (other jobs' spawns are held).
            g.direct.add(entity);
            return false;
        }
        g.entities.add(entity);
        return g.mode == Mode.GUARD;
    }

    /** World.addTileEntity: the world list add held (the chunk has it already). @return true to cancel */
    public static boolean tileAdd(World world, TileEntity te) {
        Guard g = active();
        if (g == null || world != g.world || g.mode == Mode.UNDO) {
            return false;
        }
        g.tiles.add(te);
        return g.mode == Mode.GUARD;
    }

    /**
     * World.removeTileEntity (a block with a tile entity replaced, Block.breakBlock): vanilla edits the world's tile
     * lists, which the server may be iterating in its tile loop (a ConcurrentModificationException there). Guarded,
     * only the chunk-local part runs (the chunk is leased); the lists drop the invalidated tile entity at commit, as
     * vanilla's own loop does with one removed while it runs. @return true to cancel
     */
    public static boolean tileRemove(World world, BlockPos pos) {
        Guard g = active();
        if (g == null || world != g.world || g.mode != Mode.GUARD) {
            return false;
        }
        outsideTile(g, pos);
        TileEntity te = world.getTileEntity(pos);
        if (te != null) {
            te.invalidate();
            g.removedTiles.add(te);
        }
        world.getChunk(pos).removeTileEntity(pos);
        world.updateComparatorOutputLevel(pos, world.getBlockState(pos).getBlock());
        return true;
    }

    /**
     * World.setTileEntity (also Chunk.getTileEntity creating one): vanilla's path for a world outside its tile loop,
     * always, since the server may be in that loop: the chunk takes it now, the world list add (addTileEntity) is
     * held. @return true to cancel
     */
    public static boolean tileSet(World world, BlockPos pos, @Nullable TileEntity te) {
        Guard g = active();
        if (g == null || world != g.world || g.mode != Mode.GUARD) {
            return false;
        }
        pos = pos.toImmutable();
        outsideTile(g, pos);
        if (world.isOutsideBuildHeight(pos) || te == null || te.isInvalid()) {
            return true;
        }
        Chunk chunk = world.getChunk(pos);
        if (chunk != null) {
            chunk.addTileEntity(pos, te);
        }
        world.addTileEntity(te);
        return true;
    }

    /**
     * A tile entity set or removed outside the job's area: the chunk there may be loaded and sent (the server reads
     * its tile entity map building the chunk packet: a ConcurrentModificationException in SPacketChunkData). On the
     * worldgen thread that is a safe point first; a worker job stops.
     */
    private static void outsideTile(Guard g, BlockPos pos) {
        if (!g.inArea(pos.getX() >> 4, pos.getZ() >> 4)) {
            escape(g, "tile entity outside area");
        }
    }

    /** World.markTileEntityForRemoval: held (the server may be reading the list in its tile loop). @return true to cancel */
    public static boolean tileMark(World world, TileEntity te) {
        Guard g = active();
        if (g == null || world != g.world || g.mode != Mode.GUARD) {
            return false;
        }
        g.markedTiles.add(te);
        return true;
    }

    /**
     * World.notifyLightSet (Chunk.generateSkylightMap tells the world's listeners; Backport Core's keeps a map the
     * server thread uses). Generating a chunk: dropped (it is in no world and sent to nobody yet). A guarded job: held
     * and replayed at commit, as block notices are. @return true to cancel
     */
    public static boolean lightSet(World world, BlockPos pos) {
        Guard g = active();
        if (g == null || world != g.world || g.mode != Mode.GUARD) {
            return false;
        }
        if (!"generate".equals(g.name)) {
            g.lightSets.add(pos.toImmutable());
        }
        return true;
    }

    /** World.notifyBlockUpdate: held. @return true to cancel */
    public static boolean notice(World world, BlockPos pos, IBlockState oldState, IBlockState newState, int flags) {
        Guard g = active();
        if (g == null || world != g.world || g.mode == Mode.UNDO) {
            return false;
        }
        g.notices.add(new Object[] {pos.toImmutable(), oldState, newState, flags});
        return g.mode == Mode.GUARD;
    }

    /**
     * ForgeEventFactory.onNeighborNotify off the server thread (the worldgen thread, a worker): the event is held and
     * posted at commit, on the server thread. Mods' listeners keep plain maps the server thread reads at the end of its
     * tick (Nether Update's basalt generator crashed with a ConcurrentModificationException); vanilla's neighbor updates
     * still run now, as if no listener cancelled them. @return true to skip posting it now
     */
    public static boolean neighborNotify(World world, BlockPos pos, IBlockState state,
                                         java.util.EnumSet<net.minecraft.util.EnumFacing> sides, boolean force) {
        Guard g = active();
        if (g == null || world != g.world || g.mode != Mode.GUARD || world.getMinecraftServer() == null
                || world.getMinecraftServer().isCallingFromMinecraftThread()) {
            return false;
        }
        g.neighborEvents.add(new Object[] {pos.toImmutable(), state, java.util.EnumSet.copyOf(sides), force});
        heldNeighborEvents++;
        return true;
    }

    /** NeighborNotifyEvents held off the server thread and posted at commit. */
    public static volatile long heldNeighborEvents;

    // ---- commit and undo ----

    static void commit(Guard g) {
        WorldServer w = g.world;
        for (TileEntity te : g.removedTiles) {
            // Invalid now: the tile loop drops a tickable one (and its loaded entry); a plain one only leaves here.
            if (!(te instanceof net.minecraft.util.ITickable)) {
                w.loadedTileEntityList.remove(te);
            }
        }
        for (TileEntity te : live(g)) {
            w.addTileEntity(te);
        }
        for (TileEntity te : g.markedTiles) {
            w.markTileEntityForRemoval(te);
        }
        for (BlockPos p : g.lightSets) {
            w.notifyLightSet(p);
        }
        for (Object[] n : g.notices) {
            w.notifyBlockUpdate((BlockPos) n[0], (IBlockState) n[1], (IBlockState) n[2], (Integer) n[3]);
        }
        for (Object[] n : g.neighborEvents) {
            @SuppressWarnings("unchecked")
            java.util.EnumSet<net.minecraft.util.EnumFacing> sides = (java.util.EnumSet<net.minecraft.util.EnumFacing>) n[2];
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(new net.minecraftforge.event.world.BlockEvent.NeighborNotifyEvent(
                    w, (BlockPos) n[0], (IBlockState) n[1], sides, (Boolean) n[3]));
        }
        for (Object[] t : g.ticks) {
            if ((Boolean) t[4]) {
                w.scheduleBlockUpdate((BlockPos) t[0], (Block) t[1], (Integer) t[2], (Integer) t[3]);
            } else {
                w.updateBlockTick((BlockPos) t[0], (Block) t[1], (Integer) t[2], (Integer) t[3]);
            }
        }
        for (Entity e : g.entities) {
            w.spawnEntity(e);
        }
    }

    /** Puts every journaled position back (no neighbor updates; drops and ticks it causes are dropped). */
    static void undo(Guard g) {
        WorldServer w = g.world;
        for (Entity e : g.direct) {
            w.removeEntityDangerously(e);
        }
        Guard u = new Guard(w, Mode.UNDO, 0, 0, 0);
        setCurrent(u);
        try {
            List<Map.Entry<Long, Old>> list = new ArrayList<>(g.journal.entrySet());
            for (int i = list.size() - 1; i >= 0; i--) {
                BlockPos pos = BlockPos.fromLong(list.get(i).getKey());
                Old o = list.get(i).getValue();
                // A tile entity the generator left goes first, so its block's break code finds nothing to drop.
                TileEntity now = w.getTileEntity(pos);
                if (now != null && (o.tile == null || w.getBlockState(pos).getBlock() != o.state.getBlock())) {
                    w.removeTileEntity(pos);
                }
                if (w.getBlockState(pos) != o.state) {
                    w.setBlockState(pos, o.state, 2 | 16);
                }
                if (o.tile != null) {
                    TileEntity te = w.getTileEntity(pos);
                    if (te != null) {
                        te.readFromNBT(o.tile);
                    } else {
                        te = TileEntity.create(w, o.tile);
                        if (te != null) {
                            w.setTileEntity(pos, te);
                        }
                    }
                }
            }
        } finally {
            setCurrent(null);
        }
    }

    // ---- comparison helpers ----

    private static Map<Long, Object> outcome(Guard g) {
        Map<Long, Object> out = new java.util.HashMap<>();
        for (Long k : g.journal.keySet()) {
            out.put(k, at(g.world, k));
        }
        return out;
    }

    private static Object at(WorldServer w, long k) {
        BlockPos pos = BlockPos.fromLong(k);
        NBTTagCompound t = tileTag(w, pos);
        return w.getBlockState(pos) + (t == null ? "" : " " + t);
    }

    private static NBTTagCompound tileTag(WorldServer w, BlockPos pos) {
        Chunk chunk = w.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
        TileEntity te = chunk == null ? null : chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
        return te == null ? null : te.writeToNBT(new NBTTagCompound());
    }

    /** Held tile entities still in their chunk at the end (one replaced again was taken off the lists in vanilla). */
    private static List<TileEntity> live(Guard g) {
        List<TileEntity> out = new ArrayList<>();
        for (TileEntity te : g.tiles) {
            Chunk c = g.world.getChunkProvider().getLoadedChunk(te.getPos().getX() >> 4, te.getPos().getZ() >> 4);
            if (!te.isInvalid() && c != null && c.getTileEntityMap().get(te.getPos()) == te) {
                out.add(te);
            }
        }
        return out;
    }

    private static List<String> ticks(List<Object[]> list) {
        List<String> out = new ArrayList<>();
        for (Object[] t : list) {
            out.add(t[0] + " " + ((Block) t[1]).getRegistryName() + " " + t[2] + " " + t[3] + " " + t[4]);
        }
        return out;
    }

    private static List<String> spawns(List<Entity> list) {
        List<String> out = new ArrayList<>();
        for (Entity e : list) {
            out.add(e.getClass().getName() + " " + e.posX + " " + e.posY + " " + e.posZ);
        }
        return out;
    }

    private static List<String> notices(List<Object[]> list) {
        List<String> out = new ArrayList<>();
        for (Object[] n : list) {
            out.add(n[0] + " " + n[2] + " " + n[3]);
        }
        return out;
    }

    /** Every section of the area's loaded chunks, hashed (sampled verify only). */
    private static long areaHash(Guard g) {
        long h = 1125899906842597L;
        byte[] ids = new byte[4096];
        net.minecraft.world.chunk.NibbleArray meta = new net.minecraft.world.chunk.NibbleArray();
        for (int x = g.minX; x <= g.maxX; x++) {
            for (int z = g.minZ; z <= g.maxZ; z++) {
                Chunk c = g.world.getChunkProvider().getLoadedChunk(x, z);
                if (c == null) {
                    continue;
                }
                for (ExtendedBlockStorage s : c.getBlockStorageArray()) {
                    if (s == null) {
                        h = h * 31 + 7;
                        continue;
                    }
                    java.util.Arrays.fill(ids, (byte) 0);
                    meta = new net.minecraft.world.chunk.NibbleArray();
                    net.minecraft.world.chunk.NibbleArray extra = s.getData().getDataForNBT(ids, meta);
                    h = h * 31 + java.util.Arrays.hashCode(ids);
                    h = h * 31 + java.util.Arrays.hashCode(meta.getData());
                    if (extra != null) {
                        h = h * 31 + java.util.Arrays.hashCode(extra.getData());
                    }
                }
            }
        }
        return h;
    }

    // ---- Random state ----

    static long[] save(Random r) {
        try {
            return new long[] {((AtomicLong) seedField.get(r)).get(), Double.doubleToRawLongBits(gaussField.getDouble(r)),
                    haveGaussField.getBoolean(r) ? 1 : 0};
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    static void restore(Random r, long[] s) {
        try {
            ((AtomicLong) seedField.get(r)).set(s[0]);
            gaussField.setDouble(r, Double.longBitsToDouble(s[1]));
            haveGaussField.setBoolean(r, s[2] != 0);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void logStats() {
        StringBuilder b = new StringBuilder("Multi-Core guarded generators (calls | escapes | verified | differ | undo off |"
                + " area hash checked/off | ms | why escaped)\n");
        for (Map.Entry<Class<?>, Stat> e : STATS.entrySet()) {
            Stat s = e.getValue();
            b.append("GUARD ").append(e.getKey().getName()).append(" | ").append(s.calls).append(" | ").append(s.escapes)
                    .append(" | ").append(s.verified).append(" | ").append(s.mismatched).append(" | ")
                    .append(s.undoMismatched).append(" | ").append(s.hashChecked).append('/').append(s.hashMismatched)
                    .append(" | ").append(s.nanos / 1_000_000).append(" | ").append(s.escapeWhy).append('\n');
        }
        Log.LOGGER.info(b.toString());
    }
}
