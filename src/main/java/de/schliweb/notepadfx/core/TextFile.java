package de.schliweb.notepadfx.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A text read from a file.
 *
 * @param mixed whether its lines end differently; {@code eol} is the most frequent way then
 * @param exact whether {@code encoding} fits every byte. If not, saving would change the file.
 * @param binary whether there are zero bytes, which no text has
 */
public record TextFile(
        Snapshot text, Encoding encoding, Eol eol, boolean mixed, boolean exact, boolean binary) {

    /** A file is taken in pieces of about this many bytes, cut after a line. */
    private static final int PIECE = 256 << 20;

    private static final int SMALL = 4 << 20;

    private static final Pattern DECLARED =
            Pattern.compile(
                    "(?:<\\?xml[^>]*encoding\\s*=\\s*|<meta[^>]*charset\\s*=\\s*|coding[:=]\\s*)"
                            + "[\"']?([-\\w.:]+)",
                    Pattern.CASE_INSENSITIVE);

    /** Says how far it is, from 0 to 1. */
    public interface Progress {
        void at(double share);
    }

    /**
     * Reads {@code size} bytes or more from {@code in}. Without {@code wanted} it finds out the
     * encoding: by the byte order mark, else UTF-8 if every byte fits, else what the file says about
     * itself, else Windows-1252.
     */
    public static TextFile read(
            InputStream in, long size, Encoding wanted, Cancel cancel, Progress progress)
            throws IOException {
        return new Reader(in, size, cancel, progress).read(wanted);
    }

    public static TextFile of(byte[] bytes, Encoding wanted) {
        try {
            return read(
                    new java.io.ByteArrayInputStream(bytes), bytes.length, wanted, new Cancel(),
                    share -> {});
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    private static final class Reader {
        private final InputStream in;
        private final long size;
        private final Cancel cancel;
        private final Progress progress;
        private final java.util.List<byte[]> pieces = new java.util.ArrayList<>();
        private final Store store = new Store();
        private final References lines = new References(1024);
        private long crlf;
        private long lf;
        private long cr;
        private boolean exact = true;

        Reader(InputStream in, long size, Cancel cancel, Progress progress) {
            this.in = in;
            this.size = size;
            this.cancel = cancel;
            this.progress = progress;
        }

        TextFile read(Encoding wanted) throws IOException {
            byte[] head = in.readNBytes((int) Math.min(64 << 10, Math.max(size, 64 << 10)));
            Encoding marked = marked(head);
            Encoding encoding;
            if (wanted != null) {
                encoding =
                        new Encoding(
                                wanted.charset(),
                                marked != null && marked.charset().equals(wanted.charset()));
            } else {
                encoding = marked != null ? marked : unmarkedUtf16(head);
            }
            boolean wide = encoding != null && encoding.isUtf16();
            boolean little = wide && encoding.charset().equals(StandardCharsets.UTF_16LE);
            take(head, encoding == null ? 0 : encoding.markBytes().length, wide, little);
            boolean binary = !wide && isBinary(head);
            Encoding chosen = encoding;
            if (encoding == null || encoding.isUtf8()) {
                boolean valid = true;
                for (byte[] piece : pieces) {
                    cancel.check();
                    valid = valid && isUtf8(piece);
                }
                if (valid) {
                    chosen = encoding == null ? Encoding.UTF8 : encoding;
                } else if (encoding == null) {
                    chosen = guess(head);
                    if (!convert(chosen, true)) {
                        chosen = Encoding.LATIN1; // which fits every byte
                        convert(chosen, true);
                    }
                } else {
                    exact = false;
                    convert(encoding, false);
                }
            } else {
                exact = convert(encoding, false);
            }
            for (int i = 0; i < pieces.size(); i++) {
                cancel.check();
                split(pieces.get(i), i == pieces.size() - 1);
                pieces.set(i, null);
                progress.at(0.8 + 0.2 * (i + 1) / pieces.size());
            }
            Eol eol =
                    crlf + lf + cr == 0
                            ? Eol.ofSystem()
                            : crlf >= lf && crlf >= cr ? Eol.CRLF : lf >= cr ? Eol.LF : Eol.CR;
            boolean mixed =
                    Long.signum(crlf) + Long.signum(lf) + Long.signum(cr) > 1;
            return new TextFile(
                    new Snapshot(store, lines.toArray()), chosen, eol, mixed, exact, binary);
        }

        /** Reads everything into {@link #pieces}, each but the last ending with a line feed. */
        private void take(byte[] head, int skip, boolean wide, boolean little) throws IOException {
            byte[] rest = Arrays.copyOfRange(head, skip, head.length);
            long done = head.length;
            while (true) {
                cancel.check();
                long left = Math.max(0, size - done);
                long room = rest.length + Math.min(left + 1, Math.max(PIECE, rest.length));
                if (room > Integer.MAX_VALUE - 16) {
                    throw new Snapshot.TooLarge(); // one line of a gigabyte
                }
                byte[] piece = Arrays.copyOf(rest, (int) room);
                int used = rest.length;
                int got;
                while (used < piece.length
                        && (got = in.read(piece, used, Math.min(16 << 20, piece.length - used)))
                                >= 0) {
                    used += got;
                    done += got;
                    cancel.check();
                    progress.at(size == 0 ? 0 : Math.min(0.8, 0.8 * done / size));
                }
                if (used < piece.length) {
                    pieces.add(Arrays.copyOf(piece, used));
                    return;
                }
                int cut = used;
                while (cut > 0 && !isLineFeed(piece, cut, wide, little)) {
                    cut--;
                }
                if (cut > 0) {
                    pieces.add(cut == piece.length ? piece : Arrays.copyOf(piece, cut));
                }
                rest = Arrays.copyOfRange(piece, cut, used);
            }
        }

        /** Whether a line feed ends before {@code end}. */
        private static boolean isLineFeed(byte[] b, int end, boolean wide, boolean little) {
            if (!wide) {
                return b[end - 1] == '\n';
            }
            return end % 2 == 0 && b[end - (little ? 2 : 1)] == '\n' && b[end - (little ? 1 : 2)] == 0;
        }

        /** Makes UTF-8 of all pieces. If a byte does not fit, false, and if strict no change. */
        private boolean convert(Encoding from, boolean strict) {
            java.util.List<byte[]> converted = new java.util.ArrayList<>();
            boolean fits = true;
            for (byte[] piece : pieces) {
                var out = new java.io.ByteArrayOutputStream(piece.length + (piece.length >> 3) + 16);
                boolean wide = from.isUtf16();
                boolean little = from.charset().equals(StandardCharsets.UTF_16LE);
                for (int start = 0, end; start < piece.length; start = end) {
                    cancel.check();
                    end = (int) Math.min(piece.length, (long) start + SMALL);
                    while (end < piece.length && !isLineFeed(piece, end, wide, little)) {
                        end++;
                    }
                    String text;
                    try {
                        text =
                                from.charset()
                                        .newDecoder()
                                        .onMalformedInput(CodingErrorAction.REPORT)
                                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                                        .decode(ByteBuffer.wrap(piece, start, end - start))
                                        .toString();
                        // Some, as Big5, read a few characters that they then write otherwise.
                        if (!from.charset().name().startsWith("UTF-")) {
                            byte[] back = text.getBytes(from.charset());
                            if (!Arrays.equals(back, 0, back.length, piece, start, end)) {
                                throw new CharacterCodingException();
                            }
                        }
                    } catch (CharacterCodingException e) {
                        if (strict) {
                            return false;
                        }
                        fits = false;
                        text = new String(piece, start, end - start, from.charset());
                    }
                    out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
                }
                converted.add(out.toByteArray());
            }
            pieces.clear();
            pieces.addAll(converted);
            return fits;
        }

        private Encoding guess(byte[] head) {
            Matcher declared =
                    DECLARED.matcher(
                            new String(
                                    head, 0, Math.min(head.length, 2048),
                                    StandardCharsets.ISO_8859_1));
            if (declared.find()) {
                try {
                    Charset charset = Charset.forName(declared.group(1));
                    Encoding said = new Encoding(charset, false);
                    if (!said.isUtf8() && !charset.name().startsWith("UTF-")) {
                        return said;
                    }
                } catch (IllegalArgumentException e) {
                    // It names none that there is.
                }
            }
            return Encoding.OTHERS.getFirst();
        }

        /** Finds the lines of a piece, in UTF-8 now, and hands it over to the store. */
        private void split(byte[] piece, boolean last) {
            long crlfBefore = crlf;
            long lfBefore = lf;
            long crBefore = cr;
            for (int i = 0; i < piece.length; i++) {
                byte b = piece[i];
                if (b == '\n') {
                    if (i > 0 && piece[i - 1] == '\r') {
                        crlf++;
                        cr--;
                    } else {
                        lf++;
                    }
                } else if (b == '\r') {
                    cr++;
                }
            }
            boolean returns = crlf > crlfBefore;
            boolean plain = cr == crBefore && !(returns && lf > lfBefore);
            byte[] bytes = piece;
            int used = piece.length;
            if (!plain) {
                bytes = new byte[piece.length + 1];
                used = 0;
                for (int i = 0; i < piece.length; i++) {
                    if (piece[i] == '\r') {
                        bytes[used++] = '\n';
                        if (i + 1 < piece.length && piece[i + 1] == '\n') {
                            i++;
                        }
                    } else {
                        bytes[used++] = piece[i];
                    }
                }
                returns = false;
            }
            if (last) {
                bytes = Arrays.copyOf(bytes, used + (returns ? 2 : 1));
                if (returns) {
                    bytes[used++] = '\r';
                }
                bytes[used++] = '\n';
            } else if (used < bytes.length) {
                bytes = Arrays.copyOf(bytes, used);
            }
            int block = store.add(bytes, returns);
            int start = 0;
            for (int i = 0; i < used; i++) {
                if (bytes[i] == '\n') {
                    lines.add(Store.reference(block, start));
                    start = i + 1;
                }
            }
        }
    }

    private static Encoding marked(byte[] head) {
        for (Encoding one : new Encoding[] {
            Encoding.UTF8_MARK, Encoding.UTF16LE, Encoding.UTF16BE
        }) {
            byte[] mark = one.markBytes();
            if (head.length >= mark.length
                    && Arrays.equals(head, 0, mark.length, mark, 0, mark.length)) {
                return one;
            }
        }
        return null;
    }

    /** UTF-16 without its mark: every other byte of Western text is zero. */
    private static Encoding unmarkedUtf16(byte[] head) {
        int length = Math.min(head.length, 4096) / 2 * 2;
        int even = 0;
        int odd = 0;
        for (int i = 0; i < length; i += 2) {
            even += head[i] == 0 ? 1 : 0;
            odd += head[i + 1] == 0 ? 1 : 0;
        }
        int pairs = length / 2;
        if (pairs < 2 || head.length % 2 != 0) {
            return null;
        }
        if (odd > pairs * 0.7 && even < pairs * 0.05) {
            return new Encoding(StandardCharsets.UTF_16LE, false);
        }
        if (even > pairs * 0.7 && odd < pairs * 0.05) {
            return new Encoding(StandardCharsets.UTF_16BE, false);
        }
        return null;
    }

    /** Whether {@code head}, the start of a file, has zero bytes as no text has. */
    public static boolean isBinary(byte[] head) {
        Encoding encoding = marked(head);
        encoding = encoding != null ? encoding : unmarkedUtf16(head);
        return (encoding == null || !encoding.isUtf16()) && has(head, (byte) 0);
    }

    private static boolean has(byte[] bytes, byte wanted) {
        for (byte b : bytes) {
            if (b == wanted) {
                return true;
            }
        }
        return false;
    }

    /** Whether all of it is well-formed UTF-8. */
    static boolean isUtf8(byte[] b) {
        int i = 0;
        int n = b.length;
        while (i < n) {
            int c = b[i++];
            if (c >= 0) {
                continue;
            }
            int more;
            int low = 0x80;
            int high = 0xBF;
            c &= 0xFF;
            if (c >= 0xC2 && c <= 0xDF) {
                more = 1;
            } else if (c >= 0xE0 && c <= 0xEF) {
                more = 2;
                low = c == 0xE0 ? 0xA0 : 0x80;
                high = c == 0xED ? 0x9F : 0xBF;
            } else if (c >= 0xF0 && c <= 0xF4) {
                more = 3;
                low = c == 0xF0 ? 0x90 : 0x80;
                high = c == 0xF4 ? 0x8F : 0xBF;
            } else {
                return false;
            }
            for (; more > 0; more--) {
                if (i >= n || (b[i] & 0xFF) < low || (b[i] & 0xFF) > high) {
                    return false;
                }
                i++;
                low = 0x80;
                high = 0xBF;
            }
        }
        return true;
    }

    /** A character that the encoding to save in does not have. */
    public static final class Unwritable extends IOException {
        private static final long serialVersionUID = 1;
        public final int line;
        public final int column;
        public final String character;

        Unwritable(int line, int column, String character) {
            super(character);
            this.line = line;
            this.column = column;
            this.character = character;
        }
    }

    /**
     * Writes {@code text}. Throws {@link Unwritable} if a character is missing in {@code encoding},
     * unless {@code anyway}: then a question mark stands for it.
     */
    public static void write(
            Snapshot text, Encoding encoding, Eol eol, boolean anyway, OutputStream out,
            Cancel cancel, Progress progress)
            throws IOException {
        out.write(encoding.markBytes());
        int size = text.size();
        if (encoding.isUtf8()) {
            byte[] end = eol.text.getBytes(StandardCharsets.US_ASCII);
            byte[] buffer = new byte[1 << 20];
            int used = 0;
            Store store = text.store();
            for (int i = 0; i < size; i++) {
                long line = text.lines()[i];
                byte[] from = store.bytes(line);
                int start = Store.start(line);
                int length = store.end(line) - start;
                if (used + length + end.length > buffer.length) {
                    out.write(buffer, 0, used);
                    used = 0;
                    cancel.check();
                    progress.at((double) i / size);
                }
                if (length + end.length > buffer.length) {
                    out.write(from, start, length);
                } else {
                    System.arraycopy(from, start, buffer, used, length);
                    used += length;
                }
                if (i < size - 1) {
                    System.arraycopy(end, 0, buffer, used, end.length);
                    used += end.length;
                }
            }
            out.write(buffer, 0, used);
            return;
        }
        CodingErrorAction action = anyway ? CodingErrorAction.REPLACE : CodingErrorAction.REPORT;
        CharsetEncoder encoder =
                encoding.charset()
                        .newEncoder()
                        .onMalformedInput(action)
                        .onUnmappableCharacter(action);
        for (int from = 0, to; from < size; from = to) {
            cancel.check();
            progress.at((double) from / size);
            to = blockEnd(text, from, size, SMALL);
            String block = text.text(from, to);
            String piece = (eol == Eol.LF ? block : block.replace("\n", eol.text))
                    + (to < size ? eol.text : "");
            try {
                ByteBuffer bytes = encoder.encode(CharBuffer.wrap(piece));
                out.write(bytes.array(), bytes.arrayOffset(), bytes.limit());
            } catch (CharacterCodingException e) {
                throw unwritable(text, from, to, encoding.charset().newEncoder());
            }
        }
    }

    /** The end of a block of whole lines that starts at {@code from} and has about {@code bytes}. */
    static int blockEnd(Snapshot text, int from, int end, int bytes) {
        long sum = 0;
        int to = from;
        do {
            long line = text.lines()[to++];
            sum += text.store().end(line) - Store.start(line) + 1;
        } while (to < end && sum < bytes);
        return to;
    }

    private static Unwritable unwritable(Snapshot text, int from, int to, CharsetEncoder encoder) {
        for (int i = from; i < to; i++) {
            String line = text.line(i);
            for (int at = 0, next; at < line.length(); at = next) {
                next = line.offsetByCodePoints(at, 1);
                String one = line.substring(at, next);
                if (!encoder.canEncode(one)) {
                    return new Unwritable(i, at, one);
                }
            }
        }
        return new Unwritable(from, 0, "?");
    }
}
