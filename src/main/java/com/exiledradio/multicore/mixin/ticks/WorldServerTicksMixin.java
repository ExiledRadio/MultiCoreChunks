/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.ticks;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.TreeSet;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.exiledradio.multicore.ticks.FastTicks;
import com.exiledradio.multicore.ticks.IndexedTickSet;

import net.minecraft.world.NextTickListEntry;
import net.minecraft.world.WorldServer;
import net.minecraft.world.gen.structure.StructureBoundingBox;

/**
 * chunkSaving.fastTicks: vanilla answers {@code getPendingBlockUpdates} (asked once per chunk saved, and on unload)
 * by walking every pending tick of the world. With the tick set indexed by chunk ({@link IndexedTickSet}) the same
 * entries come back in the same order from the few chunks the box spans; the this-tick list is walked as vanilla
 * walks it. Boxes over more than 64 chunks, or a set someone else replaced, go to vanilla's code.
 */
@Mixin(WorldServer.class)
public abstract class WorldServerTicksMixin {

    @Unique
    private static final long MULTICORE_MAX_CHUNKS = 64;

    @Unique
    private boolean multicore$verifying;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void multicore$indexTicks(CallbackInfo ci) {
        WorldServerTicksAccessor self = (WorldServerTicksAccessor) this;
        if (self.multicore$ticks().getClass() == TreeSet.class) {
            IndexedTickSet set = new IndexedTickSet();
            set.addAll(self.multicore$ticks());
            self.multicore$setTicks(set);
        }
    }

    @Inject(method = "getPendingBlockUpdates(Lnet/minecraft/world/gen/structure/StructureBoundingBox;Z)Ljava/util/List;",
            at = @At("HEAD"), cancellable = true)
    private void multicore$fromIndex(StructureBoundingBox box, boolean remove, CallbackInfoReturnable<List<NextTickListEntry>> cir) {
        // Under a population's guard (whichever HEAD hook runs first answers): the guard's safe point and held ticks.
        List<NextTickListEntry> guarded = com.exiledradio.multicore.population.GeneratorGuard.pendingTicks(
                (WorldServer) (Object) this, box, remove);
        if (guarded != null) {
            cir.setReturnValue(guarded);
            return;
        }
        WorldServerTicksAccessor self = (WorldServerTicksAccessor) this;
        // Off the server thread (a generator on the worldgen thread, at an implicit safe point: the server is frozen,
        // maybe in the middle of tickUpdates walking the this-tick list) the this-tick list is read, never cut: a cut
        // there is a ConcurrentModificationException when the server goes on (crashed Dregora). Those few ticks then
        // run as scheduled. Such a call always takes this path, whatever the box.
        net.minecraft.server.MinecraftServer server = ((WorldServer) (Object) this).getMinecraftServer();
        boolean offServer = server != null && !server.isCallingFromMinecraftThread();
        if (multicore$verifying || !(self.multicore$ticks() instanceof IndexedTickSet)
                || (!offServer && IndexedTickSet.chunksSpanned(box.minX, box.maxX, box.minZ, box.maxZ) > MULTICORE_MAX_CHUNKS)) {
            FastTicks.scanned();
            return;
        }
        FastTicks.indexed();
        List<NextTickListEntry> vanilla = null;
        if (FastTicks.verify) {
            // Vanilla's answer first, without removing anything.
            multicore$verifying = true;
            long t0 = System.nanoTime();
            try {
                vanilla = ((WorldServer) (Object) this).getPendingBlockUpdates(box, false);
            } finally {
                multicore$verifying = false;
                FastTicks.vanillaNanos(System.nanoTime() - t0, self.multicore$ticks().size());
            }
        }
        long t1 = System.nanoTime();
        IndexedTickSet set = (IndexedTickSet) self.multicore$ticks();
        List<NextTickListEntry> list = set.inBox(box.minX, box.maxX, box.minZ, box.maxZ);
        if (list != null && remove) {
            for (NextTickListEntry e : list) {
                self.multicore$tickHashSet().remove(e);
                set.remove(e);
            }
        }
        // The this-tick list, as vanilla walks it.
        Iterator<NextTickListEntry> it = self.multicore$ticksThisTick().iterator();
        while (it.hasNext()) {
            NextTickListEntry e = it.next();
            int x = e.position.getX();
            int z = e.position.getZ();
            if (x >= box.minX && x < box.maxX && z >= box.minZ && z < box.maxZ) {
                if (remove && !offServer) {
                    it.remove();
                }
                if (list == null) {
                    list = new ArrayList<>();
                }
                list.add(e);
            }
        }
        FastTicks.indexNanos(System.nanoTime() - t1);
        if (FastTicks.verify) {
            FastTicks.compare(vanilla, list, box.toString());
        }
        cir.setReturnValue(list);
    }
}
