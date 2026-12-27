/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.exiledradio.multicore.chunkio.ChunkPrefetcher;
import com.exiledradio.multicore.debug.WriteChecker;
import com.exiledradio.multicore.pool.WorkerPool;
import com.exiledradio.multicore.registry.SafetyRegistry;

import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.text.TextComponentString;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInterModComms;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import net.minecraftforge.fml.common.event.FMLServerStartedEvent;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.event.FMLServerStoppingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

@Mod(modid = MultiCore.MOD_ID, name = "@{MOD_NAME}", version = "@{MOD_VERSION}", acceptableRemoteVersions = "*")
public class MultiCore {

    public static final String MOD_ID = "multicore";
    public static final Logger LOGGER = Log.LOGGER;

    private int statTicks;

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        MultiCoreConfig.load();
        LateCompat.check();
        MinecraftForge.EVENT_BUS.register(this);
        com.exiledradio.multicore.debug.CrashSection.register();
        if (MultiCoreConfig.unloadUnwatched) {
            MinecraftForge.EVENT_BUS.register(com.exiledradio.multicore.chunksave.UnwatchedChunks.class);
        }
        if (MultiCoreConfig.stats) {
            MinecraftForge.EVENT_BUS.register(com.exiledradio.multicore.debug.OrphanChunks.class);
        }
        com.exiledradio.multicore.send.ChunkSendPacer.init();
        CompatMixins.runPending();
        if (event.getSide().isClient()) {
            // Debug (debug.stats): the client's render chunk backlog every 5 s (by name: a client-only class).
            if (MultiCoreConfig.stats) {
                try {
                    MinecraftForge.EVENT_BUS.register(Class.forName("com.exiledradio.multicore.debug.ClientRenderBacklog")
                            .getDeclaredConstructor().newInstance());
                } catch (ReflectiveOperationException e) {
                    LOGGER.warn("Multi-Core client render backlog: not registered ({})", e.toString());
                }
            }
            // client.gcNotice (client-only class, by name).
            try {
                Class.forName("com.exiledradio.multicore.client.GcNotice").getMethod("register").invoke(null);
            } catch (ReflectiveOperationException e) {
                LOGGER.warn("Multi-Core G1 notice: not registered ({})", e.toString());
            }
            // chunks.sendPacing's client half and client.threadedNearBuilds (client-only class, by name).
            try {
                MinecraftForge.EVENT_BUS.register(Class.forName("com.exiledradio.multicore.client.ChunkRateClient")
                        .getDeclaredConstructor().newInstance());
            } catch (ReflectiveOperationException e) {
                LOGGER.warn("Multi-Core chunk rate client: not registered ({})", e.toString());
            }
        }
        if (MultiCoreConfig.chunkLoading) {
            MinecraftForge.EVENT_BUS.register(new ChunkPrefetcher());
        }
        // These two shape off the server thread, which is only safe with their mixins.
        if (MultiCoreConfig.terrain && LateCompat.registered() && net.minecraftforge.fml.common.Loader.isModLoaded(
                com.exiledradio.multicore.compat.uab.UpdateAquaticCompat.MODID)) {
            com.exiledradio.multicore.compat.uab.UpdateAquaticCompat.register();
        }
        if (MultiCoreConfig.terrain && net.minecraftforge.fml.common.Loader.isModLoaded(
                com.exiledradio.multicore.compat.bettercaves.BetterCavesCompat.MODID)) {
            com.exiledradio.multicore.compat.bettercaves.BetterCavesCompat.register();
        }
        if (MultiCoreConfig.terrain && net.minecraftforge.fml.common.Loader.isModLoaded(
                com.exiledradio.multicore.compat.dimstack.DimstackCompat.MODID)) {
            com.exiledradio.multicore.compat.dimstack.DimstackCompat.register();
        }
        if (MultiCoreConfig.terrain && LateCompat.registered() && net.minecraftforge.fml.common.Loader.isModLoaded(
                com.exiledradio.multicore.compat.otg.OtgCompat.MODID)) {
            com.exiledradio.multicore.compat.otg.OtgCompat.register();
        }
        LOGGER.info("Multi-Core: chunkLoading={} chunkSaving={} terrain={} beaconFix={} writeChecker={}", MultiCoreConfig.chunkLoading,
                MultiCoreConfig.chunkSaving, MultiCoreConfig.terrain, MultiCoreConfig.beaconFix, MultiCoreConfig.writeChecker);
    }

    @Mod.EventHandler
    public void imc(FMLInterModComms.IMCEvent event) {
        for (FMLInterModComms.IMCMessage m : event.getMessages()) {
            if (m.key.equals("declare") && m.isStringMessage()) {
                SafetyRegistry.INSTANCE.declareFromImc(m.getSender(), m.getStringValue());
            }
        }
    }

    @Mod.EventHandler
    public void postInit(FMLPostInitializationEvent event) {
        SafetyRegistry.INSTANCE.load();
    }

    @Mod.EventHandler
    public void serverAboutToStart(net.minecraftforge.fml.common.event.FMLServerAboutToStartEvent event) {
        com.exiledradio.multicore.light.LightThread.start();
        if (MultiCoreConfig.stages) {
            com.exiledradio.multicore.stages.Stages.linkCore();
        }
    }

    @Mod.EventHandler
    public void serverStarting(FMLServerStartingEvent event) {
        event.registerServerCommand(new Command());
        // Before the worlds load: spawn-area generation already runs Recurrent Complex.
        com.exiledradio.multicore.compat.reccomplex.RcValueCache.serverStarted();
    }

    @Mod.EventHandler
    public void serverStarted(FMLServerStartedEvent event) {
        if (MultiCoreConfig.lightStats) {
            com.exiledradio.multicore.debug.LightStats.serverStarted();
        }
        // Warm-up rule (P0): workers must not be the first to load a class. Start the pool from the server thread
        // and touch the classes the read-ahead uses before any task runs.
        WorkerPool.get();
        if (MultiCoreConfig.chunkLoading) {
            ChunkPrefetcher.serverStarted();
        }
        com.exiledradio.multicore.population.Workers.start();
    }

    @Mod.EventHandler
    public void serverStopping(FMLServerStoppingEvent event) {
        LOGGER.info("Multi-Core at stop: {}", status());
        if (com.exiledradio.multicore.population.Workers.enabled()) {
            com.exiledradio.multicore.population.Workers.stop();
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.population.Workers.stats());
            if (MultiCoreConfig.worldgenThread) {
                LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.population.WorldgenThread.stats());
            }
        }
        if (MultiCoreConfig.sendPacing) {
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.send.ChunkSendPacer.stats());
        }
        if (MultiCoreConfig.genAhead) {
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.genahead.GenAhead.stats());
        }
        if (MultiCoreConfig.announceUpcoming > 0) {
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.genahead.Upcoming.stats());
        }
        if (MultiCoreConfig.lightStats) {
            com.exiledradio.multicore.debug.LightStats.log();
        }
    }

    @Mod.EventHandler
    public void serverStopped(net.minecraftforge.fml.common.event.FMLServerStoppedEvent event) {
        com.exiledradio.multicore.light.LightThread.stop();
        // The worlds' last save happens after serverStopping: chunk saving's counters only add up here.
        if (MultiCoreConfig.chunkSaving) {
            LOGGER.info("Multi-Core after the last save: {}", com.exiledradio.multicore.chunksave.ChunkSaving.stats());
        }
        if (MultiCoreConfig.fastWrites) {
            LOGGER.info("Multi-Core after the last save: {}", com.exiledradio.multicore.chunksave.ChunkWrites.stats());
        }
        if (MultiCoreConfig.fastTicks) {
            LOGGER.info("Multi-Core after the last save: {}", com.exiledradio.multicore.ticks.FastTicks.stats());
        }
        if (MultiCoreConfig.capabilityCandidates) {
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.entities.CapabilityCandidates.stats());
        }
        if (MultiCoreConfig.qualityToolsModifiers && net.minecraftforge.fml.common.Loader.isModLoaded("qualitytools")) {
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.compat.qualitytools.QualityToolsModifiers.stats());
        }
        if (MultiCoreConfig.potionCoreHealthTag && net.minecraftforge.fml.common.Loader.isModLoaded("potioncore")) {
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.compat.potioncore.PotionCoreHealthTag.stats());
        }
        if (MultiCoreConfig.itemRestCache) {
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.items.ItemRestCache.stats());
        }
        if (MultiCoreConfig.structureStartCache) {
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.structures.StartCache.stats());
        }
        if (MultiCoreConfig.pathNodeCache) {
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.entities.PathNodeCache.stats());
        }
        if (MultiCoreConfig.deferCascades) {
            com.exiledradio.multicore.population.CascadeDeferral.logStats();
        }
        if (MultiCoreConfig.footprint) {
            com.exiledradio.multicore.debug.Footprint.log();
        }
        if (MultiCoreConfig.stages) {
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.stages.Stages.stats());
        }
        if (MultiCoreConfig.skipUngeneratedNotify) {
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.population.NotifyGate.stats());
        }
        if (MultiCoreConfig.guarded) {
            com.exiledradio.multicore.population.GeneratorGuard.logStats();
        }
        if (MultiCoreConfig.quarkStoneClusters && net.minecraftforge.fml.common.Loader.isModLoaded("quark")) {
            LOGGER.info("Multi-Core at stop: {}", com.exiledradio.multicore.compat.quark.QuarkStoneClusters.stats());
        }
    }

    @SubscribeEvent
    public void worldUnload(net.minecraftforge.event.world.WorldEvent.Unload event) {
        if (com.exiledradio.multicore.population.Workers.enabled() && !event.getWorld().isRemote) {
            com.exiledradio.multicore.population.Workers.worldUnloaded(event.getWorld());
        }
        if (MultiCoreConfig.stages) {
            com.exiledradio.multicore.stages.Stages.worldUnloaded(event.getWorld());
        }
        if (MultiCoreConfig.deferCascades && event.getWorld() instanceof net.minecraft.world.WorldServer) {
            com.exiledradio.multicore.population.CascadeDeferral.forget((net.minecraft.world.WorldServer) event.getWorld());
        }
        if (MultiCoreConfig.terrain && !event.getWorld().isRemote) {
            com.exiledradio.multicore.terrain.TerrainPipeline.worldUnloaded(event.getWorld());
            if (net.minecraftforge.fml.common.Loader.isModLoaded("openterraingenerator")) {
                com.exiledradio.multicore.compat.otg.OtgPipeline.worldUnloaded(event.getWorld());
            }
        }
    }

    @SubscribeEvent
    public void chunkUnload(net.minecraftforge.event.world.ChunkEvent.Unload event) {
        if (MultiCoreConfig.stages && !event.getWorld().isRemote) {
            com.exiledradio.multicore.stages.Stages.unloaded(event.getWorld(), event.getChunk().x, event.getChunk().z);
        }
    }

    @SubscribeEvent
    public void worldTick(TickEvent.WorldTickEvent event) {
        if (MultiCoreConfig.stages && event.phase == TickEvent.Phase.START && !event.world.isRemote) {
            com.exiledradio.multicore.stages.Stages.tick((net.minecraft.world.WorldServer) event.world);
        }
        if (event.phase == TickEvent.Phase.START && !event.world.isRemote
                && com.exiledradio.multicore.population.Workers.enabled()) {
            com.exiledradio.multicore.population.Workers.drain((net.minecraft.world.WorldServer) event.world);
        }
    }

    @SubscribeEvent
    public void serverTick(TickEvent.ServerTickEvent event) {
        if (MultiCoreConfig.genAhead) {
            if (event.phase == TickEvent.Phase.START) {
                com.exiledradio.multicore.genahead.GenAhead.tickStart();
            } else {
                com.exiledradio.multicore.genahead.GenAhead.tickEnd(net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance());
            }
        }
        if (event.phase == TickEvent.Phase.START && MultiCoreConfig.worldgenThread) {
            com.exiledradio.multicore.population.WorldgenThread.runTasks();
        }
        if (event.phase == TickEvent.Phase.END && MultiCoreConfig.worldgenThread) {
            com.exiledradio.multicore.population.WorldgenThread.serverSafePoint();
        }
        if (event.phase == TickEvent.Phase.END && MultiCoreConfig.announceUpcoming > 0) {
            com.exiledradio.multicore.genahead.Upcoming.tickEnd();
        }
        if (event.phase == TickEvent.Phase.START && MultiCoreConfig.footprint) {
            com.exiledradio.multicore.debug.Footprint.tick();
        }
        if (event.phase == TickEvent.Phase.END && MultiCoreConfig.deferCascades) {
            com.exiledradio.multicore.population.CascadeDeferral.drain();
        }
        if (event.phase == TickEvent.Phase.END && MultiCoreConfig.stats && ++statTicks % 6000 == 0) {
            LOGGER.info("Multi-Core: {}", status());
        }
    }

    static String status() {
        StringBuilder b = new StringBuilder();
        b.append("pool=").append(WorkerPool.get().threads()).append(" queued=").append(WorkerPool.get().queued())
                .append(" failures=").append(WorkerPool.get().failures());
        if (MultiCoreConfig.chunkLoading) {
            b.append(" | chunkLoading ").append(ChunkPrefetcher.stats());
        }
        if (MultiCoreConfig.chunkSaving) {
            b.append(" | ").append(com.exiledradio.multicore.chunksave.ChunkSaving.stats());
        }
        if (MultiCoreConfig.terrain) {
            b.append(" | ").append(com.exiledradio.multicore.terrain.TerrainPipeline.stats());
            if (net.minecraftforge.fml.common.Loader.isModLoaded("openterraingenerator")) {
                b.append(" | ").append(com.exiledradio.multicore.compat.otg.OtgPipeline.stats());
            }
        }
        if (MultiCoreConfig.rcValueCache && net.minecraftforge.fml.common.Loader.isModLoaded("reccomplex")) {
            b.append(" | ").append(com.exiledradio.multicore.compat.reccomplex.RcValueCache.stats());
        }
        if (MultiCoreConfig.quarkStoneClusters && net.minecraftforge.fml.common.Loader.isModLoaded("quark")) {
            b.append(" | ").append(com.exiledradio.multicore.compat.quark.QuarkStoneClusters.stats());
        }
        if (MultiCoreConfig.fastTicks) {
            b.append(" | ").append(com.exiledradio.multicore.ticks.FastTicks.stats());
        }
        if (MultiCoreConfig.writeChecker) {
            b.append(" | writeChecker offThreadWrites=").append(WriteChecker.total());
        }
        return b.toString();
    }

    static final class Command extends CommandBase {
        @Override
        public String getName() {
            return "multicore";
        }

        @Override
        public String getUsage(ICommandSender sender) {
            return "/multicore [status|checker]";
        }

        @Override
        public int getRequiredPermissionLevel() {
            return 2;
        }

        @Override
        public void execute(MinecraftServer server, ICommandSender sender, String[] args) {
            if (args.length == 0 || args[0].equals("status")) {
                for (String line : com.exiledradio.multicore.debug.CrashSection.lines(false)) {
                    sender.sendMessage(new TextComponentString(line));
                }
                if (args.length > 0) {
                    LOGGER.info("Multi-Core status: {}", status());
                    sender.sendMessage(new TextComponentString("The full counters are in the log."));
                }
                return;
            }
            sender.sendMessage(new TextComponentString("Multi-Core: " + status()));
            if (args.length > 0 && args[0].equals("checker")) {
                for (Map.Entry<String, AtomicLong> e : WriteChecker.seen().entrySet()) {
                    sender.sendMessage(new TextComponentString(e.getValue().get() + "x " + e.getKey()));
                }
            }
        }
    }
}
