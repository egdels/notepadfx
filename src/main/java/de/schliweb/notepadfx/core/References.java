package de.schliweb.notepadfx.core;

import java.util.Arrays;

/** A growing list of {@code long}. */
final class References {

    private long[] items;
    private int size;

    References(int expected) {
        items = new long[Math.max(4, expected)];
    }

    void add(long item) {
        if (size == items.length) {
            items = Arrays.copyOf(items, size + (size >> 1));
        }
        items[size++] = item;
    }

    void addAll(long[] more, int from, int to) {
        int length = to - from;
        if (size + length > items.length) {
            items = Arrays.copyOf(items, Math.max(size + length, size + (size >> 1)));
        }
        System.arraycopy(more, from, items, size, length);
        size += length;
    }

    long get(int index) {
        return items[index];
    }

    void set(int index, long item) {
        items[index] = item;
    }

    int size() {
        return size;
    }

    long[] toArray() {
        return size == items.length ? items : Arrays.copyOf(items, size);
    }
}
