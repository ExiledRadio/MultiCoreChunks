/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */
package com.exiledradio.multicore.mixin.workers;

import com.exiledradio.multicore.debug.TileListCheck;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** worldgen.threadGenerate debug: the tile list check goes on before the world's first entity tick. */
@Mixin(World.class)
public abstract class WorldgenThreadTilesMixin {

    @Inject(method = "updateEntities", at = @At("HEAD"))
    private void multicore$checkTileLists(CallbackInfo ci) {
        World w = (World) (Object) this;
        if (!w.isRemote) {
            TileListCheck.install(w);
        }
    }
}
