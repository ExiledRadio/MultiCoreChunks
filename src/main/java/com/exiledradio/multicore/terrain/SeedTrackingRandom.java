/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.terrain;

import java.util.Random;

/**
 * java.util.Random with the same sequence, whose state can be read back. The Nether and End generators never reseed
 * their Random in populate, so decoration continues from where generateChunk left it: the world's own generator must
 * end up in the state the worker's copy reached.
 */
final class SeedTrackingRandom extends Random {

    private static final long MULTIPLIER = 0x5DEECE66DL;
    private static final long ADDEND = 0xBL;
    private static final long MASK = (1L << 48) - 1;

    // No initializer: Random's constructor calls setSeed before subclass fields are initialized.
    private long state;

    SeedTrackingRandom() {
        super(0L);
    }

    @Override
    public synchronized void setSeed(long seed) {
        super.setSeed(seed);
        state = (seed ^ MULTIPLIER) & MASK;
    }

    @Override
    protected int next(int bits) {
        state = (state * MULTIPLIER + ADDEND) & MASK;
        return (int) (state >>> (48 - bits));
    }

    @Override
    public synchronized double nextGaussian() {
        // Its cached second value is not part of the state copied back; vanilla shaping never asks for one.
        throw new UnsupportedOperationException("nextGaussian on a terrain worker");
    }

    /** A seed that, given to {@link Random#setSeed}, puts another Random in this one's state. */
    long seedForCopy() {
        return state ^ MULTIPLIER;
    }
}
