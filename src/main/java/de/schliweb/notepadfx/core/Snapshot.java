package de.schliweb.notepadfx.core;

/**
 * A text as it was at one moment: lines of a {@link Store} in their order, never none. It does not
 * change any more and can be read by any thread.
 */
public record Snapshot(Store store, long[] lines) {

    public Snapshot {
        if (lines.length == 0) {
            Store.Writer writer = store.new Writer();
            writer.line("");
            lines = writer.finish();
        }
    }

    public static Snapshot of(String text) {
        Store store = new Store();
        Store.Writer writer = store.new Writer();
        split(text, writer);
        return new Snapshot(store, writer.finish());
    }

    /** Writes {@code text} line by line; its lines end with a line feed. */
    static void split(String text, Store.Writer writer) {
        int start = 0;
        for (int at; (at = text.indexOf('\n', start)) >= 0; start = at + 1) {
            writer.line(text.substring(start, at));
        }
        writer.line(text.substring(start));
    }

    public int size() {
        return lines.length;
    }

    public String line(int index) {
        return store.text(lines[index]);
    }

    /** How many bytes of UTF-8 the lines have, without their ends. */
    public long bytes(int from, int to) {
        long sum = 0;
        for (int i = from; i < to; i++) {
            sum += store.end(lines[i]) - Store.start(lines[i]);
        }
        return sum;
    }

    /** The lines {@code from} to before {@code to}, with line feeds between them. */
    public String text(int from, int to) {
        long size = bytes(from, to) + Math.max(0, to - from - 1);
        if (size > Integer.MAX_VALUE - 16) {
            throw new TooLarge();
        }
        byte[] all = new byte[(int) size];
        int at = 0;
        for (int i = from; i < to; i++) {
            if (i > from) {
                all[at++] = '\n';
            }
            long line = lines[i];
            int start = Store.start(line);
            int length = store.end(line) - start;
            System.arraycopy(store.bytes(line), start, all, at, length);
            at += length;
        }
        return new String(all, java.nio.charset.StandardCharsets.UTF_8);
    }

    public String text() {
        return text(0, size());
    }

    /** The text does not fit into one piece, which Java limits to two billion characters. */
    public static final class TooLarge extends RuntimeException {
        private static final long serialVersionUID = 1;
    }
}
