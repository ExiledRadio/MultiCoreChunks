/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * Settings in {@code config/multicore.properties}. Read once, before mixins are chosen, so a feature that is off has
 * none of its mixins applied. A plain properties file because Forge's config classes are not safe to use that early.
 * Every feature is on unless set to false (the debug options are off). Keys missing from an existing file are added with their defaults.
 */
public final class MultiCoreConfig {

    private static final String HEADER = String.join("\n",
            "Multi-Core settings. Every feature is on unless set to false; the debug options are off.",
            "Changes take effect on the next start.",
            "",
            "workers.threads: worker pool size, 0 = cores minus 2 (at least 2)",
            "chunkLoading.enabled: read chunks from disk on worker threads ahead of need",
            "chunkLoading.ioThreads: Forge chunk IO threads, 0 = auto (cores / 4, 2 to 6); Forge's default is 1",
            "chunkLoading.prefetch: read chunks around players' predicted position before they are asked for",
            "chunkLoading.prefetchExtra: rings beyond view distance to read ahead",
            "chunkLoading.lookaheadTicks: how far ahead players' movement is predicted",
            "chunkLoading.cacheSize: read-ahead chunks kept per dimension",
            "chunkSaving.enabled: encode saved chunks' block arrays on worker threads; output unchanged",
            "chunkSaving.fastTicks: index pending block ticks by chunk, so saving a chunk does not walk every pending tick of",
            "  the world; same ticks saved, in the same order",
            "chunkSaving.fastWrites: write saved chunks to the disk without 1.12's 10 ms pause after each, oldest first; fewer",
            "  wait in memory, so a crash loses less. Also closes a gap in 1.12: a chunk loaded again at the moment it was being",
            "  written came back in its older state, or was generated again",
            "chunkSaving.allowedMixins: comma list of other mods' mixin configs to accept on the classes chunk saving reads",
            "terrain.enabled: shape new chunks of vanilla's generators on worker threads; output unchanged",
            "terrain.nether: with terrain.enabled, also the vanilla Nether generator",
            "terrain.end: with terrain.enabled, also the vanilla End generator",
            "terrain.prefetchRadius: chunks around each generated chunk to shape ahead",
            "terrain.maxJobs: shaped chunks held at most per dimension",
            "terrain.allowedMixins: comma list of other mods' mixin configs to accept on classes the workers run",
            "population.rcValueCache: with Recurrent Complex, remember IvToolkit's blurred-field values per field while it",
            "  builds structures (same values, computed once); identical output",
            "population.rcFieldCells: with the value cache, keep IvToolkit's list of nearby points per small area of a field",
            "  (same points, same order, same sum); identical output",
            "population.quarkStoneClusters: with Quark RotN, its stone clusters look only at the blocks near each",
            "  cluster instead of whole chunk columns (same checks, same order, same blocks); identical output",
            "population.deferCascades: a chunk a mod writes into while populating another gets its terrain at once, but the",
            "  population its arrival starts runs on a later tick (15 ms a tick) instead of inside the other one; the order",
            "  mods populate in changes; off by default",
            "population.skipUngeneratedNotify: a block placed with updates does not tell a neighbor in a chunk never generated",
            "  (which would generate it on the spot); off by default",
            "population.iceAndFireCaveNoUpdates: with Ice and Fire 2.0.9, a dragon cave's blocks are placed without",
            "  telling their neighbors (as modern generation places blocks); nearby gravel or water does not react to the",
            "  cave; off by default",
            "population.guarded: tests only for now (P6.1): run the listed mods' world generators guarded on the server",
            "  thread: block writes journaled, scheduled ticks, entity spawns, tile entity list adds and block-change notices",
            "  held until the generator returns; a generator that reaches outside its area is undone and run again plainly;",
            "  off by default",
            "population.guardGenerators: generator class name prefixes run guarded (* = all)",
            "population.guardMargin: chunks around the 2x2 population area a guarded generator may touch (loaded ones)",
            "structures.startCache: for the structure kinds listed, remember per kind which chunks hold no start, instead",
            "  of asking again each time a chunk within 8 generates (up to 289 times); same starts",
            "structures.startCacheKinds: structure generator class name prefixes whose start answer depends only on the",
            "  chunk, the seed and the biomes (* = all)",
            "entities.dataArray: keep each entity's synced data entries in an array by id beside vanilla's map, for the",
            "  lookups mobs make every tick; same entries returned",
            "entities.capabilityCandidates: a capability lookup asks only the providers that can answer it (providers checked",
            "  per mod version answer one capability only); same result; off by default: no measurable gain yet",
            "chunks.genAhead: generate chunks just outside players' view with the tick's spare time (made as a player's",
            "  load makes them; off by default). chunks.genAheadBudgetMs: most per tick (0 = only count chunks entering",
            "  view); genAheadMarginMs: tick time kept free; genAheadRings: rings past view distance; genAheadLookaheadTicks:",
            "  how far ahead movement is projected; genAheadMaxLoaded: chunks kept loaded that no player watches",
            "chunks.announceUpcoming (0 = off, default 24): at each tick's end, the first N chunks the player chunk map will",
            "  generate next are announced (MultiCoreAPI.onUpcoming) so a terrain mod can work on them ahead; nothing is",
            "  generated here. Caves & Cliffs decorates them on its own thread (cavesandcliffs.aheadDecoration)",
            "chunks.genBudgetMs: per world and tick, the most server-thread time (ms) spent generating, populating and",
            "  loading the chunks players are waiting for; a chunk that overruns it is paid back by the next ticks, so TPS",
            "  holds while new land fills in more slowly (vanilla: 50 ms per tick, overruns never paid back); 0 = off",
            "chunks.sendPacing: send each player new chunks no faster than their client reports it can take them in (as",
            "  1.20.2); nearest first. chunks.sendRateUnreported: chunks per tick for clients without Multi-Core (0 = unpaced)",
            "client.chunkRateReport: report that rate to the server: the main thread's time per received chunk against",
            "  client.chunkRateBudgetMs per tick; with client.chunkRateBacklog > 0, lowered while more render sections wait (off)",
            "client.threadedNearBuilds: build changed render sections near the camera on the builder threads, not inside",
            "  the frame (as 1.18's threaded chunk builder); blocks the player places or breaks still show at once",
            "client.gcNotice: on Java 8 with its default garbage collector (pauses of about 0.15 s every few seconds), offer",
            "  the G1 Java arguments once per launch in chat, with a copy button and a don't-show-again",
            "client.optifineChunkUpdateScale: with OptiFine, its per-frame chunk update limit times this (1 = its own,",
            "  0 = no limit; no limit fills nearby chunks sooner but costs about 20% fps while flying)",
            "entities.pathNodeCache: during one path search, remember each position's node type (as 1.14 does) instead of",
            "  reading the mob's whole box of blocks again for every neighbor; same paths",
            "entities.qualityToolsModifiers: with Quality Tools 1.0.7, its every-7-ticks check of each mob's attributes reads",
            "  the modifiers kept under its own name instead of copying every modifier of every attribute; same result",
            "entities.potionCoreHealthTag: with Potion Core 1.9, skip its every-tick health write into an entity's data when",
            "  the tag already holds that exact value; same data",
            "entities.itemRestCache: an item lying still skips vanilla's push-out-of-blocks scan while no block within two",
            "  blocks of it has changed; same result",
            "light.thread: with Backport Core's light engine on, work its light on a thread of its own; light reads do",
            "  not wait for it (at most a tick behind); chunk sends, saves, unloads and population still do",
            "fixes.rconOnServerThread: run remote console commands on the server thread, as later versions do (1.12 runs them",
            "  on the connection's thread, so a backup script's save-all can fail to save chunks or stop the server)",
            "fixes.shareNbtKeys: names read from saved data are shared instead of kept once per entry; less memory in worlds",
            "  with much explored land. Off by itself where LoliASM, Censored ASM or FermiumASM does the same",
            "fixes.unloadUnwatchedChunks: every 30 s, queue to unload loaded chunks no player can see and Forge does not",
            "  hold (1.12 never unloads a chunk a light check or a mod loaded outside every view; later versions do)",
            "fixes.beaconOnServerThread: run 1.12's beacon color update on the server thread (vanilla uses the HTTP pool,",
            "  which loads chunks off-thread and can race world generation)",
            "worldgen.stages: a chunk is sent only once it and its -x, -z and -x-z neighbors are populated (settled),",
            "  loading those neighbors on the view's -x and -z edges; with Backport Core's lighting.deferGenLight its",
            "  light is worked once when it settles; needed by worldgen.thread",
            "worldgen.thread (beta): chunk generation and population run on one worldgen thread instead of the server",
            "  thread, one at a time in a fixed order; anything that must not run beside the server waits for a safe",
            "  point. worldgen.threadGenerate: new chunks are generated there too (also ahead of players);",
            "  worldgen.threadGenerators: other mods' world generators run there too; worldgen.threadReadLoaded: the",
            "  thread reads the server's loaded chunks without stopping it",
            "worldgen.parallel: experimental, tests only, needs worldgen.stages: chunk population on worker threads (one lock",
            "  around the world generator's populate step; worldgen.parallelGenerators run unlocked after it,",
            "  worldgen.parallelExclusive under a second lock, any other generator and the rest on the server);",
            "  off by default. worldgen.parallelThreads (0 = auto), worldgen.parallelBatch (queued populations that",
            "  start a round at once), worldgen.parallelMargin (chunks around the 2x2 a job may touch),",
            "  worldgen.parallelKeepOrder (overlapping populations keep their order: the same world as without, mostly serial)",
            "worldgen.moveFailing: a mod's generator that throws or blocks on the worldgen thread runs on the server thread from",
            "  then on; the list is config/multicore-server-thread.txt. worldgen.stuckSeconds: how long it may block; 0 = no limit",
            "worldgen.threadBiomes: with worldgen.thread, the worldgen thread asks its own copy of a vanilla biome provider",
            "  (same seed and settings, so the same biomes) instead of stopping for the server each time it needs biomes",
            "debug.writeChecker: log any world write that does not come from the server thread",
            "debug.verifyGuarded: run each guarded generator guarded, undo it, run it plainly and compare (tests only)",
            "debug.verifyGuardedControl: with debug.verifyGuarded, the first run is plain too (what still differs is the generator's own)",
            "debug.footprint: during population, record per generator what it touches outside its 2x2 area; table at stop (tests only)",
            "debug.stats: log Multi-Core counters every 5 minutes (and, on a client, the render backlog every 5 s)",
            "debug.lightStats: with Alfheim, log at stop who made its light engine work and for how long (tests only)",
            "debug.terrainAlwaysThreaded: tests only: shape every chunk through the workers, even without prefetch",
            "debug.verifySave: also encode every saved section the vanilla way and compare (slow, tests only)",
            "debug.verifyRcValueCache: compute every cached Recurrent Complex value again and compare (tests only)",
            "debug.verifyRcFieldCells: also compute every Recurrent Complex value IvToolkit's way and compare (tests only)",
            "debug.verifyQuarkStoneClusters: also run Quark's own stone cluster loop and compare the blocks set (tests only)",
            "debug.verifyCapabilityCandidates: also ask every provider and compare (tests only)",
            "debug.verifyStructureStartCache: also ask again for every remembered no and compare (tests only)",
            "debug.verifyPathNodeCache: also work out every remembered node type again and compare (tests only)",
            "debug.verifyQualityToolsModifiers: also collect Quality Tools' modifiers its own way and compare (tests only)",
            "debug.verifyItemRestCache: also run the scan for every skipped item and compare (tests only)",
            "debug.verifyFastTicks: also walk every pending tick the vanilla way and compare (slow, tests only)",
            "debug.verifyReadAhead: re-read every read-ahead chunk from disk and check it is identical (slow, tests only)");

    public static int workerThreads;
    public static boolean chunkLoading;
    public static int ioThreads;
    public static boolean prefetch;
    public static int prefetchExtra;
    public static int lookaheadTicks;
    public static int cacheSize;
    public static boolean writeChecker;
    public static boolean footprint;
    public static boolean beaconFix;
    public static boolean rconFix;
    public static boolean shareNbtKeys;
    public static boolean unloadUnwatched;
    public static boolean terrain;
    public static boolean terrainNether;
    public static boolean terrainEnd;
    public static int terrainPrefetchRadius;
    public static int terrainMaxJobs;
    public static boolean terrainAlwaysThreaded;
    public static java.util.Set<String> terrainAllowedMixins = java.util.Collections.emptySet();
    public static java.util.Set<String> chunkSavingAllowedMixins = java.util.Collections.emptySet();
    public static boolean stats;
    public static boolean verifyReadAhead;
    public static boolean chunkSaving;
    public static boolean fastWrites;
    public static boolean verifySave;
    public static boolean lightStats;
    public static boolean lightThread;
    public static boolean rcValueCache;
    public static boolean fastTicks;
    public static boolean verifyFastTicks;
    public static boolean verifyRcValueCache;
    public static boolean quarkStoneClusters;
    public static boolean rcFieldCells;
    public static boolean verifyRcFieldCells;
    public static boolean verifyQuarkStoneClusters;
    public static boolean dataArray;
    public static boolean capabilityCandidates;
    public static boolean deferCascades;
    public static boolean skipUngeneratedNotify;
    public static boolean guarded;
    public static String guardGenerators;
    public static int guardMargin;
    public static boolean verifyGuarded;
    public static boolean verifyGuardedControl;
    public static boolean verifyCapabilityCandidates;
    public static boolean pathNodeCache;
    public static int genBudgetMs;
    public static boolean genAhead;
    public static int genAheadBudgetMs;
    public static int genAheadMarginMs;
    public static int genAheadRings;
    public static int genAheadLookaheadTicks;
    public static int genAheadMaxLoaded;
    public static int announceUpcoming;
    public static boolean qualityToolsModifiers;
    public static boolean potionCoreHealthTag;
    public static boolean itemRestCache;
    public static boolean verifyItemRestCache;
    public static boolean verifyQualityToolsModifiers;
    public static boolean verifyPathNodeCache;
    public static boolean structureStartCache;
    public static boolean iceAndFireCaveNoUpdates;
    public static String structureStartKinds;
    public static boolean verifyStructureStartCache;
    public static boolean stages;
    public static boolean parallel;
    public static boolean worldgenThread;
    /**
     * client.optifineChunkUpdateScale: OptiFine's per-frame chunk update limit times this (1 = OptiFine's own, 0 = no
     * limit). Replaces client.optifineChunkUpdates (lifting the limit cost about 20% of client fps while flying).
     */
    public static int optifineChunkUpdateScale;
    public static int prebuildNearby;
    /** client.waitForNeighbors: see NeighborWait. */
    public static boolean waitForNeighbors;
    /** client.buildQueueWindow: most render chunks queued for the builders at once (0 off); see NeighborWait. */
    public static int buildQueueWindow;
    /** chunks.sendPacing: see ChunkSendPacer. */
    public static boolean sendPacing;
    /** chunks.sendRateUnreported: chunks per tick for players whose client reports no rate (0 unpaced). */
    public static double sendRateUnreported;
    /** client.chunkRateReport, client.chunkRateBudgetMs, client.chunkRateBacklog: see ChunkRateClient. */
    public static boolean chunkRateReport;
    public static double chunkRateBudgetMs;
    public static int chunkRateBacklog;
    /** client.threadedNearBuilds: see ChunkRateClient. */
    public static boolean threadedNearBuilds;
    /** client.gcNotice: see GcNotice. */
    public static boolean gcNotice;
    public static boolean worldgenThreadGenerators;
    public static boolean worldgenThreadGenerate;
    public static boolean worldgenThreadReadLoaded;
    /** worldgen.moveFailing: a generator that throws or blocks on the worldgen thread runs on the server from then on. */
    public static boolean moveFailing;
    /** worldgen.stuckSeconds: how long a generator may block on the worldgen thread before it is given up on; 0 = forever. */
    public static int stuckSeconds;
    /** worldgen.threadBiomes: the worldgen thread asks its own copy of a vanilla biome provider; see WorldgenBiomes. */
    public static boolean worldgenThreadBiomes;
    public static boolean parallelKeepOrder;
    public static int parallelThreads;
    public static int parallelBatch;
    public static int parallelMargin;
    /** P7 W2: worker jobs take one world-data lock instead of escaping on world data. */
    public static boolean parallelWorldDataLock;
    /** P7 W2: a drain loads its jobs' margin chunks before the rounds, so margin-1 leases can run on workers. */
    public static boolean parallelLoadMargin;
    /** P7 W2: most margin chunks one drain loads (only for jobs of chunks a player watches). */
    public static int parallelMarginLoads;
    /** P7 W3: a job of a chunk no player watches waits in the queue until its whole lease is loaded (gen-ahead fills it). */
    public static boolean parallelWaitForLease;
    public static String parallelGenerators;
    public static String parallelExclusive;

    private static boolean loaded;

    /** P7 W1, widened for one measured run (2026-12-07): family generators on neither list, under the second lock. */
    public static final String PARALLEL_EXCLUSIVE_EXTRA = "com.exiledradio.backportcore.structure.ScatteredStructure$Driver,"
            + "com.exiledradio.wildupdatebackport.deepdark.DeepDarkFeatures,"
            + "com.exiledradio.villagerbackport.village.modern.OutpostGenerator,"
            + "com.exiledradio.gamedropsbackport.sulfurcaves.SulfurCavesGen";

    /** P7 W1: the world generators the worldgen scan found PARALLEL (WorldgenScan, Dregora set, 2026-12). */
    public static final String PARALLEL_GENERATORS = "com.exiledradio.cavesandcliffsbackport.powdersnow.PowderSnowGenerator,com.exiledradio.backportcore.worldgen.DeferredPlacement$Generator,com.exiledradio.netherupdatebackport.blocks.NetherGoldGeneration,com.exiledradio.netherupdatebackport.netherite.AncientDebrisGeneration,com.exiledradio.netherupdatebackport.stone.BlackstoneGeneration,com.exiledradio.trailsandtalesbackport.archaeology.Population$Edge,com.exiledradio.trailsandtalesbackport.smithing.copy.CopperOreGenerator,com.exiledradio.trickytrialsbackport.copper.CopperOreGenerator,com.exiledradio.trickytrialsbackport.tuff.TuffGenerator,com.exiledradio.updateaquaticbackport.bubble.BubbleGenerator,com.exiledradio.villagerbackport.fox.BerryBushGenerator,cd4017be.api.recipes.OreGenHandler,svenhjol.charm.world.generator.AbandonedCrateGenerator,svenhjol.charm.world.generator.NetherGoldDepositGenerator,com.Fishmod.mod_LavaCow.worldgen.StructureGenerator,thedarkcolour.futuremc.world.gen.feature.AncientDebrisWorldGen,thedarkcolour.futuremc.world.gen.feature.BambooWorldGen,thedarkcolour.futuremc.world.gen.feature.FlowerWorldGen,thedarkcolour.futuremc.world.gen.feature.SeagrassWorldGen,vazkii.quark.world.world.ArchaeologistHouseGenerator,vazkii.quark.world.world.BasaltGenerator,vazkii.quark.world.world.BiotiteGenerator,vazkii.quark.world.world.BrokenPortalGenerator,vazkii.quark.world.world.CaveRootGenerator,vazkii.quark.world.world.ClayGenerator,vazkii.quark.world.world.CrystalCaveGenerator,vazkii.quark.world.world.FairyRingGenerator,vazkii.quark.world.world.MonsterBoxGenerator,vazkii.quark.world.world.NetherFossilGenerator,vazkii.quark.world.world.ObsidianSpikeGenerator,vazkii.quark.world.world.PirateShipGenerator,vazkii.quark.world.world.SakuraTreeGenerator,vazkii.quark.world.world.SmokerGenerator,vazkii.quark.world.world.SpeleothemGenerator,artifacts.common.worldgen.WorldGenUndergroundChest,com.chaosthedude.realistictorches.worldgen.TorchGenerator,com.dhanantry.scapeandrunparasites.world.gen.WorldGenCustomStructures,net.silentchaos512.lib.world.WorldGeneratorSL,snownee.snow.SnowGenerator,cd4017be.dimstack.worldgen.BlockReplacer,cd4017be.dimstack.worldgen.OreGenHandler,net.blay09.mods.waystones.worldgen.LegacyWorldGen,com.yungnickyoung.minecraft.yungslaw.world.BlockGenerator,com.lycanitesmobs.core.worldgen.WorldGeneratorFluids,com.alcatrazescapee.notreepunching.world.WorldGenRocks,nc.worldgen.decoration.BushGenerator,nc.worldgen.decoration.WorldGenBush";

    private MultiCoreConfig() {
    }

    public static synchronized void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        Path file = Paths.get("config", "multicore.properties");
        Properties p = new Properties();
        if (Files.isRegularFile(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                p.load(in);
            } catch (IOException e) {
                Log.LOGGER.warn("Could not read {}, using defaults", file, e);
            }
        }
        int before = p.size();
        workerThreads = intValue(p, "workers.threads", 0);
        chunkLoading = boolValue(p, "chunkLoading.enabled", true);
        ioThreads = intValue(p, "chunkLoading.ioThreads", 0);
        prefetch = boolValue(p, "chunkLoading.prefetch", true);
        prefetchExtra = intValue(p, "chunkLoading.prefetchExtra", 2);
        lookaheadTicks = intValue(p, "chunkLoading.lookaheadTicks", 40);
        cacheSize = intValue(p, "chunkLoading.cacheSize", 1024);
        writeChecker = boolValue(p, "debug.writeChecker", false);
        footprint = boolValue(p, "debug.footprint", false);
        beaconFix = boolValue(p, "fixes.beaconOnServerThread", true);
        rconFix = boolValue(p, "fixes.rconOnServerThread", true);
        shareNbtKeys = boolValue(p, "fixes.shareNbtKeys", true);
        unloadUnwatched = boolValue(p, "fixes.unloadUnwatchedChunks", true);
        chunkSaving = boolValue(p, "chunkSaving.enabled", true);
        fastWrites = boolValue(p, "chunkSaving.fastWrites", true);
        terrain = boolValue(p, "terrain.enabled", true);
        terrainNether = boolValue(p, "terrain.nether", true);
        terrainEnd = boolValue(p, "terrain.end", true);
        terrainPrefetchRadius = intValue(p, "terrain.prefetchRadius", 3);
        terrainMaxJobs = intValue(p, "terrain.maxJobs", 1024);
        terrainAlwaysThreaded = boolValue(p, "debug.terrainAlwaysThreaded", false);
        terrainAllowedMixins = listValue(p, "terrain.allowedMixins");
        chunkSavingAllowedMixins = listValue(p, "chunkSaving.allowedMixins");
        stats = boolValue(p, "debug.stats", false);
        verifyReadAhead = boolValue(p, "debug.verifyReadAhead", false);
        verifySave = boolValue(p, "debug.verifySave", false);
        lightStats = boolValue(p, "debug.lightStats", false);
        lightThread = boolValue(p, "light.thread", true);
        rcValueCache = boolValue(p, "population.rcValueCache", true);
        fastTicks = boolValue(p, "chunkSaving.fastTicks", true);
        verifyFastTicks = boolValue(p, "debug.verifyFastTicks", false);
        verifyRcValueCache = boolValue(p, "debug.verifyRcValueCache", false);
        rcFieldCells = boolValue(p, "population.rcFieldCells", true);
        verifyRcFieldCells = boolValue(p, "debug.verifyRcFieldCells", false);
        quarkStoneClusters = boolValue(p, "population.quarkStoneClusters", true);
        verifyQuarkStoneClusters = boolValue(p, "debug.verifyQuarkStoneClusters", false);
        dataArray = boolValue(p, "entities.dataArray", true);
        capabilityCandidates = boolValue(p, "entities.capabilityCandidates", false);
        deferCascades = boolValue(p, "population.deferCascades", false);
        skipUngeneratedNotify = boolValue(p, "population.skipUngeneratedNotify", false);
        guarded = boolValue(p, "population.guarded", false);
        guardGenerators = p.getProperty("population.guardGenerators");
        if (guardGenerators == null) {
            guardGenerators = com.exiledradio.multicore.population.GeneratorGuard.DEFAULT_LIST;
            p.setProperty("population.guardGenerators", guardGenerators);
        }
        guardMargin = intValue(p, "population.guardMargin", 1);
        verifyGuarded = boolValue(p, "debug.verifyGuarded", false);
        verifyGuardedControl = boolValue(p, "debug.verifyGuardedControl", false);
        verifyCapabilityCandidates = boolValue(p, "debug.verifyCapabilityCandidates", false);
        pathNodeCache = boolValue(p, "entities.pathNodeCache", true);
        genBudgetMs = intValue(p, "chunks.genBudgetMs", 0);
        genAhead = boolValue(p, "chunks.genAhead", false);
        genAheadBudgetMs = intValue(p, "chunks.genAheadBudgetMs", 15);
        genAheadMarginMs = intValue(p, "chunks.genAheadMarginMs", 5);
        genAheadRings = intValue(p, "chunks.genAheadRings", 2);
        genAheadLookaheadTicks = intValue(p, "chunks.genAheadLookaheadTicks", 60);
        genAheadMaxLoaded = intValue(p, "chunks.genAheadMaxLoaded", 1024);
        announceUpcoming = intValue(p, "chunks.announceUpcoming", 24);
        verifyPathNodeCache = boolValue(p, "debug.verifyPathNodeCache", false);
        structureStartCache = boolValue(p, "structures.startCache", true);
        iceAndFireCaveNoUpdates = boolValue(p, "population.iceAndFireCaveNoUpdates", false);
        structureStartKinds = p.getProperty("structures.startCacheKinds");
        if (structureStartKinds == null) {
            structureStartKinds = com.exiledradio.multicore.structures.StartCache.DEFAULT_LIST;
            p.setProperty("structures.startCacheKinds", structureStartKinds);
        }
        verifyStructureStartCache = boolValue(p, "debug.verifyStructureStartCache", false);
        stages = boolValue(p, "worldgen.stages", true);
        parallel = boolValue(p, "worldgen.parallel", false);
        worldgenThread = boolValue(p, "worldgen.thread", true);
        optifineChunkUpdateScale = intValue(p, "client.optifineChunkUpdateScale", 1);
        boolean droppedOld = p.remove("client.optifineChunkUpdates") != null;
        prebuildNearby = intValue(p, "client.prebuildNearby", 2);
        waitForNeighbors = boolValue(p, "client.waitForNeighbors", false);
        buildQueueWindow = intValue(p, "client.buildQueueWindow", 100);
        sendPacing = boolValue(p, "chunks.sendPacing", true);
        sendRateUnreported = intValue(p, "chunks.sendRateUnreported", 0);
        chunkRateReport = boolValue(p, "client.chunkRateReport", true);
        chunkRateBudgetMs = intValue(p, "client.chunkRateBudgetMs", 7);
        chunkRateBacklog = intValue(p, "client.chunkRateBacklog", 0);
        threadedNearBuilds = boolValue(p, "client.threadedNearBuilds", true);
        gcNotice = boolValue(p, "client.gcNotice", true);
        worldgenThreadGenerators = boolValue(p, "worldgen.threadGenerators", true);
        worldgenThreadGenerate = boolValue(p, "worldgen.threadGenerate", true);
        worldgenThreadReadLoaded = boolValue(p, "worldgen.threadReadLoaded", true);
        moveFailing = boolValue(p, "worldgen.moveFailing", true);
        stuckSeconds = intValue(p, "worldgen.stuckSeconds", 20);
        worldgenThreadBiomes = boolValue(p, "worldgen.threadBiomes", true);
        parallelThreads = intValue(p, "worldgen.parallelThreads", 0);
        parallelKeepOrder = boolValue(p, "worldgen.parallelKeepOrder", false);
        parallelBatch = intValue(p, "worldgen.parallelBatch", 32);
        parallelMargin = intValue(p, "worldgen.parallelMargin", 1);
        parallelWorldDataLock = boolValue(p, "worldgen.parallelWorldDataLock", false);
        parallelLoadMargin = boolValue(p, "worldgen.parallelLoadMargin", false);
        parallelMarginLoads = intValue(p, "worldgen.parallelMarginLoads", 32);
        parallelWaitForLease = boolValue(p, "worldgen.parallelWaitForLease", false);
        parallelGenerators = p.getProperty("worldgen.parallelGenerators", PARALLEL_GENERATORS);
        parallelExclusive = p.getProperty("worldgen.parallelExclusive",
                com.exiledradio.multicore.population.GeneratorGuard.DEFAULT_LIST + "," + PARALLEL_EXCLUSIVE_EXTRA);
        qualityToolsModifiers = boolValue(p, "entities.qualityToolsModifiers", true);
        potionCoreHealthTag = boolValue(p, "entities.potionCoreHealthTag", true);
        itemRestCache = boolValue(p, "entities.itemRestCache", true);
        verifyItemRestCache = boolValue(p, "debug.verifyItemRestCache", false);
        verifyQualityToolsModifiers = boolValue(p, "debug.verifyQualityToolsModifiers", false);
        if (p.size() != before || droppedOld || !Files.exists(file)) {
            try {
                Files.createDirectories(file.getParent());
                try (OutputStream out = Files.newOutputStream(file)) {
                    p.store(new java.io.OutputStreamWriter(out, StandardCharsets.ISO_8859_1), HEADER);
                }
            } catch (IOException e) {
                Log.LOGGER.warn("Could not write {}", file, e);
            }
        }
    }

    public static int resolvedWorkerThreads() {
        int cores = Runtime.getRuntime().availableProcessors();
        return workerThreads > 0 ? workerThreads : Math.max(2, cores - 2);
    }

    public static int resolvedIoThreads() {
        int cores = Runtime.getRuntime().availableProcessors();
        return ioThreads > 0 ? ioThreads : Math.max(2, Math.min(6, cores / 4));
    }

    private static final java.util.List<String> CHANGED = new java.util.ArrayList<>();

    /** "key=value" for every setting that is not its default. */
    public static java.util.List<String> changed() {
        return CHANGED;
    }

    private static int intValue(Properties p, String key, int def) {
        int v = readInt(p, key, def);
        if (v != def) {
            CHANGED.add(key + "=" + v);
        }
        return v;
    }

    private static int readInt(Properties p, String key, int def) {
        String v = p.getProperty(key);
        if (v == null) {
            p.setProperty(key, Integer.toString(def));
            return def;
        }
        try {
            return Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            Log.LOGGER.warn("{}={} is not a number, using {}", key, v, def);
            return def;
        }
    }

    private static java.util.Set<String> listValue(Properties p, String key) {
        String value = p.getProperty(key);
        if (value == null) {
            p.setProperty(key, "");
            value = "";
        }
        if (!value.trim().isEmpty()) {
            CHANGED.add(key + "=" + value.trim());
        }
        java.util.Set<String> set = new java.util.HashSet<>();
        for (String a : value.split(",")) {
            if (!a.trim().isEmpty()) {
                set.add(a.trim());
            }
        }
        return set;
    }

    private static boolean boolValue(Properties p, String key, boolean def) {
        String v = p.getProperty(key);
        if (v == null) {
            p.setProperty(key, Boolean.toString(def));
            return def;
        }
        boolean b = Boolean.parseBoolean(v.trim());
        if (b != def) {
            CHANGED.add(key + "=" + b);
        }
        return b;
    }
}
