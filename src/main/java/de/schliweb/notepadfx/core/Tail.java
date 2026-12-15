package de.schliweb.notepadfx.core;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;

/**
 * Reads what was added to the end of a file, as {@code tail -f} does. Only the last line of the
 * text is read again, as it may have been unfinished; everything before it stays as it is.
 */
public final class Tail {

    private static final int LF = '\n';
    private static final int CR = '\r';

    private Tail() {}

    /**
     * The lines from where the last line started to the end of the file.
     *
     * @param done the finished lines, whose last (empty) one is not part of the text
     * @param rest the last line, perhaps not finished yet, without a carriage return at its end; also
     *     a single empty one
     * @param next where that last line starts in the file
     */
    public record Grown(TextFile done, TextFile rest, long next) {

        /** Writes the lines in place of the last line there was. */
        public void writeTo(Store.Writer writer) {
            Snapshot finished = done.text();
            for (int i = 0; i < finished.size() - 1; i++) {
                copy(finished, i, writer);
            }
            for (int i = 0; i < rest.text().size(); i++) {
                copy(rest.text(), i, writer);
            }
        }

        private static void copy(Snapshot from, int index, Store.Writer writer) {
            long line = from.lines()[index];
            Store store = from.store();
            writer.line(store.bytes(line), Store.start(line), store.end(line));
        }

        /** How many lines it has; one of them is in place of the last line there was. */
        public int size() {
            return done.text().size() - 1 + rest.text().size();
        }

        /** Whether a line was finished, so that {@link TextFile#eol()} of {@code done} says something. */
        public boolean ended() {
            return done.text().size() > 1;
        }
    }

    /**
     * Where the last line of the first {@code size} bytes starts, never before {@code floor}. A
     * carriage return at the very end does not end a line yet: a line feed may still follow.
     */
    public static long lastLine(FileChannel channel, long size, Encoding encoding, long floor)
            throws IOException {
        int unit = unit(encoding);
        boolean little = encoding.charset().equals(StandardCharsets.UTF_16LE);
        long end = size;
        while (end > floor) {
            long start = Math.max(floor, end - (64 << 10));
            start -= (start - floor) % unit;
            long readTo = Math.min(size, end + unit); // to see what follows a carriage return
            byte[] bytes = new byte[(int) (readTo - start)];
            int got = 0;
            while (got < bytes.length) {
                int now = channel.read(ByteBuffer.wrap(bytes, got, bytes.length - got), start + got);
                if (now < 0) {
                    break;
                }
                got += now;
            }
            int last = (int) (end - start) - unit;
            last -= last % unit;
            for (int at = last; at >= 0; at -= unit) {
                if (at + unit <= got && endsLine(bytes, at, unit, little, got)) {
                    return start + at + unit;
                }
            }
            end = start;
        }
        return floor;
    }

    /** The same for the whole file: its last line starts after the byte order mark at the earliest. */
    public static long lastLine(FileChannel channel, long size, Encoding encoding)
            throws IOException {
        return lastLine(channel, size, encoding, Math.min(size, encoding.markBytes().length));
    }

    /**
     * Reads the first {@code size} bytes as a whole text; without {@code wanted} it finds out the
     * encoding.
     */
    public static TextFile whole(
            FileChannel channel, long size, Encoding wanted, Cancel cancel, TextFile.Progress progress)
            throws IOException {
        TextFile text = TextFile.read(part(channel, 0, size), size, wanted, cancel, progress);
        long end = usable(channel, size, text.encoding());
        return end == size
                ? text
                : TextFile.read(part(channel, 0, end), end, text.encoding(), cancel, progress);
    }

    /**
     * How much of the first {@code size} bytes can be shown: not a carriage return at the very end,
     * which would be a line end of its own if a line feed followed.
     */
    public static long usable(FileChannel channel, long size, Encoding encoding)
            throws IOException {
        int unit = unit(encoding);
        if (size - unit < encoding.markBytes().length) {
            return size;
        }
        byte[] bytes = new byte[unit];
        if (channel.read(ByteBuffer.wrap(bytes), size - unit) < unit) {
            return size;
        }
        boolean little = encoding.charset().equals(StandardCharsets.UTF_16LE);
        return code(bytes, 0, unit, little) == CR ? size - unit : size;
    }

    /** Whether the character at {@code at} ends a line, as far as {@code got} bytes tell. */
    private static boolean endsLine(byte[] b, int at, int unit, boolean little, int got) {
        int code = code(b, at, unit, little);
        if (code == LF) {
            return true;
        }
        return code == CR && at + 2 * unit <= got && code(b, at + unit, unit, little) != LF;
    }

    private static int code(byte[] b, int at, int unit, boolean little) {
        if (unit == 1) {
            return b[at] & 0xFF;
        }
        int first = b[at] & 0xFF;
        int second = b[at + 1] & 0xFF;
        return little ? first | second << 8 : first << 8 | second;
    }

    /**
     * Reads the bytes from {@code from}, the start of the last line, to {@code size}. What may be
     * added meanwhile is left for the next time.
     */
    public static Grown read(
            FileChannel channel, long from, long size, Encoding encoding, Cancel cancel)
            throws IOException {
        Encoding plain = new Encoding(encoding.charset(), false); // a mark is only at the start
        long next = lastLine(channel, size, encoding, from);
        long end = Math.max(next, usable(channel, size, encoding));
        TextFile done = TextFile.read(part(channel, from, next), next - from, plain, cancel, at -> {});
        TextFile rest = TextFile.read(part(channel, next, end), end - next, plain, cancel, at -> {});
        return new Grown(done, rest, next);
    }

    private static int unit(Encoding encoding) {
        return encoding.isUtf16() ? 2 : 1;
    }

    /** The bytes {@code from} to before {@code to}, however long the file is by now. */
    private static InputStream part(FileChannel channel, long from, long to) {
        return new InputStream() {
            private long at = from;

            @Override
            public int read() throws IOException {
                byte[] one = new byte[1];
                return read(one, 0, 1) < 0 ? -1 : one[0] & 0xFF;
            }

            @Override
            public int read(byte[] b, int offset, int length) throws IOException {
                if (at >= to) {
                    return -1;
                }
                if (length == 0) {
                    return 0;
                }
                int got =
                        channel.read(
                                ByteBuffer.wrap(b, offset, (int) Math.min(length, to - at)), at);
                if (got < 0) {
                    return -1;
                }
                at += got;
                return got;
            }
        };
    }
}
