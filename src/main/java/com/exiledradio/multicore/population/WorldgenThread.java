/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.population;

import com.exiledradio.multicore.debug.Stacks;
import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;

/**
 * P8.3 prototype (worldgen.thread, tests only, needs worldgen.stages): one worldgen thread runs the queued
 * populations one at a time, in queue order, while the server ticks.
 *
 * <p>The server thread hands a population over at the start of a world tick (its light synced and its chunk lit, as
 * vanilla does first) and commits it after the thread is done (held block ticks, entity spawns, tile entity list adds,
 * client notices, light checks; then the settle test). Until then the chunk counts as not populated for settling, is
 * not saved, not unloaded and not random-ticked, and the population's 2 x 2 (its lease) is read from a table, never
 * from the chunk provider's map.
 *
 * <p>Anything the guard would have stopped (a chunk outside the lease, world data, state every world shares, entity
 * searches) is a <b>safe point</b> instead: the worldgen thread waits until the server thread reaches the end of its
 * tick, which then parks (running chunk loads the worldgen thread asks for) until the worldgen thread is done with
 * the step it was in. Nothing is undone or run twice. A server-thread write into a chunk the running population leases
 * waits for that population.
 */
public final class WorldgenThread {

    private static final Object MON = new Object();
    private static volatile Thread thread;
    private static volatile boolean running;

    // Jobs: handed over (server), done (worldgen thread). Guarded by MON.
    private static final ArrayDeque<Workers.Job> TODO = new ArrayDeque<>();
    private static final ArrayDeque<Workers.Job> DONE = new ArrayDeque<>();
    private static Workers.Job current;
    /** The server is reading a leased chunk into a packet: no population starts until packetDone. */
    private static boolean packet;

    // Safe point handshake. Guarded by MON.
    private static boolean want;
    private static boolean granted;
    private static Supplier<?> request;
    private static Object answer;
    private static Throwable answerFailure;
    private static boolean answered;

    /** Server thread only: chunks whose population is handed over and not committed, per world (count of leases). */
    private static final Map<World, Long2IntOpenHashMap> LEASED = new IdentityHashMap<>();
    private static final Map<World, it.unimi.dsi.fastutil.longs.LongOpenHashSet> PENDING = new IdentityHashMap<>();

    // Counters.
    private static long handed, committed, failed, grants, requests, serverWaits, skippedSaves, skippedUnloads;
    private static long grantNanos, serverWaitNanos, commitNanos, handNanos;
    private static final LongAdder THREAD_NANOS = new LongAdder();
    private static final LongAdder SAFE_WAIT_NANOS = new LongAdder();
    private static final LongAdder SAFE_POINTS = new LongAdder();
    /** Safe points by reason and first mod frame: count and nanoseconds waited. */
    private static final ConcurrentHashMap<String, long[]> SITES = new ConcurrentHashMap<>();

    private WorldgenThread() {
    }

    public static boolean enabled() {
        return MultiCoreConfig.worldgenThread && MultiCoreConfig.stages;
    }

    private static boolean viewEventsRegistered;

    static synchronized void start() {
        if (thread != null) {
            return;
        }
        running = true;
        // A new server (a second world in one game): its thread is found again, not the last server's.
        serverThread = null;
        savePause = 0;
        thread = newThread();
        thread.start();
        if (MultiCoreConfig.worldgenThreadReadLoaded && !viewEventsRegistered) {
            viewEventsRegistered = true;
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(ViewEvents.class);
        }
        Log.LOGGER.info("Multi-Core: worldgen.thread on (P8.3 prototype): populations run on one worldgen thread, "
                + "generators {}", MultiCoreConfig.worldgenThreadGenerators ? "too" : "on the server at commit");
    }

    public static boolean onWorldgenThread() {
        return Thread.currentThread() == thread;
    }

    static boolean isWorldgenThread() {
        return Thread.currentThread() == thread;
    }

    // ---- the worldgen thread ----

    /** Thrown into a run the server gave up on, at its next look at the world: an Error, past mods' catch blocks. */
    static final class GivenUp extends Error {
        GivenUp() {
            super("Multi-Core gave up on this world generation run: it was blocked too long", null, false, false);
        }
    }

    /** What a call run on the server thread threw: the mod's own fault there, so the server fails as the plain game would. */
    static final class ServerFailure extends Error {
        ServerFailure(Throwable cause) {
            super(cause);
        }
    }

    /** A step the server gave up on, as its failure. */
    private static final class Stuck extends RuntimeException {
        Stuck(StackTraceElement[] at) {
            super("blocked for over " + MultiCoreConfig.stuckSeconds + " s on the worldgen thread");
            setStackTrace(at);
        }
    }

    /** The run on the worldgen thread now. */
    private static volatile GeneratorGuard.Guard runningGuard;
    /** When the worldgen thread last began something or came back from the server. */
    private static volatile long progressAt;
    /** The worldgen thread is waiting for the server (a safe point, a call it runs). */
    private static volatile boolean parked;
    private static volatile long interruptedAt;
    private static long gaveUp, serverTasksRun;
    private static boolean pumping;

    static void running(GeneratorGuard.Guard g) {
        runningGuard = g;
    }

    /** Worldgen thread. */
    static void progress() {
        progressAt = System.nanoTime();
        interruptedAt = 0;
    }

    /** Whether a failure came from {@link #supervise}'s interrupt. */
    static boolean interrupted(Throwable t) {
        if (interruptedAt != 0) {
            return true;
        }
        for (int i = 0; t != null && i < 8; i++, t = t.getCause()) {
            if (t instanceof InterruptedException) {
                return true;
            }
        }
        return false;
    }

    /**
     * Server thread, each tick and while it waits for the worldgen thread: a generator there that makes no progress.
     * One waiting for a task it gave the server gets that task run; one still blocked after worldgen.stuckSeconds is
     * interrupted; 5 s later the server gives up on its thread and starts another.
     */
    private static void supervise(boolean serverWaits) {
        Thread t = thread;
        if (t == null || !MultiCoreConfig.moveFailing || MultiCoreConfig.stuckSeconds <= 0 || serving
                || Thread.currentThread() != serverThread) {
            return;
        }
        long now = System.nanoTime();
        long quiet = now - progressAt;
        if (quiet < 100_000_000L || parked) {
            return;
        }
        synchronized (MON) {
            if (current == null && currentGen == null) {
                return;
            }
        }
        boolean blocked = t.getState() != Thread.State.RUNNABLE;
        if (serverWaits && blocked && now - taskLook > 50_000_000L) {
            taskLook = now;
            if (waitsForTask(t)) {
                runServerTasks();
            }
        }
        long since = interruptedAt;
        if (since == 0) {
            if (quiet > MultiCoreConfig.stuckSeconds * 1_000_000_000L * (blocked ? 1 : 6)) {
                interruptedAt = now;
                t.interrupt();
            }
        } else if (now - since > 5_000_000_000L) {
            giveUp(t);
        }
    }

    private static long taskLook;

    /** Whether the thread waits for the result of a task (MinecraftServer.callFromMainThread(...).get()). */
    private static boolean waitsForTask(Thread t) {
        for (StackTraceElement f : t.getStackTrace()) {
            String c = f.getClassName();
            if (c.startsWith("java.util.concurrent.") && c.contains("Future") || c.startsWith("com.google.common.util.concurrent.")) {
                return true;
            }
            if (!c.startsWith("java.") && !c.startsWith("jdk.") && !c.startsWith("sun.")) {
                return false;
            }
        }
        return false;
    }

    /** Tasks the worldgen thread gave the server ({@link #task}). */
    private static final java.util.concurrent.ConcurrentLinkedQueue<java.util.concurrent.FutureTask<?>> TASKS =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static long tasksRun;

    /** Worldgen thread: MinecraftServer.callFromMainThread, without the lock the server holds while it runs its tasks. */
    public static <V> com.google.common.util.concurrent.ListenableFuture<V> task(java.util.concurrent.Callable<V> call) {
        com.google.common.util.concurrent.ListenableFutureTask<V> t = com.google.common.util.concurrent.ListenableFutureTask.create(call);
        TASKS.add(t);
        return t;
    }

    static boolean hasTasks() {
        return !TASKS.isEmpty();
    }

    /** Server thread, start of each tick, before a full save and at the stop: what is queued now, oldest first. */
    public static void runTasks() {
        for (int n = TASKS.size(); n > 0; n--) {
            java.util.concurrent.FutureTask<?> t = TASKS.poll();
            if (t == null) {
                return;
            }
            tasksRun++;
            net.minecraft.util.Util.runTask(t, Log.LOGGER);
            if (interruptedAt == 0) {
                progressAt = System.nanoTime(); // a thread that waited for it gets its time to go on (a paused game runs none)
            }
        }
    }

    /** Tasks given to the server while it waits: a generator is waiting for one of them. */
    private static void runServerTasks() {
        net.minecraft.server.MinecraftServer s = net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
        if (s == null) {
            return;
        }
        runTasks();
        if (pumping) {
            return; // inside one of the game's own tasks already: only what the thread itself gave, which is what it waits for
        }
        pumping = true;
        try {
            while (true) {
                java.util.concurrent.FutureTask<?> task;
                synchronized (s.futureTaskQueue) {
                    task = s.futureTaskQueue.poll();
                }
                if (task == null) {
                    return;
                }
                serverTasksRun++;
                net.minecraft.util.Util.runTask(task, Log.LOGGER);
            }
        } finally {
            pumping = false;
        }
    }

    /** Server thread: the blocked run is left behind (it may touch nothing more), its step remembered as the server's. */
    private static void giveUp(Thread old) {
        StackTraceElement[] at = old.getStackTrace();
        Workers.Job j;
        Gen gen;
        GeneratorGuard.Guard g;
        synchronized (MON) {
            j = current;
            gen = currentGen;
            g = runningGuard;
            if (g == null || (j == null && gen == null) || thread != old) {
                return;
            }
            g.cancelled = true;
            current = null;
            currentGen = null;
            granted = false;
            want = false;
            request = null;
            structureDepth = 0;
            interruptedAt = 0;
            thread = newThread();
            if (j != null) {
                j.abandoned = true;
                DONE.addLast(j);
            }
            if (gen != null) {
                gen.failure = new Stuck(at);
                gen.done = true;
            }
            MON.notifyAll();
        }
        gaveUp++;
        thread.start();
        net.minecraftforge.fml.common.IWorldGenerator running = g.running;
        Stuck why = new Stuck(at);
        if (gen != null) {
            Class<?> c = gen.provider.chunkGenerator.getClass();
            ServerSide.move(ServerSide.GENERATE + c.getName(), c, "terrain generation was blocked", why, at);
        } else if (running != null) {
            Class<?> c = GeneratorGuard.inner(running);
            ServerSide.move(c.getName(), c, "a world generator was blocked", why, at);
        } else {
            Class<?> c = j.generator.getClass();
            ServerSide.move(ServerSide.POPULATE + c.getName(), c, "chunk population was blocked", why, at);
        }
        Log.LOGGER.warn("Multi-Core: gave up on a blocked worldgen thread and started another ({} so far)", gaveUp);
    }

    private static Thread newThread() {
        Thread t = new Thread(SidedThreadGroups.SERVER, WorldgenThread::loop, gaveUp == 0 && thread == null
                ? "Multi-Core Worldgen" : "Multi-Core Worldgen #" + (gaveUp + 2));
        t.setDaemon(true);
        return t;
    }

    private static void loop() {
        while (running) {
            Workers.Job j = null;
            Gen gen = null;
            Thread.interrupted();
            synchronized (MON) {
                if (Thread.currentThread() != thread) {
                    return;
                }
                // Paused for a world-data save: only the server's own generation requests run.
                while (running && GEN_SYNC.isEmpty() && (savePause > 0 || packet || (TODO.isEmpty() && GEN_ASYNC.isEmpty()))) {
                    try {
                        MON.wait(50);
                    } catch (InterruptedException e) {
                        // A late interrupt of supervise(): nothing is running here.
                    }
                }
                if (!running) {
                    return;
                }
                if (!GEN_SYNC.isEmpty()) {
                    gen = GEN_SYNC.pollFirst();
                } else {
                    // Nearest to a player first, generation or population (a tie goes to population, which finishes
                    // chunks): when the thread can't keep up, the holes are at the edge of view, not next to players.
                    Gen bg = null;
                    long bgd = Long.MAX_VALUE;
                    for (Gen c : GEN_ASYNC) {
                        long d = playerDistance(c.world, c.x, c.z);
                        if (bg == null || d < bgd) {
                            bgd = d;
                            bg = c;
                        }
                    }
                    Workers.Job bj = null;
                    long bjd = Long.MAX_VALUE;
                    for (Workers.Job c : TODO) {
                        long d = playerDistance(c.world, c.x, c.z);
                        if (bj == null || d < bjd) {
                            bjd = d;
                            bj = c;
                        }
                    }
                    if (bg != null && (bj == null || bgd < bjd && !finishing)) {
                        gen = bg;
                        GEN_ASYNC.remove(bg);
                    } else {
                        j = bj;
                        TODO.remove(bj);
                        current = j;
                    }
                }
                currentGen = gen;
                parked = false;
                progress();
            }
            if (gen != null) {
                runGen(gen);
                synchronized (MON) {
                    if (Thread.currentThread() != thread) {
                        return;
                    }
                    if (granted) {
                        granted = false;
                        want = false;
                    }
                    currentGen = null;
                    structureDepth = 0;
                    gen.done = true;
                    MON.notifyAll();
                }
                continue;
            }
            long t = System.nanoTime();
            try {
                Workers.runOnThread(j);
            } catch (ServerFailure e) {
                j.serverFailure = e.getCause();
            } catch (Throwable e) {
                j.failure = e instanceof RuntimeException ? (RuntimeException) e : new RuntimeException(e);
            }
            THREAD_NANOS.add(System.nanoTime() - t);
            synchronized (MON) {
                if (Thread.currentThread() != thread) {
                    return;
                }
                if (granted) {
                    // A safe point still held at the end of a job.
                    granted = false;
                    want = false;
                }
                current = null;
                structureDepth = 0;
                DONE.addLast(j);
                MON.notifyAll();
            }
        }
    }

    /**
     * Worldgen thread: waits for the server's next safe point and keeps the world until {@link #release}. Called by
     * the guard where a P7 job escaped.
     */
    static void safePoint(GeneratorGuard.Guard g, String why) {
        if (g.cancelled) {
            throw new GivenUp();
        }
        if (g.exclusive) {
            return;
        }
        parked = true;
        try {
            waitForSafePoint(g, why);
        } finally {
            parked = false;
            progress();
        }
    }

    private static void waitForSafePoint(GeneratorGuard.Guard g, String why) {
        long t = System.nanoTime();
        boolean implicit = false;
        synchronized (MON) {
            want = true;
            MON.notifyAll();
            int told = 0;
            while (!granted) {
                if (generating() && serverFrozenOnUs()) {
                    // The server is BLOCKED on a structure lock this thread holds, inside recreateStructures (a disk
                    // load): it can do nothing until this thread lets the lock go, and it lets it go only after this
                    // access. One access, not the rest of the step (the lock may be let go before the step ends).
                    implicit = true;
                    want = false;
                    break;
                }
                try {
                    MON.wait(generating() ? 2 : 1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("worldgen thread interrupted at a safe point");
                }
                if (g.cancelled) {
                    throw new GivenUp();
                }
                if (!granted && told < 3 && System.nanoTime() - t > (10_000_000_000L << told) && serverThread != null) {
                    // Prototype watchdog: the server is stuck (likely on a lock this thread holds).
                    told++;
                    java.lang.management.ThreadInfo info = java.lang.management.ManagementFactory.getThreadMXBean()
                            .getThreadInfo(new long[] {serverThread.getId()}, true, false)[0];
                    StringBuilder b = new StringBuilder();
                    if (info != null) {
                        b.append(" state ").append(info.getThreadState()).append(", lock ").append(info.getLockName())
                                .append(" owned by ").append(info.getLockOwnerName());
                        for (StackTraceElement e : info.getStackTrace()) {
                            b.append(System.lineSeparator()).append("    at ").append(e);
                        }
                    }
                    if (told == 1) {
                        b.append(System.lineSeparator()).append("  worldgen thread:");
                        for (StackTraceElement e : Thread.currentThread().getStackTrace()) {
                            b.append(System.lineSeparator()).append("    at ").append(e);
                        }
                    }
                    Log.LOGGER.error("Multi-Core worldgen thread: no safe point for {} s ({}), server thread:{}",
                            (System.nanoTime() - t) / 1_000_000_000L, why, b);
                }
            }
        }
        long waited = System.nanoTime() - t;
        if (implicit) {
            IMPLICIT.increment();
            IMPLICIT_SITES.computeIfAbsent(g.name + " | " + why + " | " + frozenAt, k -> new LongAdder()).increment();
            SAFE_WAIT_NANOS.add(waited);
            return;
        }
        g.exclusive = true;
        SAFE_POINTS.increment();
        SAFE_WAIT_NANOS.add(waited);
        String site = Stacks.walk(s -> s.map(f -> f.getClassName() + "." + f.getMethodName())
                .filter(c -> !c.startsWith("java.") && !c.startsWith("jdk.") && !c.startsWith("net.minecraft.")
                        && !c.startsWith("net.minecraftforge.") && !c.startsWith("com.exiledradio.multicore."))
                .findFirst().orElse("?"));
        long[] s = SITES.computeIfAbsent(g.name + " | " + why + " | " + site, k -> new long[2]);
        synchronized (s) {
            s[0]++;
            s[1] += waited;
        }
    }

    private static final LongAdder IMPLICIT = new LongAdder();
    private static final Map<String, LongAdder> IMPLICIT_SITES = new java.util.concurrent.ConcurrentHashMap<>();
    /** Where the server was blocked at the last implicit grant: the lock, then its first frames outside the JDK. */
    private static String frozenAt = "?";

    /** Worldgen thread: the server is BLOCKED on a monitor this thread owns, inside IChunkGenerator.recreateStructures. */
    private static boolean serverFrozenOnUs() {
        Thread st = serverThread;
        if (st == null) {
            return false;
        }
        java.lang.management.ThreadInfo info = java.lang.management.ManagementFactory.getThreadMXBean().getThreadInfo(st.getId(), 48);
        if (info == null || info.getThreadState() != Thread.State.BLOCKED || info.getLockOwnerId() != Thread.currentThread().getId()) {
            return false;
        }
        // Not MON: this check runs holding MON, so a server just entering a MON block (queueing a generation, handing
        // a population over) looks blocked on this thread, and is about to run on, not frozen.
        if (info.getLockInfo() != null && info.getLockInfo().getIdentityHashCode() == System.identityHashCode(MON)) {
            return false;
        }
        StringBuilder at = new StringBuilder(String.valueOf(info.getLockName()).replaceAll("@.*", "")).append(" <");
        int n = 0;
        for (StackTraceElement e : info.getStackTrace()) {
            if (e.getClassName().startsWith("java.") || e.getClassName().startsWith("jdk.")) {
                continue;
            }
            at.append(' ').append(e.getClassName().replaceAll(".*[.]", "")).append('.').append(e.getMethodName());
            if (++n == 4) {
                break;
            }
        }
        frozenAt = at.toString();
        // Blocked on a monitor this thread holds (recreateStructures' structure lock, C&C's Pipeline in its world tick
        // while this thread replays its journal under it, ...): the server can do nothing until this thread lets the
        // lock go, which it does only after this access. Waiting for a safe point instead would never end.
        return true;
    }

    /** Worldgen thread: gives the world back (the end of a step). */
    static void release(GeneratorGuard.Guard g) {
        if (g == null || !g.exclusive) {
            return;
        }
        g.exclusive = false;
        if (g.cancelled) {
            return;
        }
        synchronized (MON) {
            granted = false;
            want = false;
            MON.notifyAll();
        }
    }

    /** Worldgen thread, at a safe point: runs the call on the server thread (chunk loads and generation). */
    @SuppressWarnings("unchecked")
    static <T> T onServer(Supplier<T> call) {
        synchronized (MON) {
            if (!granted) {
                throw new IllegalStateException("onServer outside a safe point");
            }
            if (Thread.currentThread() != thread) {
                throw new GivenUp();
            }
            request = call;
            answered = false;
            parked = true;
            MON.notifyAll();
            // Not interruptible: the server is running the call.
            while (!answered) {
                try {
                    MON.wait();
                } catch (InterruptedException e) {
                    // supervise() does not interrupt a parked thread: a late one.
                }
            }
            parked = false;
            progress();
            Throwable f = answerFailure;
            answerFailure = null;
            Object a = answer;
            answer = null;
            if (f != null) {
                throw new ServerFailure(f);
            }
            return (T) a;
        }
    }

    // ---- the server thread ----

    /** Server thread, end of each tick: grants a waiting safe point and serves it until it is given back. */
    public static void serverSafePoint() {
        if (thread == null) {
            return;
        }
        if (MultiCoreConfig.worldgenThreadReadLoaded) {
            seedViews();
        }
        snapshotPlayers();
        if (generating() && ++pruneTick >= 5) {
            pruneTick = 0;
            pruneRequests();
        }
        if (provideTop != 0) {
            provideTop = 0;
        }
        supervise(false);
        synchronized (MON) {
            serverGen = 0;
        }
        answerWaiting();
    }

    /** Server thread: grants a safe point the worldgen thread waits for, if any. */
    static void answerWaiting() {
        synchronized (MON) {
            if (!want || granted) {
                return;
            }
            granted = true;
            grants++;
            MON.notifyAll();
        }
        serve(() -> false);
    }

    /** Server thread, the world granted: runs requests until the grant ends or done says stop waiting. */
    private static void serve(java.util.function.BooleanSupplier done) {
        long t = System.nanoTime();
        while (true) {
            Supplier<?> r;
            synchronized (MON) {
                while (granted && request == null && !done.getAsBoolean()) {
                    try {
                        MON.wait(100);
                        if (interruptedAt != 0 || System.nanoTime() - progressAt > 100_000_000L) {
                            break;
                        }
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                if (request == null) {
                    if (!granted || done.getAsBoolean()) {
                        break;
                    }
                    r = null;
                } else {
                    r = request;
                    request = null;
                }
            }
            if (r == null) {
                supervise(true);
                continue;
            }
            synchronized (MON) {
                requests++;
            }
            Object a = null;
            Throwable f = null;
            boolean was = serving;
            serving = true;
            try {
                a = r.get();
            } catch (Throwable e) {
                f = e;
            } finally {
                serving = was;
            }
            synchronized (MON) {
                answer = a;
                answerFailure = f;
                answered = true;
                MON.notifyAll();
            }
        }
        grantNanos += System.nanoTime() - t;
    }

    /**
     * Server thread: waits until the running population is done (a server write into a chunk it leases), granting
     * its safe points meanwhile.
     */
    static void waitForCurrent(String why) {
        Workers.Job j;
        synchronized (MON) {
            j = current;
        }
        if (j == null) {
            return;
        }
        long t = System.nanoTime();
        serverWaits++;
        final Workers.Job wait = j;
        synchronized (MON) {
            serverWaiting = true;
            MON.notifyAll();
        }
        try {
            waitLoop(() -> current != wait);
        } finally {
            synchronized (MON) {
                serverWaiting = false;
            }
        }
        long n = System.nanoTime() - t;
        serverWaitNanos += n;
        serverWaitSite(why, n);
    }

    /** Server waits for the worldgen thread by reason and the server's call site: count and nanoseconds. */
    private static final Map<String, long[]> SERVER_SITES = new java.util.HashMap<>();

    private static void serverWaitSite(String why, long nanos) {
        String site = Stacks.walk(st -> st.map(f -> f.getClassName() + "." + f.getMethodName())
                .filter(c -> !c.startsWith("java.") && !c.startsWith("jdk.") && !c.startsWith("com.exiledradio.multicore.")
                        && !c.contains("$multicore$") && !c.startsWith("net.minecraft.world.World.")
                        && !c.startsWith("net.minecraft.world.chunk.Chunk.") && !c.startsWith("net.minecraft.world.gen.ChunkProviderServer."))
                .limit(3).reduce((a, b) -> a + " < " + b).orElse("?"));
        long[] c = SERVER_SITES.computeIfAbsent(why + " | " + site, k -> new long[2]);
        c[0]++;
        c[1] += nanos;
    }

    private static void waitLoop(java.util.function.BooleanSupplier done) {
        while (true) {
            synchronized (MON) {
                if (done.getAsBoolean()) {
                    break;
                }
                if (want && !granted) {
                    granted = true;
                    grants++;
                    MON.notifyAll();
                }
            }
            serve(done);
            supervise(true);
            synchronized (MON) {
                if (!done.getAsBoolean() && !want) {
                    try {
                        MON.wait(5);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
    }

    /** Server thread only: world-data saves in progress (the worldgen thread starts nothing new while above 0). */
    private static int savePause;
    private static long savePauses, savePauseNanos;

    /**
     * Server thread, HEAD of MapStorage.saveAllData: the worldgen thread finishes the step it is in (its safe points
     * served) and starts nothing new until {@link #resumeAfterSave}.
     */
    public static void pauseForSave() {
        if (thread == null || !onServerThread()) {
            return;
        }
        long t = System.nanoTime();
        synchronized (MON) {
            savePause++;
            if (savePause > 1) {
                return;
            }
            MON.notifyAll();
        }
        waitLoop(() -> current == null && currentGen == null);
        savePauses++;
        savePauseNanos += System.nanoTime() - t;
    }

    /** Server thread, RETURN of MapStorage.saveAllData. */
    public static void resumeAfterSave() {
        if (thread == null || !onServerThread()) {
            return;
        }
        synchronized (MON) {
            if (savePause > 0) {
                savePause--;
            }
            MON.notifyAll();
        }
    }

    /**
     * Server thread, a world's own generator is about to work on it (Caves and Cliffs upgrading an old chunk as it loads):
     * the worldgen thread ends the step it is in and starts none until {@link #generatorDone}, since generators keep their
     * buffers in fields. In a call the server runs for the worldgen thread that one stands still already.
     */
    public static void generatorStart() {
        if (!serving) {
            pauseForSave();
        }
    }

    public static void generatorDone() {
        if (!serving) {
            resumeAfterSave();
        }
    }

    /** Server stopping: a save or an upgrade that threw leaves its pause behind, and the stop would wait for good. */
    static void clearPause() {
        synchronized (MON) {
            savePause = 0;
            MON.notifyAll();
        }
    }

    /** Server thread: waits until the worldgen thread is out of its populate step (granting its safe points). */
    private static void waitForPopulateStep() {
        long t = System.nanoTime();
        serverWaits++;
        synchronized (MON) {
            serverWaiting = true;
            MON.notifyAll();
        }
        try {
            waitLoop(() -> structureDepth == 0 || (current == null && currentGen == null));
        } finally {
            synchronized (MON) {
                serverWaiting = false;
            }
        }
        long n = System.nanoTime() - t;
        serverWaitNanos += n;
        serverWaitSite("chunk load in a step", n);
    }

    /** Server thread: whether the chunk is leased by a population running or waiting on the worldgen thread. */
    static boolean leased(World world, int cx, int cz) {
        Long2IntOpenHashMap m = LEASED.get(world);
        return m != null && m.containsKey(ChunkPos.asLong(cx, cz));
    }

    /** Server thread: the chunk's own population was handed over and is not committed yet. */
    public static boolean pending(World world, int cx, int cz) {
        it.unimi.dsi.fastutil.longs.LongOpenHashSet s = PENDING.get(world);
        return s != null && s.contains(ChunkPos.asLong(cx, cz));
    }

    /** Whether server writes are checked against the running population's lease. */
    static boolean watching() {
        return thread != null;
    }

    /** Server thread is serving a safe point (the worldgen thread is parked on it). */
    private static boolean serving;

    /** Server thread: whether a write to this position must wait for the running population. */
    static void beforeServerWrite(World world, int bx, int bz) {
        if (thread == null || isWorldgenThread() || serving) {
            return;
        }
        Long2IntOpenHashMap m = LEASED.get(world);
        if (m == null || m.isEmpty()) {
            return;
        }
        Workers.Job j;
        synchronized (MON) {
            j = current;
        }
        if (j != null && j.world == world && j.leaseHas(bx >> 4, bz >> 4)) {
            waitForCurrent("write into a lease");
        }
    }

    private static long generateWaits;

    // Structure locks (MapGenStructure's synchronized generateStructure / recursiveGenerate). Guarded by MON.
    /** Worldgen thread's depth inside them. */
    private static int structureDepth;
    /** Server thread's depth inside chunk loads that may generate. */
    private static int serverGen;
    /** The server is in waitForCurrent (parked for this thread, not generating). */
    private static boolean serverWaiting;
    private static long structureEntryWaits;
    /** Server thread only: per provideChunk / loadChunk call, whether it counted in serverGen. */
    private static int[] provideMarks = new int[64];
    private static int provideTop;

    /**
     * Server thread, HEAD of provideChunk / loadChunk. A chunk load or generation can take a MapGenStructure lock;
     * if the worldgen thread holds one, it would wait for a safe point this tick never reaches, so the server waits
     * for the running population first. Else it marks itself generating, and the worldgen thread waits to enter one.
     */
    public static boolean serverProvideHead(ChunkProviderServer provider, int x, int z) {
        if (thread == null || Thread.currentThread() != serverThread) {
            return false;
        }
        int mark = 0;
        // With threadGenerate a chunk not on disk is generated on the worldgen thread (the server only waits for it,
        // granting safe points), so only a disk load (recreateStructures) can take a structure lock here.
        // A disk load does not wait either: if it blocks on a structure lock the worldgen thread holds, that thread
        // treats the frozen server as its safe point (serverFrozenOnUs).
        if (!serving && !generating() && provider.getLoadedChunk(x, z) == null) {
            while (true) {
                synchronized (MON) {
                    if ((current == null && currentGen == null) || structureDepth == 0) {
                        serverGen++;
                        mark = 1;
                        break;
                    }
                }
                generateWaits++;
                waitForPopulateStep();
            }
        }
        if (provideTop == provideMarks.length) {
            provideMarks = java.util.Arrays.copyOf(provideMarks, provideTop * 2);
        }
        provideMarks[provideTop++] = mark;
        return true;
    }

    /** Whether this is the server thread (as far as the worldgen thread knows it). */
    public static boolean onServerThread() {
        return Thread.currentThread() == serverThread();
    }

    /** Server thread, RETURN of provideChunk / loadChunk. */
    public static void serverProvideReturn() {
        if (thread == null || Thread.currentThread() != serverThread || provideTop == 0) {
            return;
        }
        if (provideMarks[--provideTop] != 0) {
            synchronized (MON) {
                serverGen--;
                MON.notifyAll();
            }
        }
    }

    /**
     * Worldgen thread, before a population's populate step (it takes MapGenStructure locks the server's chunk
     * generation needs): not while the server generates a chunk, and the server's generation waits for it.
     */
    public static void enterStructure() {
        if (!isWorldgenThread()) {
            return;
        }
        synchronized (MON) {
            boolean waited = false;
            while (serverGen > 0 && !serverWaiting && !granted) {
                waited = true;
                try {
                    MON.wait(1);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (waited) {
                structureEntryWaits++;
            }
            structureDepth++;
        }
    }

    /** Worldgen thread, after the populate step. */
    public static void exitStructure() {
        if (!isWorldgenThread()) {
            return;
        }
        synchronized (MON) {
            if (structureDepth > 0) {
                structureDepth--;
            }
        }
    }

    /** Server thread, chunk saves: a chunk whose population is not committed is saved later. */
    public static boolean skipSave(Chunk chunk) {
        if (thread == null || !leased(chunk.getWorld(), chunk.x, chunk.z)) {
            return false;
        }
        skippedSaves++;
        held(chunk);
        return true;
    }

    private static long heldPackets;
    /** Whole-chunk updates held by holdPacket, per player chunk map; server thread only. */
    private static final Map<net.minecraft.server.management.PlayerChunkMap, java.util.List<net.minecraft.server.management.PlayerChunkMapEntry>> HELD_UPDATES = new IdentityHashMap<>();

    /**
     * Server thread, before a whole-chunk packet (first send, a resend of many changes): true holds it while a
     * population leases the chunk (it may be writing there now). A server serving a safe point has the thread parked.
     */
    public static boolean holdPacket(Chunk chunk) {
        if (thread == null || chunk == null || serving || isWorldgenThread() || !leased(chunk.getWorld(), chunk.x, chunk.z)) {
            return false;
        }
        heldPackets++;
        return true;
    }

    private static long packetWaits;

    /**
     * Server thread, a whole-chunk packet is being built, by whoever (holdPacket only asks before 1.12's own sends; Nether
     * Update's light repair builds one itself): the population writing in the chunk ends first and none starts until
     * {@link #packetDone}. Else the chunk can grow while it is read: "writerIndex exceeds maxCapacity", a server crash.
     */
    public static void packetStart(Chunk chunk) {
        if (thread == null || serving || Thread.currentThread() != serverThread || !leased(chunk.getWorld(), chunk.x, chunk.z)) {
            return;
        }
        while (true) {
            synchronized (MON) {
                if (current == null || current.world != chunk.getWorld() || !current.leaseHas(chunk.x, chunk.z)) {
                    packet = true;
                    return;
                }
            }
            packetWaits++;
            waitForCurrent("a chunk packet");
        }
    }

    /** Server thread: the packet is built. */
    public static void packetDone() {
        if (thread == null || Thread.currentThread() != serverThread) {
            return;
        }
        synchronized (MON) {
            if (packet) {
                packet = false;
                MON.notifyAll();
            }
        }
    }

    /**
     * How many populations of a world may be handed over and not begun: about 100 ms of work. Each one leases 4 x 4 chunks,
     * which are not sent, saved or unloaded until it is committed, and a full save waits for all of them; with hundreds
     * handed over, chunks beside players stayed away and autosaves froze the server for many seconds.
     */
    static int room() {
        double each = committed == 0 ? 10e6 : Math.max(1e5, THREAD_NANOS.sum() / (double) committed);
        return (int) Math.max(4, Math.min(64, 100e6 / each));
    }

    /**
     * How far from a player the populations of a world are that are handed over and not begun, nearest first. One counts only
     * against those farther away: the thread takes the nearest work first, generation too, so those a player left behind
     * stay for long, and must not keep the ones around the player out.
     */
    static long[] waiting(World world) {
        long[] d;
        int n = 0;
        synchronized (MON) {
            d = new long[TODO.size()];
            for (Workers.Job j : TODO) {
                if (j.world == world) {
                    d[n++] = playerDistance(world, j.x, j.z);
                }
            }
        }
        d = java.util.Arrays.copyOf(d, n);
        java.util.Arrays.sort(d);
        return d;
    }

    /** Server thread: an update held by holdPacket, marked dirty again at the next PlayerChunkMap tick. */
    public static void heldUpdate(net.minecraft.server.management.PlayerChunkMap map, net.minecraft.server.management.PlayerChunkMapEntry e) {
        HELD_UPDATES.computeIfAbsent(map, k -> new java.util.ArrayList<>()).add(e);
    }

    /** Server thread, PlayerChunkMap.tick HEAD. */
    public static void redoHeldUpdates(net.minecraft.server.management.PlayerChunkMap map) {
        if (HELD_UPDATES.isEmpty()) {
            return;
        }
        java.util.List<net.minecraft.server.management.PlayerChunkMapEntry> l = HELD_UPDATES.remove(map);
        if (l != null) {
            for (net.minecraft.server.management.PlayerChunkMapEntry e : l) {
                map.entryChanged(e);
            }
        }
    }

    /** Server thread: a leased chunk is not unloaded. */
    public static boolean skipUnload(Chunk chunk) {
        if (thread == null || !leased(chunk.getWorld(), chunk.x, chunk.z)) {
            return false;
        }
        skippedUnloads++;
        held(chunk);
        return true;
    }

    /** Chunks a lease kept from a save or an unload, per world: both are asked again once the lease is back. */
    private static final Map<World, it.unimi.dsi.fastutil.longs.LongOpenHashSet> HELD_CHUNKS = new IdentityHashMap<>();

    private static void held(Chunk chunk) {
        HELD_CHUNKS.computeIfAbsent(chunk.getWorld(), k -> new it.unimi.dsi.fastutil.longs.LongOpenHashSet())
                .add(ChunkPos.asLong(chunk.x, chunk.z));
    }

    /**
     * Server thread, start of a world tick: a chunk whose lease is back is saved and unloaded as if it had been free.
     * Without this it waited for the next autosave (45 s), while the chunks around it were on disk already: a crash in
     * between lost the decorations they had placed in it.
     */
    static void releaseHeld(WorldServer world) {
        it.unimi.dsi.fastutil.longs.LongOpenHashSet s = HELD_CHUNKS.get(world);
        if (s == null || s.isEmpty()) {
            return;
        }
        ChunkProviderServer p = world.getChunkProvider();
        for (it.unimi.dsi.fastutil.longs.LongIterator it = s.iterator(); it.hasNext(); ) {
            long k = it.nextLong();
            int x = (int) k;
            int z = (int) (k >> 32);
            if (leased(world, x, z)) {
                continue;
            }
            it.remove();
            Chunk c = p.loadedChunks.get(k);
            if (c == null) {
                continue;
            }
            c.markDirty(); // ChunkProviderServer.saveChunks marked it saved
            if (!world.getPlayerChunkMap().contains(x, z)) {
                p.queueUnload(c);
            }
        }
    }

    private static long saveWaits, saveWaitNanos, saveWaitMax, takenBack;

    /** Server thread: undoes {@link #hand} for every population not begun. Nothing of them is in the world yet. */
    private static void takeBack() {
        java.util.List<Workers.Job> back;
        synchronized (MON) {
            back = new java.util.ArrayList<>(TODO);
            TODO.clear();
        }
        for (Workers.Job j : back) {
            unlease(j);
            j.lease = null;
            Workers.putBack(j);
            takenBack++;
            handed--;
        }
    }

    private static void unlease(Workers.Job j) {
        Long2IntOpenHashMap m = LEASED.get(j.world);
        for (int x = j.minX; x <= j.maxX; x++) {
            for (int z = j.minZ; z <= j.maxZ; z++) {
                long k = ChunkPos.asLong(x, z);
                if (m != null && m.addTo(k, -1) <= 1) {
                    m.remove(k);
                }
            }
        }
        it.unimi.dsi.fastutil.longs.LongOpenHashSet s = PENDING.get(j.world);
        if (s != null) {
            s.remove(ChunkPos.asLong(j.x, j.z));
        }
    }

    /**
     * Server thread, before all chunks are saved: the population that runs is finished; those not begun go back in line, so
     * their chunks are saved as they are, not decorated yet, and the save does not wait for hundreds of them.
     */
    static void finishForSave() {
        if (thread == null || serving || isWorldgenThread()) {
            return;
        }
        long t = System.nanoTime();
        takeBack();
        finishAll();
        t = System.nanoTime() - t;
        saveWaits++;
        saveWaitNanos += t;
        saveWaitMax = Math.max(saveWaitMax, t);
    }

    /** Server thread: hands a job over (its lease taken). */
    private static volatile Thread serverThread;

    static void hand(Workers.Job j) {
        long t = System.nanoTime();
        serverThread = Thread.currentThread();
        WorldgenBiomes.prepare(j.world);
        Long2IntOpenHashMap m = LEASED.computeIfAbsent(j.world, k -> new Long2IntOpenHashMap());
        ChunkProviderServer p = j.world.getChunkProvider();
        int n = j.maxX - j.minX + 1;
        j.lease = new Chunk[n * (j.maxZ - j.minZ + 1)];
        for (int x = j.minX; x <= j.maxX; x++) {
            for (int z = j.minZ; z <= j.maxZ; z++) {
                j.lease[(x - j.minX) * (j.maxZ - j.minZ + 1) + (z - j.minZ)] = p.getLoadedChunk(x, z);
                m.addTo(ChunkPos.asLong(x, z), 1);
            }
        }
        PENDING.computeIfAbsent(j.world, k -> new it.unimi.dsi.fastutil.longs.LongOpenHashSet()).add(ChunkPos.asLong(j.x, j.z));
        handed++;
        synchronized (MON) {
            TODO.addLast(j);
            MON.notifyAll();
        }
        handNanos += System.nanoTime() - t;
    }

    /** Server thread: the jobs done so far, in order, with their leases given back. */
    static void commitDone() {
        packetDone();
        while (true) {
            Workers.Job j;
            synchronized (MON) {
                j = DONE.pollFirst();
            }
            if (j == null) {
                return;
            }
            long t = System.nanoTime();
            unlease(j);
            if (j.failure != null) {
                failed++;
                if (failed <= 20) {
                    Log.LOGGER.warn("Multi-Core worldgen thread: population of {},{} failed in {}", j.x, j.z, j.step, j.failure);
                }
            }
            committed++;
            if (j.serverFailure != null) {
                // As the plain game: a generator that throws on the server thread ends it, with the mod's own trace.
                Throwable f = j.serverFailure;
                if (f instanceof RuntimeException) {
                    throw (RuntimeException) f;
                }
                if (f instanceof Error) {
                    throw (Error) f;
                }
                throw new IllegalStateException(f);
            }
            Workers.commitThreadJob(j);
            commitNanos += System.nanoTime() - t;
        }
    }

    /** Server thread: waits for every handed job and commits it (world unload, server stop, pregenhash). */
    static void finishAll() {
        if (thread == null) {
            return;
        }
        finishing = true;
        try {
            finishHanded();
        } finally {
            finishing = false;
        }
    }

    /** The server waits for every handed population: none waits behind the generation of new chunks nearer to a player. */
    private static volatile boolean finishing;

    private static void finishHanded() {
        while (true) {
            boolean idle;
            synchronized (MON) {
                idle = TODO.isEmpty() && current == null;
            }
            commitDone();
            if (idle) {
                synchronized (MON) {
                    if (DONE.isEmpty() && TODO.isEmpty() && current == null) {
                        return;
                    }
                }
                continue;
            }
            waitForCurrent("finish all");
            // Populations still in line while the thread generates: that step may ask for the world, or wait for a task,
            // and no population runs until it ends.
            answerWaiting();
            supervise(true);
            synchronized (MON) {
                if (current == null && !TODO.isEmpty()) {
                    try {
                        MON.wait(5);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }
    }

    static void stop() {
        finishAll();
        TASKS.clear();
        synchronized (MON) {
            GEN_ASYNC.clear();
            for (Gen g : GEN_SYNC) {
                g.failure = new IllegalStateException("server stopping");
                g.done = true;
            }
            GEN_SYNC.clear();
        }
        REQUESTED.clear();
        running = false;
        synchronized (MON) {
            MON.notifyAll();
        }
        Thread old = thread;
        if (old != null && old != Thread.currentThread()) {
            // Out of its step before the next server starts one (it would run on with this server's queues). The terrain it
            // generates may still ask for the world, or wait for a task: answered here, as in a tick.
            long end = System.nanoTime() + 30_000_000_000L;
            try {
                while (old.isAlive() && System.nanoTime() - end < 0) {
                    answerWaiting();
                    supervise(true);
                    old.join(5L);
                    old = thread; // supervise may have given up on it
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            if (old.isAlive()) {
                // It may touch nothing more: the next world's thread would share its safe points with it.
                synchronized (MON) {
                    if (runningGuard != null) {
                        runningGuard.cancelled = true;
                    }
                    MON.notifyAll();
                }
                Log.LOGGER.warn("Multi-Core worldgen thread: still running 30 s after the server stopped");
            }
            TASKS.clear();
        }
        thread = null;
        serverThread = null;
        synchronized (MON) {
            current = null;
            currentGen = null;
            TODO.clear();
            DONE.clear();
            packet = false;
            granted = false;
            want = false;
            structureDepth = 0;
        }
        PLAYERS.clear();
    }

    static int queued() {
        synchronized (MON) {
            return TODO.size() + (current != null ? 1 : 0);
        }
    }

    // ---- worldgen.threadGenerate (P8, option c): chunk generation on the worldgen thread too ----

    /** A chunk generation for the worldgen thread. done, chunk and failure are guarded by MON. */
    static final class Gen {
        final WorldServer world;
        final ChunkProviderServer provider;
        final int x;
        final int z;
        Chunk chunk;
        Throwable failure;
        boolean done;
        /** Asked for by the stages send ring: a -x / -z neighbor a chunk in view needs to settle (often outside the view). */
        boolean ring;

        Gen(WorldServer world, int x, int z) {
            WorldgenBiomes.prepare(world);
            this.world = world;
            this.provider = world.getChunkProvider();
            this.x = x;
            this.z = z;
        }
    }

    private static final ArrayDeque<Gen> GEN_SYNC = new ArrayDeque<>();
    private static final ArrayDeque<Gen> GEN_ASYNC = new ArrayDeque<>();
    private static Gen currentGen;
    /** Server thread only: generations players' chunk map asked for and has not taken yet, per world. */
    private static final Map<World, it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Gen>> REQUESTED = new IdentityHashMap<>();
    /** Requests not taken yet, per world (generated ones wait in memory, unsaved). */
    private static final int MAX_REQUESTED = 256;
    private static int pruneTick;
    private static long genSync, genAsync, genAdopted, genDropped, genInline, genHeld, genSyncNanos, genSlowLogged,
            genSavedDropped;
    private static final LongAdder GEN_NANOS = new LongAdder();
    private static final LongAdder GEN_COUNT = new LongAdder();

    public static boolean generating() {
        return thread != null && MultiCoreConfig.worldgenThreadGenerate;
    }

    /**
     * Server thread, HEAD of PlayerChunkMapEntry.providePlayerChunk(true) for a chunk the entry has not got: true to
     * leave the entry waiting (its generation is queued on the worldgen thread, or not done), false for vanilla's
     * path (loaded, on disk, or generated and waiting to be taken: provideChunk then takes it).
     */
    /**
     * Server thread, the stages send ring: true if the chunk is not generated yet and is now asked of the worldgen thread
     * (kept while a chunk it borders on the +x / +z side is in view), false to load it as vanilla does.
     */
    public static boolean askForRing(WorldServer world, int x, int z) {
        if (!holdForGeneration(world, x, z)) {
            return false;
        }
        it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Gen> m = REQUESTED.get(world);
        Gen g = m == null ? null : m.get(ChunkPos.asLong(x, z));
        if (g != null) {
            g.ring = true;
        }
        return true;
    }

    public static boolean holdForGeneration(WorldServer world, int x, int z) {
        if (!generating() || isWorldgenThread()
                || ServerSide.has(ServerSide.GENERATE + world.getChunkProvider().chunkGenerator.getClass().getName())) {
            return false;
        }
        it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Gen> m = REQUESTED.get(world);
        if (m == null) {
            m = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
            REQUESTED.put(world, m);
        }
        long k = ChunkPos.asLong(x, z);
        Gen g = m.get(k);
        if (g == null) {
            ChunkProviderServer p = world.getChunkProvider();
            if (p.getLoadedChunk(x, z) != null || p.chunkLoader.isChunkGeneratedAt(x, z)) {
                return false;
            }
            if (m.size() >= MAX_REQUESTED) {
                return true;
            }
            g = new Gen(world, x, z);
            m.put(k, g);
            genAsync++;
            synchronized (MON) {
                GEN_ASYNC.addLast(g);
                MON.notifyAll();
            }
            return true;
        }
        synchronized (MON) {
            return !g.done;
        }
    }

    /**
     * ChunkProviderServer.provideChunk's generateChunk call. On the server thread: the chunk the worldgen thread
     * generated ahead for a player, else generated there now while the server waits (granting its safe points). On
     * the worldgen thread (a safe point's load): generated right here.
     */
    public static Chunk generate(ChunkProviderServer provider, IChunkGenerator generator, int x, int z) {
        if (!generating() || isWorldgenThread() || Thread.currentThread() != serverThread() || serving) {
            if (isWorldgenThread()) {
                genInline++;
            }
            return generator.generateChunk(x, z);
        }
        if (ServerSide.has(ServerSide.GENERATE + generator.getClass().getName())) {
            return generateHere(generator, x, z);
        }
        WorldServer w = provider.world;
        it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Gen> m = REQUESTED.get(w);
        Gen g = m == null ? null : m.remove(ChunkPos.asLong(x, z));
        boolean ahead = g != null;
        long t = System.nanoTime();
        boolean waited;
        synchronized (MON) {
            if (g == null) {
                g = new Gen(w, x, z);
                GEN_SYNC.addLast(g);
                MON.notifyAll();
            } else if (!g.done && GEN_ASYNC.remove(g)) {
                GEN_SYNC.addLast(g);
                MON.notifyAll();
            }
            waited = !g.done;
        }
        if (waited) {
            genSync++;
            final Gen wait = g;
            synchronized (MON) {
                serverWaiting = true;
                MON.notifyAll();
            }
            try {
                waitLoop(() -> wait.done);
            } finally {
                synchronized (MON) {
                    serverWaiting = false;
                }
            }
            long took = System.nanoTime() - t;
            genSyncNanos += took;
            if (took > 250_000_000L && genSlowLogged++ < 8) {
                StringBuilder s = new StringBuilder();
                StackTraceElement[] st = new Throwable().getStackTrace();
                for (int i = 1; i < Math.min(st.length, 14); i++) {
                    s.append(i == 1 ? "" : " < ").append(st[i].getClassName().replaceAll(".*\\.", "")).append('.').append(st[i].getMethodName());
                }
                Log.LOGGER.info("Multi-Core worldgen thread: server waited {} ms for generating {},{} ({}): {}", took / 1_000_000,
                        x, z, ahead ? "asked ahead" : "new", s);
            }
        }
        if (ahead) {
            genAdopted++;
        }
        Throwable f;
        Chunk c;
        synchronized (MON) {
            f = g.failure;
            c = g.chunk;
        }
        if (f != null && MultiCoreConfig.moveFailing && !(f instanceof VirtualMachineError && !(f instanceof StackOverflowError))) {
            ServerSide.move(ServerSide.GENERATE + generator.getClass().getName(), generator.getClass(), f instanceof Stuck
                    ? "terrain generation was blocked" : "terrain generation threw " + f.getClass().getSimpleName(), f, null);
            return generateHere(generator, x, z);
        }
        if (f instanceof RuntimeException) {
            throw (RuntimeException) f;
        }
        if (f instanceof Error) {
            throw (Error) f;
        }
        if (f != null) {
            throw new IllegalStateException(f);
        }
        return c;
    }

    /** Server thread: one chunk generated here, the worldgen thread idle meanwhile (they share the generator's state). */
    private static Chunk generateHere(IChunkGenerator generator, int x, int z) {
        pauseForSave();
        try {
            return generator.generateChunk(x, z);
        } finally {
            resumeAfterSave();
        }
    }

    private static Thread serverThread() {
        Thread t = serverThread;
        if (t == null) {
            net.minecraft.server.MinecraftServer s = net.minecraftforge.fml.common.FMLCommonHandler.instance().getMinecraftServerInstance();
            if (s != null && s.isCallingFromMinecraftThread()) {
                serverThread = t = Thread.currentThread();
            }
        }
        return t;
    }

    /** Worldgen thread: one generation, guarded (any look at the world is a safe point: nothing is leased). */
    private static void runGen(Gen r) {
        long t = System.nanoTime();
        // The guard's area is far away, so every chunk, write and tile entity look outside it is a safe point.
        int far = Integer.MIN_VALUE / 2;
        GeneratorGuard.Guard g = new GeneratorGuard.Guard(r.world, GeneratorGuard.Mode.GUARD, far, far, 0);
        g.job = true;
        g.threadJob = new Workers.Job(r.world, r.x, r.z);
        g.name = "generate";
        GeneratorGuard.setCurrent(g);
        runningGuard = g;
        enterStructure();
        Chunk c = null;
        Throwable f = null;
        try {
            c = r.provider.chunkGenerator.generateChunk(r.x, r.z);
        } catch (Throwable e) {
            f = e;
        } finally {
            release(g);
            exitStructure();
            GeneratorGuard.setCurrent(null);
        }
        if (!g.ticks.isEmpty() || !g.entities.isEmpty() || !g.tiles.isEmpty() || !g.notices.isEmpty()) {
            if (genHeld++ < 5) {
                Log.LOGGER.warn("Multi-Core worldgen thread: generating {},{} left world work ({} ticks, {} entities, {} tiles, "
                        + "{} notices), not replayed", r.x, r.z, g.ticks.size(), g.entities.size(), g.tiles.size(), g.notices.size());
            }
        }
        GEN_NANOS.add(System.nanoTime() - t);
        GEN_COUNT.increment();
        synchronized (MON) {
            if (!g.cancelled) {
                r.chunk = c;
                r.failure = f;
            }
        }
    }

    /** Per world, its players' chunk x, z pairs (server thread writes each tick end, worldgen thread reads). */
    private static final Map<World, int[]> PLAYERS = new java.util.concurrent.ConcurrentHashMap<>();

    /** Server thread, tick end: where the players are, for the worldgen thread's nearest-first pick. */
    private static void snapshotPlayers() {
        for (WorldServer w : net.minecraftforge.common.DimensionManager.getWorlds()) {
            // The chunk map's players (as vanilla's chunk loading uses), not the world's list: fake players too.
            java.util.List<net.minecraft.entity.player.EntityPlayerMP> ps =
                    ((com.exiledradio.multicore.mixin.workers.WorldgenThreadMapAccessor) w.getPlayerChunkMap()).multicore$players();
            if (ps.isEmpty()) {
                PLAYERS.remove(w);
                continue;
            }
            int[] a = new int[ps.size() * 2];
            for (int i = 0; i < ps.size(); i++) {
                net.minecraft.entity.player.EntityPlayerMP p = ps.get(i);
                a[i * 2] = net.minecraft.util.math.MathHelper.floor(p.posX) >> 4;
                a[i * 2 + 1] = net.minecraft.util.math.MathHelper.floor(p.posZ) >> 4;
            }
            PLAYERS.put(w, a);
        }
    }

    /** Worldgen thread: squared chunk distance from x, z to the world's nearest player (huge with none). */
    static long playerDistance(World world, int x, int z) {
        int[] a = PLAYERS.get(world);
        if (a == null) {
            return Long.MAX_VALUE / 2;
        }
        long best = Long.MAX_VALUE / 2;
        for (int i = 0; i < a.length; i += 2) {
            long dx = x - a[i];
            long dz = z - a[i + 1];
            best = Math.min(best, dx * dx + dz * dz);
        }
        return best;
    }

    /**
     * Server thread: drops requests no player's chunk map wants any more. One already generated is loaded (taking it,
     * as provideChunk would) and queued to unload, so it is saved: a generator that keeps state per generated chunk
     * (Caves & Cliffs' decoration journal) counts on every chunk it made reaching the region files.
     */
    private static void pruneRequests() {
        List<Gen> generated = null;
        for (Map.Entry<World, it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Gen>> e : REQUESTED.entrySet()) {
            WorldServer w = (WorldServer) e.getKey();
            for (it.unimi.dsi.fastutil.objects.ObjectIterator<Gen> it = e.getValue().values().iterator(); it.hasNext(); ) {
                Gen g = it.next();
                boolean there;
                synchronized (MON) {
                    there = g.done;
                }
                ChunkProviderServer cp = w.getChunkProvider();
                if (there && (cp.loadedChunks.containsKey(ChunkPos.asLong(g.x, g.z)) || cp.chunkLoader.isChunkGeneratedAt(g.x, g.z))) {
                    // The chunk came another way meanwhile (made at a safe point, say), so nobody takes this one. Kept, it
                    // would count towards MAX_REQUESTED for good, and with that many no new land is asked for.
                    it.remove();
                    genDropped++;
                    continue;
                }
                if (w.getPlayerChunkMap().getEntry(g.x, g.z) == null) {
                    if (g.ring && (w.getPlayerChunkMap().getEntry(g.x + 1, g.z) != null
                            || w.getPlayerChunkMap().getEntry(g.x, g.z + 1) != null
                            || w.getPlayerChunkMap().getEntry(g.x + 1, g.z + 1) != null)) {
                        // Still needed by the send ring: kept (taken by its provideChunk once done).
                        continue;
                    }
                    boolean done;
                    synchronized (MON) {
                        done = g.done;
                        if (!done && !GEN_ASYNC.remove(g)) {
                            continue;
                        }
                    }
                    if (done && g.chunk != null) {
                        if (generated == null) {
                            generated = new ArrayList<>();
                        }
                        generated.add(g);
                        continue;
                    }
                    it.remove();
                    genDropped++;
                }
            }
        }
        if (generated != null) {
            for (Gen g : generated) {
                ChunkProviderServer p = ((WorldServer) g.world).getChunkProvider();
                // generate() takes the request (still in REQUESTED) instead of generating again.
                Chunk c = p.provideChunk(g.x, g.z);
                if (c != null) {
                    p.queueUnload(c);
                }
                genSavedDropped++;
            }
        }
    }

    /** Server thread, world unload: its requests are forgotten. */
    static void forgetWorld(World world) {
        WorldgenBiomes.forget(world);
        PLAYERS.remove(world);
        HELD_CHUNKS.remove(world);
        it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Gen> m = REQUESTED.remove(world);
        if (m == null) {
            return;
        }
        synchronized (MON) {
            GEN_ASYNC.removeIf(g -> g.world == world);
        }
    }

    // ---- worldgen.threadReadLoaded: the worldgen thread reads loaded chunks without parking the server ----

    /** Per world, the server's loaded chunks (written by the server thread on load / unload, read by the worldgen thread). */
    private static final ConcurrentHashMap<World, ConcurrentHashMap<Long, Chunk>> VIEWS = new ConcurrentHashMap<>();
    private static final LongAdder VIEW_READS = new LongAdder();

    /** The world's loaded-chunk copy, or null when there is none (yet). */
    static Map<Long, Chunk> loadedView(World world) {
        return MultiCoreConfig.worldgenThreadReadLoaded ? VIEWS.get(world) : null;
    }

    static void viewRead() {
        VIEW_READS.increment();
    }

    /** Server thread, tick end: a copy for each world that has none yet, from its chunk provider. */
    private static void seedViews() {
        for (WorldServer w : net.minecraftforge.common.DimensionManager.getWorlds()) {
            if (!VIEWS.containsKey(w)) {
                ConcurrentHashMap<Long, Chunk> m = new ConcurrentHashMap<>();
                for (Chunk c : w.getChunkProvider().getLoadedChunks()) {
                    m.put(ChunkPos.asLong(c.x, c.z), c);
                }
                VIEWS.put(w, m);
            }
        }
    }

    /** Keeps the copies current (server thread: Chunk.onLoad / onUnload). */
    public static final class ViewEvents {
        private ViewEvents() {
        }

        @net.minecraftforge.fml.common.eventhandler.SubscribeEvent
        public static void load(net.minecraftforge.event.world.ChunkEvent.Load e) {
            ConcurrentHashMap<Long, Chunk> m = VIEWS.get(e.getWorld());
            if (m != null) {
                Chunk c = e.getChunk();
                m.put(ChunkPos.asLong(c.x, c.z), c);
            }
        }

        @net.minecraftforge.fml.common.eventhandler.SubscribeEvent
        public static void unload(net.minecraftforge.event.world.ChunkEvent.Unload e) {
            ConcurrentHashMap<Long, Chunk> m = VIEWS.get(e.getWorld());
            if (m != null) {
                Chunk c = e.getChunk();
                m.remove(ChunkPos.asLong(c.x, c.z), c);
            }
        }

        @net.minecraftforge.fml.common.eventhandler.SubscribeEvent
        public static void worldUnload(net.minecraftforge.event.world.WorldEvent.Unload e) {
            VIEWS.remove(e.getWorld());
        }
    }

    /** One line for crash reports and /multicore status; takes no lock (the crash may be inside one). */
    public static String brief() {
        if (thread == null) {
            return enabled() ? "not running" : "off";
        }
        Workers.Job j = current;
        Gen gen = currentGen;
        GeneratorGuard.Guard g = runningGuard;
        net.minecraftforge.fml.common.IWorldGenerator running = g == null ? null : g.running;
        String now = j != null ? "decorating chunk " + j.x + "," + j.z + " in dimension " + j.world.provider.getDimension() + " (" + j.step
                + (running != null ? ", " + GeneratorGuard.inner(running).getName() : "") + ")"
                : gen != null ? "generating chunk " + gen.x + "," + gen.z + " in dimension " + gen.world.provider.getDimension() : "idle";
        return now + (parked ? ", waiting for the server thread" : "") + "; " + handed + " populations, " + GEN_COUNT.sum()
                + " chunks generated, " + failed + " failed, " + gaveUp + " blocked threads given up on";
    }

    public static String stats() {
        StringBuilder b = new StringBuilder(String.format("worldgen.thread: %d handed, %d committed, %d failed; thread busy %.0f ms; "
                        + "safe points %d (worldgen thread waited %.0f ms), granted %d times (server parked %.0f ms, %d server calls run); "
                        + "server waits for a population %d (%.0f ms, %d before a chunk load), structure entries that waited for a server chunk load %d; server hand %.0f ms, commit %.0f ms; saves skipped %d, unloads skipped %d, chunk packets held %d, packets that waited for a population %d",
                handed, committed, failed, THREAD_NANOS.sum() / 1e6, SAFE_POINTS.sum(), SAFE_WAIT_NANOS.sum() / 1e6, grants,
                grantNanos / 1e6, requests, serverWaits, serverWaitNanos / 1e6, generateWaits, structureEntryWaits, handNanos / 1e6, commitNanos / 1e6, skippedSaves,
                skippedUnloads, heldPackets, packetWaits));
        b.append(String.format("; full saves that waited for populations %d (%.0f ms, longest %.0f ms), %d put back in line for them", saveWaits, saveWaitNanos / 1e6, saveWaitMax / 1e6, takenBack));
        if (generating() || genSync + genAsync > 0) {
            b.append(String.format("%n  threadGenerate: %d generated on the thread (%.0f ms), %d asked by players ahead (%d adopted, %d dropped, %d no longer wanted loaded to be saved), "
                            + "%d the server waited for (%.0f ms), %d run inline at a safe point, %d with held world work",
                    GEN_COUNT.sum(), GEN_NANOS.sum() / 1e6, genAsync, genAdopted, genDropped, genSavedDropped, genSync, genSyncNanos / 1e6,
                    genInline, genHeld));
        }
        if (gaveUp + serverTasksRun > 0 || !ServerSide.list().isEmpty()) {
            b.append(String.format("%n  on the server thread: %s; blocked threads given up on %d, server tasks run while waiting %d",
                    ServerSide.list(), gaveUp, serverTasksRun));
        }
        b.append(String.format("%n  tasks the thread gave the server: %d", tasksRun));
        if (WorldgenBiomes.CALLS.get() > 0) {
            b.append(String.format("%n  threadBiomes: %d calls answered by the thread's own biome provider", WorldgenBiomes.CALLS.get()));
        }
        if (MultiCoreConfig.worldgenThreadReadLoaded) {
            b.append(String.format("%n  threadReadLoaded: %d loaded-chunk reads outside a lease without parking", VIEW_READS.sum()));
        }
        if (IMPLICIT.sum() > 0) {
            b.append(String.format("%n  %d accesses taken while the server was blocked on a lock this thread holds", IMPLICIT.sum()));
            IMPLICIT_SITES.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue().sum(), x.getValue().sum())).limit(15)
                    .forEach(e -> b.append(String.format("%n  IMPLICIT %d %s", e.getValue().sum(), e.getKey())));
        }
        SERVER_SITES.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue()[1], x.getValue()[1])).limit(20)
                .forEach(e -> b.append(String.format("%n  SERVERWAIT %d (%.0f ms) %s", e.getValue()[0], e.getValue()[1] / 1e6, e.getKey())));
        Map<String, long[]> sorted = new TreeMap<>();
        sorted.putAll(SITES);
        SITES.entrySet().stream().sorted((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0])).limit(30)
                .forEach(e -> b.append(String.format("%n  SAFEPOINT %d (%.0f ms) %s", e.getValue()[0], e.getValue()[1] / 1e6, e.getKey())));
        b.append(String.format("%n  world-data saves paused the thread %d times (%.0f ms waiting for its step)", savePauses, savePauseNanos / 1e6));
        b.append(String.format("%n  neighbor notify events held off the server thread and posted at commit: %d", GeneratorGuard.heldNeighborEvents));
        b.append(String.format("%n  ")).append(com.exiledradio.multicore.debug.TileListCheck.stats());
        return b.toString();
    }

    /** Debug: this is the worldgen thread and the server is parked for it. */
    public static boolean parkedForThisThread() {
        synchronized (MON) {
            return granted && Thread.currentThread() == thread;
        }
    }

    /** Debug: the hand-over state, read without the lock (for the tile list check's log line). */
    public static String debugState() {
        GeneratorGuard.Guard g = GeneratorGuard.active();
        return "want " + want + ", granted " + granted + ", serving " + serving + ", server waiting " + serverWaiting
                + ", population " + (current != null) + ", generation " + (currentGen != null)
                + (g != null ? ", guard " + g.name + " exclusive " + g.exclusive : ", no guard");
    }
}
