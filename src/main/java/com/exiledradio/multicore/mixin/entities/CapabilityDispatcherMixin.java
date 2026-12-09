/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.entities;

import javax.annotation.Nullable;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

import com.exiledradio.multicore.entities.CapabilityCandidates;

import net.minecraft.util.EnumFacing;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityDispatcher;
import net.minecraftforge.common.capabilities.ICapabilityProvider;

/** entities.capabilityCandidates: see {@link CapabilityCandidates}. */
@Mixin(value = CapabilityDispatcher.class, remap = false)
public abstract class CapabilityDispatcherMixin {

    @Shadow
    private ICapabilityProvider[] caps;

    @Unique
    private volatile CapabilityCandidates.State multicore$state;

    // @Overwrite (author Multi-Core): ask only the providers that can answer this capability, in the same order.
    @Overwrite
    @Nullable
    public <T> T getCapability(Capability<T> cap, @Nullable EnumFacing side) {
        ICapabilityProvider[] caps = this.caps;
        if (CapabilityCandidates.enabled && cap != null) {
            CapabilityCandidates.State s = multicore$state;
            int[] list = s != null && s.caps == caps ? CapabilityCandidates.lookup(s, cap) : null;
            if (list == null) {
                s = CapabilityCandidates.add(s != null && s.caps == caps ? s : null, caps, cap);
                multicore$state = s;
                list = CapabilityCandidates.lookup(s, cap);
            }
            T found = null;
            for (int i : list) {
                T ret = caps[i].getCapability(cap, side);
                if (ret != null) {
                    found = ret;
                    break;
                }
            }
            if (CapabilityCandidates.verify) {
                CapabilityCandidates.counted(caps.length, list.length);
                T full = multicore$all(caps, cap, side);
                if (full != found) {
                    CapabilityCandidates.mismatch(found, full, cap);
                }
            }
            return found;
        }
        return multicore$all(caps, cap, side);
    }

    @Unique
    private static <T> T multicore$all(ICapabilityProvider[] caps, Capability<T> cap, @Nullable EnumFacing side) {
        for (ICapabilityProvider c : caps) {
            T ret = c.getCapability(cap, side);
            if (ret != null) {
                return ret;
            }
        }
        return null;
    }
}
