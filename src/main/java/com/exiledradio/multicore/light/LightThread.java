package com.exiledradio.multicore.light;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import net.minecraftforge.fml.common.Loader;

import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * P3 step 3: the light thread. Backport Core's light engine (lighting.engine) works server worlds' light in batches;
 * with this, each world tick's batch runs on one thread of its own while the server goes on (Mode B: light reads do
 * not wait, chunk sends, saves, unloads and population do). The engine and its rules are Core's
 * (light/LightEngine.useThread); this only gives it the thread. Without Core, or with its engine off, nothing changes.
 */
public final class LightThread {

    private static ExecutorService thread;

    private LightThread() {
    }

    /** Before worlds load (server about to start). */
    public static void start() {
        if (!MultiCoreConfig.lightThread || thread != null || !Loader.isModLoaded("backportcore")) {
            return;
        }
        try {
            Class<?> engine = Class.forName("com.exiledradio.backportcore.light.LightEngine");
            if (!(Boolean) engine.getMethod("active").invoke(null)) {
                return;
            }
            Method use = engine.getMethod("useThread", ExecutorService.class);
            thread = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "Multi-Core Light");
                t.setDaemon(true);
                return t;
            });
            use.invoke(null, thread);
            Log.LOGGER.info("Light thread on: Backport Core's light engine works on it.");
        } catch (NoSuchMethodException e) {
            Log.LOGGER.info("Light thread off: this Backport Core has no light thread support.");
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.LOGGER.warn("Light thread off: could not hand it to Backport Core's light engine.", e);
        }
    }

    /** After the server stopped (worlds unloaded, their light final). */
    public static void stop() {
        if (thread == null) {
            return;
        }
        try {
            Class.forName("com.exiledradio.backportcore.light.LightEngine")
                    .getMethod("useThread", ExecutorService.class).invoke(null, (Object) null);
        } catch (ReflectiveOperationException e) {
            Log.LOGGER.warn("Light thread: could not take it back from Backport Core.", e);
        }
        thread.shutdown();
        thread = null;
    }
}
