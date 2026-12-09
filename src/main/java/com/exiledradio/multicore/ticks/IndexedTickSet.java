/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.ticks;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.NavigableSet;
import java.util.SortedSet;
import java.util.TreeSet;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;

import net.minecraft.world.NextTickListEntry;

/**
 * chunkSaving.fastTicks: {@code WorldServer}'s pending tick set, unchanged as a {@link TreeSet} (same order, same
 * comparisons), plus an index of its entries by chunk. Every way an entry enters or leaves the set goes through
 * {@link #add}, {@link #remove}, {@link #pollFirst}, {@link #pollLast}, {@link #clear} or an iterator's
 * {@code remove}; views are read-only, so nothing can change the set behind the index. Server thread only, like the
 * set it replaces.
 */
public final class IndexedTickSet extends TreeSet<NextTickListEntry> {

    private static final long serialVersionUID = 1L;

    private final transient Long2ObjectOpenHashMap<ReferenceOpenHashSet<NextTickListEntry>> byChunk = new Long2ObjectOpenHashMap<>();

    private static long key(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    private static long key(NextTickListEntry e) {
        return key(e.position.getX() >> 4, e.position.getZ() >> 4);
    }

    private void indexAdd(NextTickListEntry e) {
        long k = key(e);
        ReferenceOpenHashSet<NextTickListEntry> s = byChunk.get(k);
        if (s == null) {
            s = new ReferenceOpenHashSet<>();
            byChunk.put(k, s);
        }
        s.add(e);
    }

    private void indexRemove(NextTickListEntry e) {
        long k = key(e);
        ReferenceOpenHashSet<NextTickListEntry> s = byChunk.get(k);
        if (s != null && s.remove(e) && s.isEmpty()) {
            byChunk.remove(k);
        }
    }

    @Override
    public boolean add(NextTickListEntry e) {
        if (super.add(e)) {
            indexAdd(e);
            return true;
        }
        return false;
    }

    @Override
    public boolean addAll(Collection<? extends NextTickListEntry> c) {
        boolean changed = false;
        for (NextTickListEntry e : c) {
            changed |= add(e);
        }
        return changed;
    }

    @Override
    public boolean remove(Object o) {
        if (!(o instanceof NextTickListEntry)) {
            return super.remove(o);
        }
        // The set removes the element that compares equal to o, which need not be o itself.
        NextTickListEntry stored = ceiling((NextTickListEntry) o);
        if (stored == null || stored.compareTo((NextTickListEntry) o) != 0) {
            return false;
        }
        super.remove(o);
        indexRemove(stored);
        return true;
    }

    @Override
    public NextTickListEntry pollFirst() {
        NextTickListEntry e = super.pollFirst();
        if (e != null) {
            indexRemove(e);
        }
        return e;
    }

    @Override
    public NextTickListEntry pollLast() {
        NextTickListEntry e = super.pollLast();
        if (e != null) {
            indexRemove(e);
        }
        return e;
    }

    @Override
    public void clear() {
        super.clear();
        byChunk.clear();
    }

    @Override
    public Iterator<NextTickListEntry> iterator() {
        return tracked(super.iterator());
    }

    @Override
    public Iterator<NextTickListEntry> descendingIterator() {
        return tracked(super.descendingIterator());
    }

    private Iterator<NextTickListEntry> tracked(Iterator<NextTickListEntry> it) {
        return new Iterator<NextTickListEntry>() {
            private NextTickListEntry last;

            @Override
            public boolean hasNext() {
                return it.hasNext();
            }

            @Override
            public NextTickListEntry next() {
                last = it.next();
                return last;
            }

            @Override
            public void remove() {
                it.remove();
                indexRemove(last);
            }
        };
    }

    // Views would change the set past the index: read-only.

    @Override
    public NavigableSet<NextTickListEntry> descendingSet() {
        return Collections.unmodifiableNavigableSet(super.descendingSet());
    }

    @Override
    public NavigableSet<NextTickListEntry> subSet(NextTickListEntry from, boolean fromIn, NextTickListEntry to, boolean toIn) {
        return Collections.unmodifiableNavigableSet(super.subSet(from, fromIn, to, toIn));
    }

    @Override
    public NavigableSet<NextTickListEntry> headSet(NextTickListEntry to, boolean in) {
        return Collections.unmodifiableNavigableSet(super.headSet(to, in));
    }

    @Override
    public NavigableSet<NextTickListEntry> tailSet(NextTickListEntry from, boolean in) {
        return Collections.unmodifiableNavigableSet(super.tailSet(from, in));
    }

    @Override
    public SortedSet<NextTickListEntry> subSet(NextTickListEntry from, NextTickListEntry to) {
        return subSet(from, true, to, false);
    }

    @Override
    public SortedSet<NextTickListEntry> headSet(NextTickListEntry to) {
        return headSet(to, false);
    }

    @Override
    public SortedSet<NextTickListEntry> tailSet(NextTickListEntry from) {
        return tailSet(from, true);
    }

    @Override
    public Object clone() {
        // A copy is a plain set: it must not share this one's index.
        return new TreeSet<>(this);
    }

    /**
     * The entries with {@code minX <= x < maxX} and {@code minZ <= z < maxZ}, in the set's order (as iterating the
     * set and filtering would give them); null if none.
     */
    public List<NextTickListEntry> inBox(int minX, int maxX, int minZ, int maxZ) {
        List<NextTickListEntry> out = null;
        if (maxX <= minX || maxZ <= minZ) {
            return null;
        }
        for (int cx = minX >> 4; cx <= (maxX - 1) >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= (maxZ - 1) >> 4; cz++) {
                ReferenceOpenHashSet<NextTickListEntry> s = byChunk.get(key(cx, cz));
                if (s == null) {
                    continue;
                }
                for (NextTickListEntry e : s) {
                    int x = e.position.getX();
                    int z = e.position.getZ();
                    if (x >= minX && x < maxX && z >= minZ && z < maxZ) {
                        if (out == null) {
                            out = new ArrayList<>();
                        }
                        out.add(e);
                    }
                }
            }
        }
        if (out != null && out.size() > 1) {
            // compareTo is a total order on what the set holds (tick entry ids are unique): the set's own order.
            out.sort(null);
        }
        return out;
    }

    /** Chunks a box spans, to decide whether the index beats a scan. */
    public static long chunksSpanned(int minX, int maxX, int minZ, int maxZ) {
        if (maxX <= minX || maxZ <= minZ) {
            return 0;
        }
        return ((long) ((maxX - 1) >> 4) - (minX >> 4) + 1) * (((maxZ - 1) >> 4) - (minZ >> 4) + 1);
    }
}
