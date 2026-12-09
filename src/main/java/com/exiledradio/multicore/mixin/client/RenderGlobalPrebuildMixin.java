/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.client;

import com.exiledradio.multicore.client.NearbyPrebuild;
import com.exiledradio.multicore.client.NeighborWait;
import net.minecraft.client.renderer.RenderGlobal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** client.prebuildNearby: see {@link NearbyPrebuild}. */
@Mixin(RenderGlobal.class)
public abstract class RenderGlobalPrebuildMixin {

    @Inject(method = "updateChunks", at = @At("HEAD"))
    private void multicore$prebuildNearby(long finishTimeNano, CallbackInfo ci) {
        NearbyPrebuild.run((RenderGlobal) (Object) this);
        NeighborWait.hold((RenderGlobal) (Object) this);
    }

    @Inject(method = "updateChunks", at = @At("RETURN"))
    private void multicore$restoreWaiting(long finishTimeNano, CallbackInfo ci) {
        NeighborWait.restore((RenderGlobal) (Object) this);
    }
}
