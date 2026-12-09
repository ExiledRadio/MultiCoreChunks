/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.pool;

import java.util.concurrent.Executor;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.exiledradio.multicore.MultiCore;
import com.exiledradio.multicore.MultiCoreConfig;

/**
 * The shared worker pool. Tasks submitted with a priority run lowest number first (nearest chunk first); plain
 * {@link #execute(Runnable)} tasks run at priority 0 in submission order.
 *
 * <p>Rules for code that runs here: never touch a live World, Chunk in a world, World.rand or Math.random; never
 * call a class loader's loadClass directly (Cleanroom's loader is not parallel capable, see the P0 notes); classes a
 * task uses should already be loaded by the server thread before the task is submitted.
 */
public final class WorkerPool implements Executor {

    private static volatile WorkerPool instance;

    private final ThreadPoolExecutor executor;
    private final int threads;
    private final AtomicLong sequence = new AtomicLong();
    private final AtomicLong failures = new AtomicLong();

    private WorkerPool(int threads) {
        this.threads = threads;
        AtomicInteger n = new AtomicInteger();
        this.executor = new ThreadPoolExecutor(threads, threads, 60, TimeUnit.SECONDS, new PriorityBlockingQueue<>(),
                r -> {
                    Thread t = new Thread(r, "Multi-Core Worker #" + n.incrementAndGet());
                    t.setDaemon(true);
                    t.setPriority(Thread.NORM_PRIORITY - 1);
                    return t;
                });
        this.executor.allowCoreThreadTimeOut(true);
    }

    public static WorkerPool get() {
        WorkerPool p = instance;
        if (p == null) {
            synchronized (WorkerPool.class) {
                p = instance;
                if (p == null) {
                    MultiCoreConfig.load();
                    p = new WorkerPool(MultiCoreConfig.resolvedWorkerThreads());
                    MultiCore.LOGGER.info("Multi-Core worker pool: {} threads", p.threads);
                    instance = p;
                }
            }
        }
        return p;
    }

    public int threads() {
        return threads;
    }

    public long failures() {
        return failures.get();
    }

    public int queued() {
        return executor.getQueue().size();
    }

    @Override
    public void execute(Runnable task) {
        submit(0, task);
    }

    /** Runs {@code task} on a worker; lower {@code priority} first, ties in submission order. */
    public void submit(long priority, Runnable task) {
        executor.execute(new Task(priority, sequence.getAndIncrement(), task));
    }

    private final class Task implements Runnable, Comparable<Task> {
        final long priority;
        final long seq;
        final Runnable body;

        Task(long priority, long seq, Runnable body) {
            this.priority = priority;
            this.seq = seq;
            this.body = body;
        }

        @Override
        public void run() {
            try {
                body.run();
            } catch (Throwable t) {
                if (failures.getAndIncrement() < 20) {
                    MultiCore.LOGGER.error("Multi-Core worker task failed", t);
                }
            }
        }

        @Override
        public int compareTo(Task o) {
            int c = Long.compare(priority, o.priority);
            return c != 0 ? c : Long.compare(seq, o.seq);
        }
    }
}
