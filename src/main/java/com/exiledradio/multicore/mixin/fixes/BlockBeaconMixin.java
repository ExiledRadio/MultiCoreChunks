/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.mixin.fixes;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.block.BlockBeacon;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

/**
 * fixes.beaconOnServerThread. 1.12 runs the beacon color update (placing or breaking stained glass) on the HTTP
 * downloader pool, and that task calls {@code World.getChunk} off the server thread: it can load, or generate, a
 * chunk at the same time as the server thread. Found by the write checker; during world generation it races the
 * generator (glass placed by structures). This runs the same steps on the server thread at the start of the next
 * tick instead: find the column's beacons below the glass while the sky is visible, and update each one.
 */
@Mixin(BlockBeacon.class)
public abstract class BlockBeaconMixin {

    @Inject(method = "updateColorAsync", at = @At("HEAD"), cancellable = true)
    private static void multicore$onServerThread(World world, BlockPos glassPos, CallbackInfo ci) {
        if (!(world instanceof WorldServer)) {
            return;
        }
        WorldServer ws = (WorldServer) world;
        ci.cancel();
        ws.addScheduledTask(() -> {
            Chunk chunk = ws.getChunk(glassPos);
            for (int y = glassPos.getY() - 1; y >= 0; y--) {
                BlockPos pos = new BlockPos(glassPos.getX(), y, glassPos.getZ());
                if (!chunk.canSeeSky(pos)) {
                    break;
                }
                if (ws.getBlockState(pos).getBlock() == Blocks.BEACON) {
                    TileEntity te = ws.getTileEntity(pos);
                    if (te instanceof TileEntityBeacon) {
                        ((TileEntityBeacon) te).updateBeacon();
                        ws.addBlockEvent(pos, Blocks.BEACON, 1, 0);
                    }
                }
            }
        });
    }
}
