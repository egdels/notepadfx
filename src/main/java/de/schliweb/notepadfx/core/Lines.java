package de.schliweb.notepadfx.core;

import java.lang.ref.SoftReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The lines of a document being edited, in a gap buffer: changing lines next to each other costs
 * the same in a small and in a huge file. A line is a reference into the {@link Store}, or, once
 * typed in, a string of its own: ~ of its place in {@link #typed}.
 */
public final class Lines {

    private Store store;
    private long[] items;
    private int gapStart;
    private int gapEnd;

    /** Lines that were changed by hand and may soon be again. */
    private final List<String> typed = new ArrayList<>();

    /** The last long line asked for, as reading it takes a while and it is asked for often. */
    private SoftReference<String> last = new SoftReference<>(null);

    private long lastItem = -1;
    private static final int LONG = 50_000;

    public Lines(Snapshot text) {
        store = text.store();
        items = text.lines().clone();
        gapStart = items.length;
        gapEnd = items.length;
    }

    public int size() {
        return items.length - (gapEnd - gapStart);
    }

    private int place(int index) {
        return index < gapStart ? index : index + gapEnd - gapStart;
    }

    public String line(int index) {
        java.util.Objects.checkIndex(index, size());
        long item = items[place(index)];
        if (item < 0) {
            return typed.get((int) ~item);
        }
        if (item == lastItem && last.get() instanceof String text) {
            return text;
        }
        String text = store.text(item);
        if (text.length() > LONG) {
            lastItem = item;
            last = new SoftReference<>(text);
        }
        return text;
    }

    public void set(int index, String text) {
        int place = place(java.util.Objects.checkIndex(index, size()));
        long item = items[place];
        if (item < 0) {
            typed.set((int) ~item, text);
        } else {
            typed.add(text);
            items[place] = ~(long) (typed.size() - 1);
        }
    }

    public void insert(int index, String text) {
        gap(index, 1);
        typed.add(text);
        items[gapStart++] = ~(long) (typed.size() - 1);
    }

    /** Removes the lines {@code from} to before {@code to}. */
    public void remove(int from, int to) {
        gap(from, 0);
        gapEnd += to - from;
    }

    /** Puts {@code lines}, references into this document's store, in place of some others. */
    public void replace(int from, int to, long[] lines) {
        remove(from, to);
        gap(from, lines.length);
        System.arraycopy(lines, 0, items, gapStart, lines.length);
        gapStart += lines.length;
    }

    /** Moves the gap before line {@code index} and makes it at least {@code room} wide. */
    private void gap(int index, int room) {
        if (gapEnd - gapStart < room) {
            int size = size();
            long[] wider = new long[size + room + Math.max(16, size >> 3)];
            System.arraycopy(items, 0, wider, 0, gapStart);
            int after = items.length - gapEnd;
            System.arraycopy(items, gapEnd, wider, wider.length - after, after);
            gapEnd = wider.length - after;
            items = wider;
        }
        if (index < gapStart) {
            int moved = gapStart - index;
            System.arraycopy(items, index, items, gapEnd - moved, moved);
            gapStart -= moved;
            gapEnd -= moved;
        } else if (index > gapStart) {
            int moved = index - gapStart;
            System.arraycopy(items, gapEnd, items, gapStart, moved);
            gapStart += moved;
            gapEnd += moved;
        }
    }

    /** References to the lines {@code from} to before {@code to}. */
    public long[] references(int from, int to) {
        long[] out = new long[to - from];
        Store.Writer writer = store.new Writer();
        References places = new References(4);
        for (int i = 0; i < out.length; i++) {
            int place = place(from + i);
            out[i] = items[place];
            if (out[i] < 0) {
                places.add(i);
                writer.line(typed.get((int) ~out[i]));
            }
        }
        long[] written = writer.finish();
        for (int i = 0; i < written.length; i++) {
            int at = (int) places.get(i);
            out[at] = written[i];
            items[place(from + at)] = written[i];
        }
        return out;
    }

    public Store store() {
        return store;
    }

    /** A store with less than this is not worth looking through. */
    private static final long SMALL = 64 << 20;

    /** What the store had after the last look. */
    private long needed;

    /**
     * Lets go of lines that neither the text nor {@code history} needs any more. Only while nothing
     * in the background is making lines for this text.
     */
    public void trim(History history) {
        if (store.size() < needed * 2 + SMALL) {
            return;
        }
        do {
            java.util.BitSet used = new java.util.BitSet();
            java.util.function.Consumer<long[]> look =
                    lines -> {
                        int last = -1;
                        for (long line : lines) {
                            int block = Store.block(line);
                            if (line >= 0 && block != last) {
                                used.set(block);
                                last = block;
                            }
                        }
                    };
            look.accept(Arrays.copyOf(items, gapStart));
            look.accept(Arrays.copyOfRange(items, gapEnd, items.length));
            history.references(look);
            store = store.only(used);
        } while (store.size() > Runtime.getRuntime().maxMemory() / 2 && history.forget());
        needed = store.size();
    }

    /** The text as it is now. Lines typed in go into the store first, where they stay. */
    public Snapshot snapshot() {
        if (!typed.isEmpty()) {
            Store.Writer writer = store.new Writer();
            References places = new References(typed.size());
            for (int i = 0; i < items.length; i++) {
                if ((i < gapStart || i >= gapEnd) && items[i] < 0) {
                    places.add(i);
                    writer.line(typed.get((int) ~items[i]));
                }
            }
            long[] written = writer.finish();
            for (int i = 0; i < written.length; i++) {
                items[(int) places.get(i)] = written[i];
            }
            typed.clear();
        }
        long[] all = Arrays.copyOf(items, size());
        System.arraycopy(items, gapEnd, all, gapStart, items.length - gapEnd);
        return new Snapshot(store, all);
    }

    /** Starts over with another text. */
    public void reset(Snapshot text) {
        store = text.store();
        needed = 0;
        last = new SoftReference<>(null); // the same reference means another line now
        typed.clear();
        items = text.lines().clone();
        gapStart = items.length;
        gapEnd = items.length;
    }
}
