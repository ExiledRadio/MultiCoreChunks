/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.quark;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.mixin.compat.quark.StoneInfoBasedGeneratorAccessor;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import vazkii.quark.world.feature.RevampStoneGen;
import vazkii.quark.world.world.StoneInfoBasedGenerator;

/**
 * P4 step 2 (docs/P4.md): Quark's stone clusters (granite, diorite, andesite, marble, limestone, jasper, slate,
 * basalt). {@code StoneInfoBasedGenerator.generateChunkPart} walks the whole 16 x 16 column part (y from the lower
 * bound minus the radius to the upper bound plus it) and asks {@code canPlaceBlock} (a block read) before the
 * distance test. This walks only the box around the cluster's source, clipped to the same column part, in the same
 * x, y, z order, with the same two tests and the same {@code setBlockState(pos, state, 0)}: positions outside the box
 * always fail the distance test, and the read there has no side effect, so the same blocks are set in the same order.
 *
 * <p>{@code debug.verifyQuarkStoneClusters} runs Quark's own loop (reads and writes, as Quark does) and compares the
 * positions it set with the ones the box loop picked from the same world just before.
 */
public final class QuarkStoneClusters {

    /** Radii past this go to Quark's own loop (the radius squared stays far from int overflow). */
    private static final int MAX_RADIUS = 1024;

    private static boolean verify;

    private static long calls;
    private static long fallbacks;
    private static long positions;
    private static long quarkPositions;
    private static long placed;
    private static long checked;
    private static long mismatches;

    private QuarkStoneClusters() {
    }

    public static void init(boolean verifyEveryCall) {
        verify = verifyEveryCall;
    }

    /** Runs the cluster part; false means "let Quark's own loop run" (the caller does not cancel). */
    public static boolean run(StoneInfoBasedGenerator gen, BlockPos src, int chunkX, int chunkZ, World world) {
        RevampStoneGen.StoneInfo info = gen.infoSupplier.get();
        int r = info.clusterSize;
        if (r < 0 || r > MAX_RADIUS) {
            fallbacks++;
            return false;
        }
        calls++;
        IBlockState state = ((StoneInfoBasedGeneratorAccessor) gen).multicore$getState();
        // Quark's bounds: forEachChunkBlock(chunkX, chunkZ, lower - r, upper + r) with the +8 offset,
        // y from max(1, min) while y < min(255, max).
        int minY = Math.max(1, info.lowerBound - r);
        int maxY = Math.min(255, info.upperBound + r);
        int bx = chunkX * 16 + 8;
        int bz = chunkZ * 16 + 8;
        int x0 = Math.max(0, src.getX() - r - bx);
        int x1 = Math.min(15, src.getX() + r - bx);
        int z0 = Math.max(0, src.getZ() - r - bz);
        int z1 = Math.min(15, src.getZ() + r - bz);
        int y0 = Math.max(minY, src.getY() - r);
        int y1 = Math.min(maxY - 1, src.getY() + r);
        int r2 = r * r;

        LongArrayList picked = verify ? new LongArrayList() : null;
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    positions++;
                    BlockPos pos = new BlockPos(bx + x, y, bz + z);
                    if (pos.distanceSq(src) < r2 && gen.canPlaceBlock(world, pos)) {
                        if (picked != null) {
                            picked.add(pos.toLong());
                        } else {
                            world.setBlockState(pos, state, 0);
                            placed++;
                        }
                    }
                }
            }
        }
        if (picked == null) {
            return true;
        }

        // Compare mode: Quark's own loop, as it is (reads and writes interleaved), recording what it sets.
        LongArrayList quark = new LongArrayList();
        for (int x = 0; x < 16; x++) {
            for (int y = minY; y < maxY; y++) {
                for (int z = 0; z < 16; z++) {
                    quarkPositions++;
                    BlockPos pos = new BlockPos(bx + x, y, bz + z);
                    if (gen.canPlaceBlock(world, pos) && pos.distanceSq(src) < r2) {
                        world.setBlockState(pos, state, 0);
                        quark.add(pos.toLong());
                        placed++;
                    }
                }
            }
        }
        checked++;
        if (!quark.equals(picked)) {
            mismatches++;
            if (mismatches <= 5) {
                Log.LOGGER.warn("Multi-Core: Quark stone cluster mismatch at source {} chunk ({}, {}): Quark set {} blocks, the box loop picked {}",
                        src, chunkX, chunkZ, quark.size(), picked.size());
            }
        }
        return true;
    }

    public static String stats() {
        String s = "quarkStoneClusters calls=" + calls + " positions=" + positions + " placed=" + placed;
        if (fallbacks > 0) {
            s += " fallbacks=" + fallbacks;
        }
        if (verify) {
            s += " quarkPositions=" + quarkPositions + " checked=" + checked + " mismatches=" + mismatches;
        }
        return s;
    }
}
