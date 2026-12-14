package de.schliweb.notepadfx.core;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * The text of a document as UTF-8 bytes, to which is only ever added. A line is a number, its
 * reference: which block it is in and where it starts there; it ends before the next line feed. So
 * a line costs eight bytes besides its text, opening a file makes no object for each line, and
 * whoever holds references (undo, a search in the background) can go on reading while the document
 * changes.
 */
public final class Store {

    /** The largest block written for changed lines. */
    private static final int BLOCK = 8 << 20;

    private record Block(byte[] bytes, boolean crlf) {}

    private volatile Block[] blocks = new Block[0];

    /** How many bytes all blocks have. */
    private long size;

    public synchronized long size() {
        return size;
    }

    /**
     * A store with only those blocks that {@code used} says. References mean the same there, and who
     * still holds this one can go on reading.
     */
    synchronized Store only(java.util.BitSet used) {
        Store made = new Store();
        Block[] kept = blocks.clone();
        for (int i = 0; i < kept.length; i++) {
            if (used.get(i)) {
                made.size += kept[i].bytes.length;
            } else {
                kept[i] = null;
            }
        }
        made.blocks = kept;
        return made;
    }

    static int block(long reference) {
        return (int) (reference >>> 32);
    }

    /**
     * Takes over {@code bytes}, whose last line must end with a line feed as well. With {@code
     * crlf}, every line ends with a carriage return before it. Returns the number of the block.
     */
    public synchronized int add(byte[] bytes, boolean crlf) {
        Block[] more = Arrays.copyOf(blocks, blocks.length + 1);
        more[blocks.length] = new Block(bytes, crlf);
        blocks = more;
        size += bytes.length;
        return more.length - 1;
    }

    public static long reference(int block, int offset) {
        return (long) block << 32 | offset;
    }

    /** The bytes {@code reference} is in; from {@link #start} to {@link #end}. */
    public byte[] bytes(long reference) {
        return blocks[(int) (reference >>> 32)].bytes;
    }

    public static int start(long reference) {
        return (int) reference;
    }

    public int end(long reference) {
        Block block = blocks[(int) (reference >>> 32)];
        int at = (int) reference;
        byte[] bytes = block.bytes;
        while (bytes[at] != '\n') {
            at++;
        }
        return block.crlf ? at - 1 : at;
    }

    public String text(long reference) {
        int start = start(reference);
        return new String(
                bytes(reference), start, end(reference) - start, StandardCharsets.UTF_8);
    }

    public boolean same(long one, long other) {
        return one == other
                || Arrays.equals(
                        bytes(one), start(one), end(one), bytes(other), start(other), end(other));
    }

    /** In the order of the characters' numbers, which is that of their UTF-8 bytes. */
    public int compare(long one, long other) {
        return Arrays.compareUnsigned(
                bytes(one), start(one), end(one), bytes(other), start(other), end(other));
    }

    /** Adds lines one after another, for one thread. Call {@link #finish} before reading them. */
    public final class Writer {

        private byte[] bytes = new byte[256];
        private int used;
        private final References references = new References(16);
        private int firstOpen;

        public void line(CharSequence text) {
            byte[] line = text.toString().getBytes(StandardCharsets.UTF_8);
            line(line, 0, line.length);
        }

        public void line(byte[] from, int start, int end) {
            int length = end - start;
            if (used > 0 && (long) used + length + 1 > BLOCK) {
                close();
            }
            if (used + length + 1 > bytes.length) {
                bytes = Arrays.copyOf(bytes, (int) Math.max((long) used + length + 1,
                        Math.min(BLOCK, bytes.length * 4L)));
            }
            System.arraycopy(from, start, bytes, used, length);
            references.add(used);
            used += length;
            bytes[used++] = '\n';
        }

        /** Takes over a line that is in the store already. */
        public void existing(long reference) {
            close();
            references.add(reference);
            firstOpen = references.size();
        }

        /** The lines written, in their order. */
        public long[] finish() {
            close();
            return references.toArray();
        }

        private void close() {
            if (used > 0) {
                int block = add(used == bytes.length ? bytes : Arrays.copyOf(bytes, used), false);
                for (int i = firstOpen; i < references.size(); i++) {
                    references.set(i, reference(block, (int) references.get(i)));
                }
                used = 0;
                bytes = new byte[256];
            }
            firstOpen = references.size();
        }
    }
}
