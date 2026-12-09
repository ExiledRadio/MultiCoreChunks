/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.compat.reccomplex;

import java.util.Arrays;
import java.util.List;

import com.exiledradio.multicore.mixin.compat.reccomplex.BlurredValueFieldAccessor;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import ivorius.ivtoolkit.random.BlurrablePivot;
import ivorius.ivtoolkit.random.BlurredValueField;

/**
 * P4 step 3 (docs/P4.md): IvToolkit's {@code BlurredValueField.getValue(int...)} for positions the value cache has
 * not seen. The field walks its tree of sub-fields: a sub-field whose "almost contains" box holds the position is
 * opened, any other counts as one pivot (its center, average and weight), and a leaf gives its values. The list of
 * pivots, in that order, then goes through an inverse-distance sum.
 *
 * <p>That list depends only on which side of every box edge the position lies. So the edges of all boxes in the tree
 * are collected per axis, a position's cell is how many edges on each axis are at or below it, and the list is kept
 * per cell as flat arrays (position, value, weight). The sum runs over the same pivots in the same order with the
 * same operations as IvToolkit's static {@code getValue(Collection, int[])}, so the result is bit for bit the same.
 * Everything is dropped when the field changes ({@code addValue}, {@code readFromNBT}), with the value cache.
 */
public final class RcFieldCells {

    /** Cells kept per field at most; past it, IvToolkit's own walk runs. */
    public static final int MAX_CELLS = 1 << 14;

    public static boolean enabled;
    public static boolean verify;

    private static long cellHits;
    private static long cellBuilds;
    private static long full;
    private static long checked;
    private static long mismatches;

    /** Per field: the edges per axis and the cells. */
    public static final class State {
        final int[][] edges;
        final Long2ObjectOpenHashMap<Cell> cells = new Long2ObjectOpenHashMap<>();

        State(int[][] edges) {
            this.edges = edges;
        }
    }

    static final class Cell {
        final int dims;
        final int[] pos;
        final double[] value;
        final double[] weight;

        Cell(int dims, int[] pos, double[] value, double[] weight) {
            this.dims = dims;
            this.pos = pos;
            this.value = value;
            this.weight = weight;
        }
    }

    private RcFieldCells() {
    }

    public static void init(boolean on, boolean verifyEvery) {
        enabled = on;
        verify = verifyEvery;
    }

    /** The edges of every box in the field's tree, per axis, sorted and unique. */
    public static State state(BlurredValueField field, int dims) {
        IntArrayList[] edges = new IntArrayList[dims];
        for (int d = 0; d < dims; d++) {
            edges[d] = new IntArrayList();
        }
        collect(field, edges);
        int[][] sorted = new int[dims][];
        for (int d = 0; d < dims; d++) {
            int[] a = edges[d].toIntArray();
            Arrays.sort(a);
            int n = 0;
            for (int i = 0; i < a.length; i++) {
                if (n == 0 || a[i] != a[n - 1]) {
                    a[n++] = a[i];
                }
            }
            sorted[d] = Arrays.copyOf(a, n);
        }
        return new State(sorted);
    }

    private static void collect(BlurredValueField field, IntArrayList[] edges) {
        BlurredValueFieldAccessor a = (BlurredValueFieldAccessor) field;
        int[] p1 = a.multicore$neighborP1();
        int[] p2 = a.multicore$neighborP2();
        if (p1 != null && p2 != null) {
            for (int d = 0; d < edges.length && d < p1.length && d < p2.length; d++) {
                edges[d].add(p1[d]);
                edges[d].add(p2[d]);
            }
        }
        BlurredValueField[] chunks = a.multicore$chunks();
        if (chunks != null) {
            for (BlurredValueField c : chunks) {
                collect(c, edges);
            }
        }
    }

    /** The cell key of a position, or {@link Long#MIN_VALUE} if it cannot be packed. */
    public static long key(State s, int[] position) {
        if (position.length != s.edges.length || position.length > 3) {
            return Long.MIN_VALUE;
        }
        long k = position.length;
        for (int d = 0; d < position.length; d++) {
            int[] e = s.edges[d];
            // Edges at or below the position: the same count means the same side of every edge.
            int i = Arrays.binarySearch(e, position[d]);
            int below = i >= 0 ? i + 1 : -i - 1;
            if (below >= (1 << 20)) {
                return Long.MIN_VALUE;
            }
            k = (k << 20) | below;
        }
        return k;
    }

    /** The value through the cell; NaN-free signal: returns false in {@code ok[0]} when the cell can't be kept. */
    public static double value(BlurredValueField field, State s, int[] position, boolean[] ok) {
        long key = key(s, position);
        if (key == Long.MIN_VALUE) {
            ok[0] = false;
            return 0.0;
        }
        Cell cell = s.cells.get(key);
        if (cell == null) {
            if (s.cells.size() >= MAX_CELLS) {
                full++;
                ok[0] = false;
                return 0.0;
            }
            cell = build(field, position);
            s.cells.put(key, cell);
            cellBuilds++;
        } else {
            cellHits++;
        }
        ok[0] = true;
        return sum(cell, position);
    }

    /** IvToolkit's walk ({@code addRelevantValues}), same order, kept as arrays. */
    private static Cell build(BlurredValueField field, int[] position) {
        java.util.ArrayList<BlurrablePivot> rv = new java.util.ArrayList<>();
        walk(field, position, rv);
        int n = rv.size();
        int dims = position.length;
        int[] pos = new int[n * dims];
        double[] value = new double[n];
        double[] weight = new double[n];
        for (int i = 0; i < n; i++) {
            BlurrablePivot p = rv.get(i);
            int[] pp = p.pos();
            for (int j = 0; j < dims; j++) {
                pos[i * dims + j] = pp[j];
            }
            value[i] = p.value();
            weight[i] = p.weight();
        }
        return new Cell(dims, pos, value, weight);
    }

    private static void walk(BlurredValueField field, int[] position, List<BlurrablePivot> rv) {
        BlurredValueFieldAccessor a = (BlurredValueFieldAccessor) field;
        BlurredValueField[] chunks = a.multicore$chunks();
        if (chunks != null) {
            for (BlurredValueField chunk : chunks) {
                if (chunk.almostContains(position)) {
                    walk(chunk, position, rv);
                } else {
                    rv.add(chunk);
                }
            }
        } else {
            rv.addAll(a.multicore$values());
        }
    }

    /** IvToolkit's static {@code getValue(Collection, int[])} over the cell's arrays: same operations, same order. */
    private static double sum(Cell c, int[] position) {
        int n = c.value.length;
        int dims = c.dims;
        double total = 0.0;
        double[] invDist = new double[n];
        for (int i = 0; i < n; i++) {
            double dist = 0.0;
            for (int j = 0; j < position.length; j++) {
                double d = position[j] - c.pos[i * dims + j];
                dist += d * d;
            }
            dist *= dist;
            dist *= dist;
            if (dist <= 1.0E-4) {
                return c.value[i];
            }
            invDist[i] = 1.0 / dist * c.weight[i];
            total += invDist[i];
        }
        double retVal = 0.0;
        total = 1.0 / total;
        for (int i = 0; i < n; i++) {
            retVal += c.value[i] * invDist[i] * total;
        }
        return retVal;
    }

    public static void mismatch(double cells, double fresh) {
        if (mismatches++ < 5) {
            com.exiledradio.multicore.Log.LOGGER.error("Recurrent Complex field cells: cell gave {} but IvToolkit computed {}", cells, fresh);
        }
    }

    public static void checked() {
        checked++;
    }

    public static String stats() {
        if (!enabled) {
            return "";
        }
        return " rcFieldCells cellHits=" + cellHits + " builds=" + cellBuilds + (full > 0 ? " full=" + full : "")
                + (verify ? " checked=" + checked + " mismatches=" + mismatches : "");
    }
}
