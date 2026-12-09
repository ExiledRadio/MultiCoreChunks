/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.ticks;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.NextTickListEntry;
import net.minecraft.world.WorldServer;

/** WorldServer's pending tick collections (accessors: CleanroomGradle's reobf leaves @Shadow fields unrenamed). */
@Mixin(WorldServer.class)
public interface WorldServerTicksAccessor {

    @Accessor("pendingTickListEntriesTreeSet")
    TreeSet<NextTickListEntry> multicore$ticks();

    @Accessor("pendingTickListEntriesTreeSet")
    @Mutable
    void multicore$setTicks(TreeSet<NextTickListEntry> set);

    @Accessor("pendingTickListEntriesHashSet")
    Set<NextTickListEntry> multicore$tickHashSet();

    @Accessor("pendingTickListEntriesThisTick")
    List<NextTickListEntry> multicore$ticksThisTick();
}
