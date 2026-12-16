package de.schliweb.notepadfx.core;

import java.text.Collator;
import java.util.Arrays;
import java.util.concurrent.RecursiveAction;
import java.util.function.UnaryOperator;

/**
 * What can be done with whole lines. Each takes the lines {@code from} to before {@code to} of a
 * text and returns what comes in their place, as references into the text's store.
 */
public final class LineOps {

    private LineOps() {}

    public interface Operation {
        long[] apply(Snapshot text, int from, int to, Cancel cancel);
    }

    /** By the characters' numbers: capital before small letters, as computers sort. */
    public static final Operation SORT =
            (text, from, to, cancel) -> sort(text, from, to, text.store()::compare, cancel);

    public static final Operation SORT_DOWN =
            (text, from, to, cancel) ->
                    sort(text, from, to, (a, b) -> text.store().compare(b, a), cancel);

    /** As in a dictionary of the user's language, where case and accents come last. */
    public static final Operation SORT_WORDS =
            (text, from, to, cancel) -> {
                Collator rules = Collator.getInstance();
                ThreadLocal<Collator> own =
                        ThreadLocal.withInitial(() -> (Collator) rules.clone());
                return sort(
                        text, from, to,
                        (a, b) -> own.get().compare(text.store().text(a), text.store().text(b)),
                        cancel);
            };

    /**
     * By the first number in each line, with a decimal point or comma and with or without marks for
     * thousands; lines without one come first, as they were.
     */
    public static final Operation SORT_NUMBERS =
            (text, from, to, cancel) -> {
                int count = to - from;
                java.math.BigDecimal[] numbers = new java.math.BigDecimal[count];
                long[] order = new long[count];
                // 1.234 may be a thousand or little more than one: the other lines tell.
                References unclear = new References(16);
                int[] votes = new int[2];
                for (int i = 0; i < count; i++) {
                    check(i, cancel);
                    String found = numeral(text.line(from + i));
                    if (found != null && (numbers[i] = number(found, votes)) == null) {
                        unclear.add(i);
                    }
                    order[i] = i;
                }
                char point =
                        votes[0] == votes[1]
                                ? java.text.DecimalFormatSymbols.getInstance().getDecimalSeparator()
                                : votes[0] > votes[1] ? '.' : ',';
                for (int i = 0; i < unclear.size(); i++) {
                    check(i, cancel);
                    int at = (int) unclear.get(i);
                    String found = numeral(text.line(from + at));
                    numbers[at] =
                            new java.math.BigDecimal(
                                    found.indexOf(point) >= 0
                                            ? found.replace(',', '.')
                                            : found.replaceAll("[.,]", ""));
                }
                sort(
                        order,
                        (a, b) -> {
                            var one = numbers[(int) a];
                            var other = numbers[(int) b];
                            return one == null || other == null
                                    ? Boolean.compare(one != null, other != null)
                                    : one.compareTo(other);
                        },
                        cancel);
                for (int i = 0; i < count; i++) {
                    order[i] = text.lines()[from + (int) order[i]];
                }
                return order;
            };

    private static final java.util.regex.Pattern NUMBER =
            java.util.regex.Pattern.compile(
                    "((?<![\\p{L}\\p{N}])[-+\u2212])?"
                            + "((?:\\d{1,100}+(?:['\u2019\u00a0\u202f]\\d{3}(?!\\d))*+(?:[.,]\\d{1,100}+)*+"
                            + "|(?<![\\p{L}\\p{N}.,])\\.\\d{1,100}+)" // .5
                            + "(?:[eE][-+]?\\d{1,4}+(?![\\p{L}\\p{N}]))?)"); // 1e3

    /** The first number in a line as it stands there, without marks for thousands that are clear. */
    private static String numeral(String line) {
        var match = NUMBER.matcher(line);
        if (!match.find()) {
            return null;
        }
        String digits = match.group(2).replaceAll("['\u2019\u00a0\u202f]", "");
        boolean minus = match.group(1) != null && !match.group(1).equals("+");
        return minus ? "-" + digits : digits;
    }

    /**
     * The number that {@code found} stands for, or null if its only point or comma may be one for
     * thousands as well. Notes in {@code votes} whether it has a decimal point or comma.
     */
    private static java.math.BigDecimal number(String found, int[] votes) {
        int power = Math.max(found.indexOf('e'), found.indexOf('E'));
        if (power > 0) {
            java.math.BigDecimal before = number(found.substring(0, power), votes);
            return before == null
                    ? null
                    : before.scaleByPowerOfTen(Integer.parseInt(found.substring(power + 1)));
        }
        int first = first(found, 0);
        if (first < 0) {
            return new java.math.BigDecimal(found);
        }
        char sign = found.charAt(first);
        int other = found.indexOf(sign == '.' ? ',' : '.');
        int next = first(found, first + 1);
        int length = found.length();
        int before = first - (found.startsWith("-") ? 1 : 0);
        if (next < 0) {
            if (length - first == 4 && before > 0 && before <= 3 && found.charAt(first - before) != '0') {
                return null;
            }
            votes[sign == '.' ? 0 : 1]++;
            return new java.math.BigDecimal(found.replace(',', '.'));
        }
        // 1.234.567,8 has threes up to the other sign, and that sign once.
        int end = other < 0 ? length : other;
        boolean grouped = before <= 3 && (end - first) % 4 == 0;
        for (int i = first; grouped && i < end; i += 4) {
            grouped = found.charAt(i) == sign && first(found, i + 1) == (i + 4 < length ? i + 4 : -1);
        }
        if (grouped && (other < 0 || first(found, other + 1) < 0)) {
            if (other >= 0) {
                votes[sign == '.' ? 1 : 0]++;
            }
            return new java.math.BigDecimal(
                    found.substring(0, end).replace(String.valueOf(sign), "")
                            + (other < 0 ? "" : "." + found.substring(other + 1)));
        }
        // A date, a version or a list: 24.12.2026 counts as 24.12, and 1,2,3 as 1.
        return new java.math.BigDecimal(found.substring(0, sign == '.' ? next : first));
    }

    private static int first(String found, int from) {
        for (int i = from; i < found.length(); i++) {
            if (found.charAt(i) == '.' || found.charAt(i) == ',') {
                return i;
            }
        }
        return -1;
    }

    public static final Operation REVERSE =
            (text, from, to, cancel) -> {
                long[] out = new long[to - from];
                for (int i = 0; i < out.length; i++) {
                    out[i] = text.lines()[to - 1 - i];
                }
                return out;
            };

    /** Keeps the first of all lines that are the same. */
    public static final Operation UNIQUE =
            (text, from, to, cancel) -> {
                Store store = text.store();
                References out = new References(16);
                int size = Integer.highestOneBit(Math.max(16, (int) Math.min(1 << 29, (to - from) * 2L))) << 1;
                int[] seen = new int[size]; // the place in out, plus 1
                for (int i = from; i < to; i++) {
                    check(i, cancel);
                    long line = text.lines()[i];
                    int at = hash(store, line) & size - 1;
                    while (seen[at] != 0 && !store.same(out.get(seen[at] - 1), line)) {
                        at = at + 1 & size - 1;
                    }
                    if (seen[at] == 0) {
                        out.add(line);
                        seen[at] = out.size();
                    }
                }
                return out.toArray();
            };

    private static int hash(Store store, long line) {
        byte[] bytes = store.bytes(line);
        int hash = 0;
        for (int i = Store.start(line), end = store.end(line); i < end; i++) {
            hash = hash * 31 + bytes[i];
        }
        hash *= 0x9E3779B9;
        return hash ^ hash >>> 15;
    }

    /** Removes lines that are the same as the one before. */
    public static final Operation UNIQUE_NEIGHBOURS =
            (text, from, to, cancel) -> {
                References out = new References(16);
                for (int i = from; i < to; i++) {
                    check(i, cancel);
                    if (i == from || !text.store().same(text.lines()[i - 1], text.lines()[i])) {
                        out.add(text.lines()[i]);
                    }
                }
                return out.toArray();
            };

    /** Removes empty lines, also those with nothing but white space. */
    public static final Operation REMOVE_EMPTY =
            (text, from, to, cancel) -> {
                References out = new References(16);
                for (int i = from; i < to; i++) {
                    check(i, cancel);
                    long line = text.lines()[i];
                    if (Store.start(line) < trimmedEnd(text.store(), line)) {
                        out.add(line);
                    }
                }
                return out.toArray();
            };

    public static final Operation TRIM_END =
            (text, from, to, cancel) -> trim(text, from, to, false, cancel);

    public static final Operation TRIM =
            (text, from, to, cancel) -> trim(text, from, to, true, cancel);

    /** Makes one line of all, with a space where they met. */
    public static final Operation JOIN =
            (text, from, to, cancel) -> {
                StringBuilder all = new StringBuilder();
                for (int i = from; i < to; i++) {
                    check(i, cancel);
                    String line = text.line(i);
                    String part = i == from ? line.stripTrailing() : line.strip();
                    if (!part.isEmpty()) {
                        all.append(all.isEmpty() ? "" : " ").append(part);
                    }
                }
                Store.Writer writer = text.store().new Writer();
                writer.line(all);
                return writer.finish();
            };

    /** Changes each line on its own. */
    public static Operation each(UnaryOperator<String> change) {
        return (text, from, to, cancel) -> {
            Store.Writer writer = text.store().new Writer();
            for (int i = from; i < to; i++) {
                check(i, cancel);
                writer.line(change.apply(text.line(i)));
            }
            return writer.finish();
        };
    }

    /** Puts spaces for tabs, up to the next column that {@code width} divides. */
    public static String tabsToSpaces(String line, int width) {
        if (line.indexOf('\t') < 0) {
            return line;
        }
        StringBuilder out = new StringBuilder();
        int column = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\t') {
                int spaces = width - column % width;
                out.repeat(' ', spaces);
                column += spaces;
            } else {
                out.append(c);
                column += Character.isLowSurrogate(c) ? 0 : 1;
            }
        }
        return out.toString();
    }

    /** Puts tabs for the spaces a line starts with. */
    public static String spacesToTabs(String line, int width) {
        int end = 0;
        int column = 0;
        while (end < line.length() && (line.charAt(end) == ' ' || line.charAt(end) == '\t')) {
            column += line.charAt(end++) == ' ' ? 1 : width - column % width;
        }
        return "\t".repeat(column / width) + " ".repeat(column % width) + line.substring(end);
    }

    private static long[] trim(Snapshot text, int from, int to, boolean start, Cancel cancel) {
        Store store = text.store();
        Store.Writer writer = store.new Writer();
        long[] out = Arrays.copyOfRange(text.lines(), from, to);
        References changed = new References(16);
        for (int i = 0; i < out.length; i++) {
            check(i, cancel);
            long line = out[i];
            byte[] bytes = store.bytes(line);
            int end = trimmedEnd(store, line);
            int at = Store.start(line);
            while (start && at < end && (bytes[at] == ' ' || bytes[at] == '\t')) {
                at++;
            }
            if (end < store.end(line) || at > Store.start(line)) {
                writer.line(bytes, at, end);
                changed.add(i);
            }
        }
        long[] written = writer.finish();
        for (int i = 0; i < written.length; i++) {
            out[(int) changed.get(i)] = written[i];
        }
        return out;
    }

    private static int trimmedEnd(Store store, long line) {
        byte[] bytes = store.bytes(line);
        int end = store.end(line);
        while (end > Store.start(line) && (bytes[end - 1] == ' ' || bytes[end - 1] == '\t')) {
            end--;
        }
        return end;
    }

    static void check(int i, Cancel cancel) {
        if ((i & 0xFFF) == 0) {
            cancel.check();
        }
    }

    private interface Order {
        int compare(long one, long other);
    }

    private static long[] sort(Snapshot text, int from, int to, Order order, Cancel cancel) {
        long[] out = Arrays.copyOfRange(text.lines(), from, to);
        sort(out, order, cancel);
        return out;
    }

    /** Lines that are the same for {@code order} stay as they were. */
    private static void sort(long[] items, Order order, Cancel cancel) {
        new Merge(items, items.clone(), 0, items.length, order, cancel).invoke();
    }

    /** Sorts {@code from} into {@code into}, which holds the same items. */
    private static final class Merge extends RecursiveAction {
        private static final long serialVersionUID = 1;
        private final transient long[] into;
        private final transient long[] from;
        private final int start;
        private final int end;
        private final transient Order order;
        private final transient Cancel cancel;

        Merge(long[] into, long[] from, int start, int end, Order order, Cancel cancel) {
            this.into = into;
            this.from = from;
            this.start = start;
            this.end = end;
            this.order = order;
            this.cancel = cancel;
        }

        @Override
        protected void compute() {
            int length = end - start;
            if (length < 8) {
                for (int i = start + 1; i < end; i++) {
                    long item = into[i];
                    int at = i;
                    while (at > start && order.compare(into[at - 1], item) > 0) {
                        into[at] = into[--at];
                    }
                    into[at] = item;
                }
                return;
            }
            int middle = start + length / 2;
            Merge left = new Merge(from, into, start, middle, order, cancel);
            Merge right = new Merge(from, into, middle, end, order, cancel);
            if (length > 4096) {
                cancel.check();
                invokeAll(left, right);
            } else {
                left.compute();
                right.compute();
            }
            if (order.compare(from[middle - 1], from[middle]) <= 0) {
                System.arraycopy(from, start, into, start, length);
                return;
            }
            int a = start;
            int b = middle;
            for (int i = start; i < end; i++) {
                if ((i & 0xFFFF) == 0) {
                    cancel.check();
                }
                into[i] = b >= end || a < middle && order.compare(from[a], from[b]) <= 0
                        ? from[a++]
                        : from[b++];
            }
        }
    }
}
