package de.schliweb.notepadfx.core;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.BitSet;

/**
 * Sets JSON anew, with or without line breaks. Only white space changes: numbers, strings, the
 * order and doubled names stay as they are. Several values one after another are fine, as in logs.
 * It reads the bytes and never builds the values, so size does not matter.
 */
public final class Json {

    private final Snapshot text;
    private final String indent;
    private final Cancel cancel;
    private final Store.Writer writer;

    /** The line being written. */
    private byte[] out = new byte[1024];

    private int used;

    /** Whether a value at the top has just ended. */
    private boolean top;

    private int line;
    private byte[] bytes;
    private int lineStart;
    private int at;
    private int end;

    private Json(Snapshot text, int from, String indent, Cancel cancel) {
        this.text = text;
        this.indent = indent;
        this.cancel = cancel;
        line = from;
        writer = text.store().new Writer();
    }

    /** With {@code indent} for each level, or without any white space if it is null. */
    public static long[] format(Snapshot text, int from, int to, String indent, Cancel cancel) {
        return new Json(text, from, indent, cancel).run(to);
    }

    private long[] run(int to) {
        BitSet objects = new BitSet();
        int depth = 0;
        // What may come next.
        final int value = 0;
        final int first = 1; // a value or the end of an array, a name or the end of an object
        final int name = 2;
        final int more = 3; // a comma or an end
        int next = value;
        boolean any = false;
        for (; line < to; line++) {
            LineOps.check(line, cancel);
            long reference = text.lines()[line];
            bytes = text.store().bytes(reference);
            lineStart = Store.start(reference);
            at = lineStart;
            end = text.store().end(reference);
            while (at < end) {
                byte b = bytes[at];
                if (b == ' ' || b == '\t' || b == '\r') {
                    at++;
                    continue;
                }
                boolean object = depth > 0 && objects.get(depth);
                if (next == more) {
                    if (depth == 0) {
                        top = true;
                        newLine(0);
                        top = false;
                        next = value;
                        continue;
                    }
                    if (b == ',') {
                        put(b);
                        newLine(depth);
                        next = object ? name : value;
                        at++;
                        continue;
                    }
                    if (b != (object ? '}' : ']')) {
                        throw wrong(FormatException.Reason.UNEXPECTED);
                    }
                    depth--;
                    newLine(depth);
                    put(b);
                    at++;
                    continue;
                }
                if (next == first && b == (object ? '}' : ']')) {
                    depth--;
                    put(b);
                    at++;
                    next = more;
                    continue;
                }
                if (next == first) {
                    newLine(depth);
                    next = object ? name : value;
                }
                if (next == name) {
                    if (b != '"') {
                        throw wrong(FormatException.Reason.UNEXPECTED);
                    }
                    string();
                    next = 4; // the colon
                    continue;
                }
                if (next == 4) {
                    if (b != ':') {
                        throw wrong(FormatException.Reason.UNEXPECTED);
                    }
                    put(b);
                    if (indent != null) {
                        put((byte) ' ');
                    }
                    at++;
                    next = value;
                    continue;
                }
                any = true;
                next = more;
                switch (b) {
                    case '{', '[' -> {
                        put(b);
                        objects.set(++depth, b == '{');
                        at++;
                        next = first;
                    }
                    case '"' -> string();
                    case '-', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9' -> number();
                    default -> word();
                }
            }
        }
        line = to - 1;
        at = end;
        if (!any) {
            throw wrong(FormatException.Reason.EMPTY);
        }
        if (depth > 0 || next != more) {
            throw wrong(FormatException.Reason.END);
        }
        writer.line(out, 0, used);
        return writer.finish();
    }

    private void string() {
        int start = at++;
        while (at < end) {
            byte b = bytes[at];
            if (b == '"') {
                at++;
                put(start, at);
                return;
            }
            if (b == '\\') {
                at++;
                if (at < end && "\"\\/bfnrtu".indexOf(bytes[at]) < 0) {
                    throw wrong(FormatException.Reason.STRING);
                }
                if (at < end && bytes[at] == 'u') {
                    for (int i = 1; i <= 4; i++) {
                        if (at + i >= end || Character.digit(bytes[at + i], 16) < 0) {
                            throw wrong(FormatException.Reason.STRING);
                        }
                    }
                }
            } else if (b >= 0 && b < ' ') {
                throw wrong(FormatException.Reason.STRING);
            }
            at++;
        }
        at = start;
        throw wrong(FormatException.Reason.STRING);
    }

    private int digits() {
        int from = at;
        while (at < end && bytes[at] >= '0' && bytes[at] <= '9') {
            at++;
        }
        return at - from;
    }

    private void number() {
        int start = at;
        at += bytes[at] == '-' ? 1 : 0;
        boolean zero = at < end && bytes[at] == '0';
        int whole = digits();
        boolean right = whole == 1 || whole > 1 && !zero;
        if (right && at < end && bytes[at] == '.') {
            at++;
            right = digits() > 0;
        }
        if (right && at < end && (bytes[at] == 'e' || bytes[at] == 'E')) {
            at++;
            at += at < end && (bytes[at] == '+' || bytes[at] == '-') ? 1 : 0;
            right = digits() > 0;
        }
        // 1-2 is one wrong number, not two values.
        if (!right || at < end && (isWord(bytes[at]) || bytes[at] == '-' || bytes[at] == '+')) {
            at = start;
            throw wrong(FormatException.Reason.NUMBER);
        }
        put(start, at);
    }

    private static boolean isWord(byte b) {
        return b < 0 || Character.isLetterOrDigit(b) || b == '_' || b == '.';
    }

    private void word() {
        int start = at;
        while (at < end && isWord(bytes[at])) {
            at++;
        }
        String word = new String(bytes, start, at - start, StandardCharsets.UTF_8);
        if (!word.equals("true") && !word.equals("false") && !word.equals("null")) {
            at = start;
            throw wrong(
                    word.isEmpty()
                            ? FormatException.Reason.UNEXPECTED
                            : FormatException.Reason.WORD);
        }
        put(start, at);
    }

    private FormatException wrong(FormatException.Reason reason) {
        int column =
                bytes == null
                        ? 0
                        : new String(bytes, lineStart, at - lineStart, StandardCharsets.UTF_8)
                                .length();
        String rest =
                bytes == null || at >= end
                        ? ""
                        : new String(bytes, at, Math.min(80, end - at), StandardCharsets.UTF_8);
        int length = 0;
        while (length < rest.length()
                && length < 30
                && Character.isLetterOrDigit(rest.charAt(length))) {
            length++;
        }
        if (length == 0 && !rest.isEmpty()) {
            length = rest.offsetByCodePoints(0, 1);
        }
        return new FormatException(reason, line, column, rest.substring(0, length));
    }

    private void room(int more) {
        if (out.length - used < more) {
            out = Arrays.copyOf(
                    out,
                    (int) Math.min(Integer.MAX_VALUE - 16, Math.max((long) used + more, out.length * 2L)));
        }
    }

    private void put(byte b) {
        room(1);
        out[used++] = b;
    }

    private void put(int from, int to) {
        room(to - from);
        System.arraycopy(bytes, from, out, used, to - from);
        used += to - from;
    }

    /** Between two values at the top there is always one, or they would run together. */
    private void newLine(int depth) {
        if (indent == null && !top) {
            return;
        }
        writer.line(out, 0, used);
        used = 0;
        for (int i = 0; i < depth; i++) {
            for (int j = 0; j < indent.length(); j++) {
                put((byte) indent.charAt(j));
            }
        }
    }
}
