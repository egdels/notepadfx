package de.schliweb.notepadfx.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Finds where two texts differ. Lines that are there exactly once on both sides and in the same
 * order hold the texts together, so moved or repeated lines do not lead it astray; what is between
 * them is compared by the shortest way to change one into the other.
 */
public final class Diff {

    /** Lines {@code from} to before {@code to} of the left text became those of the right one. */
    public record Change(int leftFrom, int leftTo, int rightFrom, int rightTo) {}

    /** A part of a line, by its characters. */
    public record Span(int from, int to) {}

    /** What differs within two lines that stand opposite each other. */
    public record Inline(List<Span> left, List<Span> right) {}

    /** After so many steps it goes on from the furthest place reached, not the shortest way. */
    private static final int MOST_STEPS = 3000;

    private final int[] left;
    private final int[] right;
    private final Cancel cancel;
    private final int[] leftCount;
    private final int[] rightCount;
    private final int[] rightPlace;
    /** Whether a line has no partner on the other side. */
    private final boolean[] leftAlone;

    private final boolean[] rightAlone;

    private Diff(int[] left, int[] right, int kinds, Cancel cancel) {
        this.left = left;
        this.right = right;
        this.cancel = cancel;
        leftCount = new int[kinds];
        rightCount = new int[kinds];
        rightPlace = new int[kinds];
        leftAlone = new boolean[left.length];
        rightAlone = new boolean[right.length];
    }

    public static List<Change> of(
            Snapshot left, Snapshot right, boolean ignoreSpace, boolean ignoreCase, Cancel cancel) {
        // What is the same at the start and the end needs no further look.
        int start = 0;
        int leftEnd = left.size();
        int rightEnd = right.size();
        while (start < leftEnd && start < rightEnd && same(left, start, right, start)) {
            LineOps.check(start++, cancel);
        }
        while (start < leftEnd && start < rightEnd && same(left, leftEnd - 1, right, rightEnd - 1)) {
            LineOps.check(leftEnd--, cancel);
            rightEnd--;
        }
        if (start == leftEnd && start == rightEnd) {
            return List.of();
        }
        if (start == leftEnd || start == rightEnd) {
            return List.of(new Change(start, leftEnd, start, rightEnd));
        }
        Snapshot a = part(left, start, leftEnd);
        Snapshot b = part(right, start, rightEnd);
        Kinds kinds = new Kinds(a.size() + (long) b.size());
        int skipped = start;
        return of(
                        kinds.number(a, ignoreSpace, ignoreCase, cancel),
                        kinds.number(b, ignoreSpace, ignoreCase, cancel),
                        kinds.count, cancel)
                .stream()
                .map(c -> new Change(c.leftFrom + skipped, c.leftTo + skipped,
                        c.rightFrom + skipped, c.rightTo + skipped))
                .toList();
    }

    private static Snapshot part(Snapshot text, int from, int to) {
        return new Snapshot(text.store(), Arrays.copyOfRange(text.lines(), from, to));
    }

    private static boolean same(Snapshot left, int i, Snapshot right, int j) {
        long a = left.lines()[i];
        long b = right.lines()[j];
        Store one = left.store();
        Store two = right.store();
        return one == two && a == b
                || Arrays.equals(
                        one.bytes(a), Store.start(a), one.end(a),
                        two.bytes(b), Store.start(b), two.end(b));
    }

    /** {@code left} and {@code right} consist of numbers from 0 to before {@code kinds}. */
    static List<Change> of(int[] left, int[] right, int kinds, Cancel cancel) {
        Diff diff = new Diff(left, right, kinds, cancel);
        diff.compare();
        List<Change> changes = new ArrayList<>();
        int a = 0;
        int b = 0;
        while (a < left.length || b < right.length) {
            int fromA = a;
            int fromB = b;
            while (a < left.length && diff.leftAlone[a]) {
                a++;
            }
            while (b < right.length && diff.rightAlone[b]) {
                b++;
            }
            if (a > fromA || b > fromB) {
                changes.add(new Change(fromA, a, fromB, b));
            } else {
                a++;
                b++;
            }
        }
        return changes;
    }

    /** Gives lines that are the same the same number. */
    private static final class Kinds {
        private final int[] table;
        private final Snapshot[] owners;
        private final References lines = new References(1024);
        private final java.util.BitSet second = new java.util.BitSet();
        private final List<Snapshot> texts = new ArrayList<>();
        private final java.util.HashMap<String, Integer> simplified = new java.util.HashMap<>();
        int count;

        Kinds(long most) {
            table = new int[Integer.highestOneBit((int) Math.min(1 << 29, Math.max(16, most * 2))) << 1];
            owners = new Snapshot[2];
        }

        int[] number(Snapshot text, boolean ignoreSpace, boolean ignoreCase, Cancel cancel) {
            owners[texts.size()] = text;
            texts.add(text);
            boolean isSecond = texts.size() == 2;
            int[] numbers = new int[text.size()];
            for (int i = 0; i < numbers.length; i++) {
                LineOps.check(i, cancel);
                if (ignoreSpace || ignoreCase) {
                    String line = text.line(i);
                    line = ignoreSpace ? simple(line) : line;
                    line = ignoreCase ? line.toLowerCase(java.util.Locale.ROOT) : line;
                    Integer known = simplified.putIfAbsent(line, count);
                    numbers[i] = known == null ? count++ : known;
                } else {
                    numbers[i] = number(text, text.lines()[i], isSecond);
                }
            }
            return numbers;
        }

        private int number(Snapshot text, long line, boolean isSecond) {
            byte[] bytes = text.store().bytes(line);
            int start = Store.start(line);
            int end = text.store().end(line);
            int hash = 0;
            for (int i = start; i < end; i++) {
                hash = hash * 31 + bytes[i];
            }
            hash *= 0x9E3779B9;
            int at = (hash ^ hash >>> 15) & table.length - 1;
            while (table[at] != 0) {
                int known = table[at] - 1;
                long other = lines.get(known);
                Store store = owners[second.get(known) ? 1 : 0].store();
                if (Arrays.equals(
                        bytes, start, end,
                        store.bytes(other), Store.start(other), store.end(other))) {
                    return known;
                }
                at = at + 1 & table.length - 1;
            }
            table[at] = count + 1;
            lines.add(line);
            if (isSecond) {
                second.set(count);
            }
            return count++;
        }
    }

    /** The line with every run of white space as one space and none at its ends. */
    private static String simple(String line) {
        StringBuilder out = new StringBuilder(line.length());
        boolean space = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (Character.isWhitespace(c) || c == ' ') {
                space = true;
            } else {
                if (space && !out.isEmpty()) {
                    out.append(' ');
                }
                space = false;
                out.append(c);
            }
        }
        return out.toString();
    }

    private record Part(int a, int aEnd, int b, int bEnd) {}

    private void compare() {
        // A list instead of calls within calls: a huge text may need very many.
        var open = new java.util.ArrayDeque<Part>();
        open.push(new Part(0, left.length, 0, right.length));
        while (!open.isEmpty()) {
            cancel.check();
            Part part = open.pop();
            int a = part.a;
            int aEnd = part.aEnd;
            int b = part.b;
            int bEnd = part.bEnd;
            while (a < aEnd && b < bEnd && left[a] == right[b]) {
                a++;
                b++;
            }
            while (a < aEnd && b < bEnd && left[aEnd - 1] == right[bEnd - 1]) {
                aEnd--;
                bEnd--;
            }
            if (a == aEnd || b == bEnd) {
                Arrays.fill(leftAlone, a, aEnd, true);
                Arrays.fill(rightAlone, b, bEnd, true);
                continue;
            }
            int[][] anchors = anchors(a, aEnd, b, bEnd);
            if (anchors == null) {
                shortest(a, aEnd, b, bEnd);
                continue;
            }
            for (int i = 0; i < anchors[0].length; i++) {
                int nextA = anchors[0][i];
                int nextB = anchors[1][i];
                if (a < nextA || b < nextB) {
                    open.push(new Part(a, nextA, b, nextB));
                }
                a = nextA + 1;
                b = nextB + 1;
            }
            if (a < aEnd || b < bEnd) {
                open.push(new Part(a, aEnd, b, bEnd));
            }
        }
    }

    /** The longest row of lines that are there once on both sides, or null. */
    private int[][] anchors(int a, int aEnd, int b, int bEnd) {
        for (int i = a; i < aEnd; i++) {
            leftCount[left[i]]++;
        }
        for (int i = b; i < bEnd; i++) {
            rightCount[right[i]]++;
            rightPlace[right[i]] = i;
        }
        int[] fromA = new int[aEnd - a];
        int[] fromB = new int[aEnd - a];
        int count = 0;
        for (int i = a; i < aEnd; i++) {
            if (leftCount[left[i]] == 1 && rightCount[left[i]] == 1) {
                fromA[count] = i;
                fromB[count++] = rightPlace[left[i]];
            }
        }
        for (int i = a; i < aEnd; i++) {
            leftCount[left[i]] = 0;
        }
        for (int i = b; i < bEnd; i++) {
            rightCount[right[i]] = 0;
        }
        if (count == 0) {
            return null;
        }
        // Longest increasing row of the places on the right.
        int[] tails = new int[count];
        int[] before = new int[count];
        int length = 0;
        for (int i = 0; i < count; i++) {
            int low = 0;
            int high = length;
            while (low < high) {
                int middle = (low + high) >>> 1;
                if (fromB[tails[middle]] < fromB[i]) {
                    low = middle + 1;
                } else {
                    high = middle;
                }
            }
            before[i] = low == 0 ? -1 : tails[low - 1];
            tails[low] = i;
            length = Math.max(length, low + 1);
        }
        int[][] row = new int[2][length];
        for (int i = length - 1, at = tails[length - 1]; i >= 0; i--, at = before[at]) {
            row[0][i] = fromA[at];
            row[1][i] = fromB[at];
        }
        return row;
    }

    /** Myers' way: marks the lines that have no partner. */
    private void shortest(int a, int aEnd, int b, int bEnd) {
        // Where very much differs, a good way has to do: else it would take for ever.
        for (int round = 0; a < aEnd || b < bEnd; round++) {
            int[] reached = some(a, aEnd, b, bEnd, round == 0 ? MOST_STEPS : round < 1000 ? 1000 : 200);
            a += reached[0];
            b += reached[1];
        }
    }

    /** Goes at most {@code limit} steps and returns how far it got. */
    private int[] some(int a, int aEnd, int b, int bEnd, int limit) {
        int n = aEnd - a;
        int m = bEnd - b;
        int most = (int) Math.min((long) n + m, limit);
        int[] far = new int[2 * most + 3];
        int zero = most + 1;
        List<int[]> steps = new ArrayList<>();
        for (int d = 0; d <= most; d++) {
            cancel.check();
            for (int k = -d; k <= d; k += 2) {
                int x = k == -d || k != d && far[zero + k - 1] < far[zero + k + 1]
                        ? far[zero + k + 1]
                        : far[zero + k - 1] + 1;
                int y = x - k;
                while (x < n && y < m && left[a + x] == right[b + y]) {
                    x++;
                    y++;
                }
                far[zero + k] = x;
                if (x >= n && y >= m) {
                    back(steps, a, b, n, m, d);
                    return new int[] {n, m};
                }
            }
            steps.add(Arrays.copyOfRange(far, zero - d, zero + d + 1));
        }
        int bestX = 0;
        int bestY = 0;
        for (int k = -most; k <= most; k += 2) {
            int x = far[zero + k];
            int y = x - k;
            if (x <= n && y <= m && (long) x + y > (long) bestX + bestY) {
                bestX = x;
                bestY = y;
            }
        }
        back(steps, a, b, bestX, bestY, most);
        return new int[] {bestX, bestY};
    }

    private void back(List<int[]> steps, int a, int b, int n, int m, int d) {
        int x = n;
        int y = m;
        for (; d > 0; d--) {
            int[] far = steps.get(d - 1); // for k from -(d - 1) to d - 1
            int k = x - y;
            int down = k + 1 <= d - 1 ? far[k + 1 + d - 1] : -1;
            int over = k - 1 >= -(d - 1) ? far[k - 1 + d - 1] : -1;
            boolean added = k == -d || k != d && over < down;
            int fromX = added ? down : over;
            int fromY = fromX - (added ? k + 1 : k - 1);
            if (added) {
                rightAlone[b + fromY] = true;
            } else {
                leftAlone[a + fromX] = true;
            }
            x = fromX;
            y = fromY;
        }
    }

    /** So many pairs of lines are compared at most within one change. */
    private static final int MOST_PAIRS = 40_000;

    /**
     * Which lines of a change stand opposite each other: for each row the line on the left and the
     * one on the right, -1 where there is none. Lines that are much alike come together, the others
     * as they follow. Null if simply the first stands by the first, the second by the second.
     */
    public static int[][] rows(Snapshot left, Snapshot right, Change change, Cancel cancel) {
        int n = change.leftTo - change.leftFrom;
        int m = change.rightTo - change.rightFrom;
        if (n == 0 || m == 0 || n == 1 && m == 1 || (long) n * m > MOST_PAIRS) {
            return null;
        }
        int[][] a = new int[n][];
        int[][] b = new int[m][];
        for (int i = 0; i < n; i++) {
            a[i] = bag(left, change.leftFrom + i);
        }
        for (int i = 0; i < m; i++) {
            b[i] = bag(right, change.rightFrom + i);
        }
        double[][] best = new double[n + 1][m + 1];
        for (int i = n - 1; i >= 0; i--) {
            cancel.check();
            for (int j = m - 1; j >= 0; j--) {
                double alike = alike(a[i], b[j]);
                best[i][j] = Math.max(best[i + 1][j], best[i][j + 1]);
                if (alike >= 0.5) {
                    // Of two ways as good, the one that keeps the lines at the same height.
                    best[i][j] = Math.max(best[i][j], alike + best[i + 1][j + 1]);
                }
            }
        }
        List<int[]> rows = new ArrayList<>();
        int i = 0;
        int j = 0;
        int fromI = 0;
        int fromJ = 0;
        while (i < n && j < m) {
            double alike = alike(a[i], b[j]);
            if (alike >= 0.5 && best[i][j] == alike + best[i + 1][j + 1]) {
                opposite(rows, change, fromI, i, fromJ, j);
                rows.add(new int[] {change.leftFrom + i++, change.rightFrom + j++});
                fromI = i;
                fromJ = j;
            } else if (best[i][j] == best[i + 1][j]) {
                i++;
            } else {
                j++;
            }
        }
        opposite(rows, change, fromI, n, fromJ, m);
        return rows.toArray(int[][]::new);
    }

    private static void opposite(
            List<int[]> rows, Change change, int i, int iEnd, int j, int jEnd) {
        while (i < iEnd || j < jEnd) {
            rows.add(new int[] {
                i < iEnd ? change.leftFrom + i : -1, j < jEnd ? change.rightFrom + j : -1
            });
            i++;
            j++;
        }
    }

    /** A line's words as numbers in their order by size, to see what two lines have in common. */
    private static int[] bag(Snapshot text, int index) {
        long line = text.lines()[index];
        if (text.store().end(line) - Store.start(line) > 2000) {
            return new int[0];
        }
        String all = text.line(index);
        return words(all).stream()
                .filter(word -> !Character.isWhitespace(all.charAt(word.from)))
                .mapToInt(word -> all.substring(word.from, word.to).hashCode())
                .sorted()
                .toArray();
    }

    /** From 0, nothing in common, to 1. */
    private static double alike(int[] a, int[] b) {
        int common = 0;
        for (int i = 0, j = 0; i < a.length && j < b.length; ) {
            if (a[i] == b[j]) {
                common++;
                i++;
                j++;
            } else if (a[i] < b[j]) {
                i++;
            } else {
                j++;
            }
        }
        return a.length + b.length == 0 ? 0 : 2.0 * common / (a.length + b.length);
    }

    /** Compares two lines word by word. */
    public static Inline inline(
            String left, String right, boolean ignoreSpace, boolean ignoreCase) {
        if (left.length() > 5000 || right.length() > 5000) {
            return new Inline(
                    List.of(new Span(0, left.length())), List.of(new Span(0, right.length())));
        }
        var kinds = new java.util.HashMap<String, Integer>();
        List<Span> leftWords = words(left, ignoreSpace);
        List<Span> rightWords = words(right, ignoreSpace);
        int[] a = numbers(left, leftWords, kinds, ignoreCase);
        int[] b = numbers(right, rightWords, kinds, ignoreCase);
        List<Span> leftOut = new ArrayList<>();
        List<Span> rightOut = new ArrayList<>();
        for (Change change : of(a, b, kinds.size(), new Cancel())) {
            if (change.leftTo > change.leftFrom) {
                leftOut.add(new Span(
                        leftWords.get(change.leftFrom).from, leftWords.get(change.leftTo - 1).to));
            }
            if (change.rightTo > change.rightFrom) {
                rightOut.add(new Span(
                        rightWords.get(change.rightFrom).from,
                        rightWords.get(change.rightTo - 1).to));
            }
        }
        return new Inline(leftOut, rightOut);
    }

    private static int[] numbers(
            String line, List<Span> words, java.util.Map<String, Integer> kinds,
            boolean ignoreCase) {
        int[] out = new int[words.size()];
        for (int i = 0; i < out.length; i++) {
            String word = line.substring(words.get(i).from, words.get(i).to);
            word = ignoreCase ? word.toLowerCase(java.util.Locale.ROOT) : word;
            Integer known = kinds.putIfAbsent(word, kinds.size());
            out[i] = known == null ? kinds.size() - 1 : known;
        }
        return out;
    }

    private static List<Span> words(String line, boolean ignoreSpace) {
        List<Span> all = words(line);
        return ignoreSpace
                ? all.stream()
                        .filter(word -> !Character.isWhitespace(line.charAt(word.from))
                                && line.charAt(word.from) != '\u00a0')
                        .toList()
                : all;
    }

    private static List<Span> words(String line) {
        List<Span> out = new ArrayList<>();
        for (int i = 0; i < line.length(); ) {
            int from = i++;
            if (Character.isLetterOrDigit(line.charAt(from)) || line.charAt(from) == '_') {
                while (i < line.length()
                        && (Character.isLetterOrDigit(line.charAt(i)) || line.charAt(i) == '_')) {
                    i++;
                }
            } else if (Character.isHighSurrogate(line.charAt(from)) && i < line.length()) {
                i++;
            }
            out.add(new Span(from, i));
        }
        return out;
    }
}
