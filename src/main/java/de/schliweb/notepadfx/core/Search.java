package de.schliweb.notepadfx.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.regex.Matcher;

/**
 * Searches and replaces in a {@link Snapshot}. If no match can go over a line's end, the text is
 * taken in blocks of whole lines, many at once and none kept; otherwise in one piece.
 */
public final class Search {

    /** A match, from a line and column to before another. Lines and columns count from 0. */
    public record Hit(int line, int column, int endLine, int endColumn) {
        public boolean isEmpty() {
            return line == endLine && column == endColumn;
        }
    }

    /** The first hits and the number of all. */
    public record Found(long count, List<Hit> hits) {}

    /**
     * The text after replacing, or the same one if {@code count} is 0, and where the range that was
     * worked on is in it.
     */
    public record Replaced(long count, Snapshot text, Hit range) {}

    /** What replacing would do with one match, with what its groups hold. */
    public record Preview(String match, String replacement, List<String> groups) {}

    private static final int BLOCK = 4 << 20;

    private static final ThreadPoolExecutor POOL = pool();

    private static ThreadPoolExecutor pool() {
        int threads = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
        ThreadPoolExecutor made =
                new ThreadPoolExecutor(
                        threads, threads, 10, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
                        run -> {
                            // With as much room for expressions that call themselves as the thread has
                            // that searches in small texts.
                            Thread thread = new Thread(null, run, "search", 64 << 20);
                            thread.setDaemon(true);
                            return thread;
                        });
        made.allowCoreThreadTimeOut(true);
        return made;
    }

    private final Snapshot text;
    private final Query.Ready query;
    private final Cancel cancel;

    public Search(Snapshot text, Query.Ready query, Cancel cancel) {
        this.text = text;
        this.query = query;
        this.cancel = cancel;
    }

    /** All of {@code text}. */
    public static Hit all(Snapshot text) {
        return new Hit(0, 0, text.size() - 1, text.line(text.size() - 1).length());
    }

    /** Some lines of the text as one string. */
    private final class Block {
        final int first;
        final int end;
        final String content;
        /** Where each line starts; made when first asked for. */
        private int[] starts;

        Block(int first, int end) {
            cancel.check();
            this.first = first;
            this.end = end;
            // With the last line's end, or ^ would miss an empty last line.
            content = text.text(first, end) + (end < text.size() ? "\n" : "");
        }

        int offset(int line, int column) {
            if (line < first) {
                return 0;
            }
            if (line >= end) {
                return content.length();
            }
            return Math.min(content.length(), starts()[line - first] + column);
        }

        private int[] starts() {
            if (starts == null) {
                starts = new int[end - first];
                int at = 0;
                for (int i = 1; i < starts.length; i++) {
                    at = content.indexOf('\n', at) + 1;
                    starts[i] = at;
                }
            }
            return starts;
        }

        Hit hit(Matcher match) {
            return hit(match.start(), match.end());
        }

        Hit hit(int from, int to) {
            int line = line(from);
            int last = to == from ? line : line(to);
            return new Hit(
                    first + line, from - starts()[line], first + last, to - starts()[last]);
        }

        private int line(int offset) {
            int at = Arrays.binarySearch(starts(), offset);
            return at >= 0 ? at : -at - 2;
        }

        Matcher matcher(Hit range) {
            CharSequence watched = query.regex() ? new Watched(content, cancel) : content;
            Matcher matcher = query.pattern().matcher(watched);
            matcher.useTransparentBounds(true).useAnchoringBounds(false);
            return matcher.region(
                    offset(range.line, range.column), offset(range.endLine, range.endColumn));
        }

        /** Where an empty match no longer counts, as {@code range} only touches that line; or -1. */
        int touched(Hit range) {
            return range.endColumn == 0
                            && range.endLine > range.line
                            && range.endLine >= first
                            && range.endLine < end
                            && !(range.endLine == text.size() - 1
                                    && offset(range.endLine, 0) == content.length())
                    ? offset(range.endLine, 0)
                    : -1;
        }

        /** Whether the empty last line of the text was looked at already, see {@link #atEnd}. */
        private boolean endTried;

        /** Where the match found last starts, or -1. */
        private int lastFrom = -1;

        /** Goes to the next match that counts. */
        boolean find(Matcher match, int touched) {
            while (match.find()) {
                int from = match.start();
                if (end < text.size() && from == content.length()) {
                    return false; // at the very end it belongs to the next block
                }
                if (from == touched && match.end() == from) {
                    return false;
                }
                // Java also looks between the two halves of a character such as an emoji.
                if (from == 0
                        || from == content.length()
                        || !Character.isLowSurrogate(content.charAt(from))
                        || !Character.isHighSurrogate(content.charAt(from - 1))) {
                    lastFrom = from;
                    return true;
                }
            }
            return atEnd(match, touched);
        }

        /**
         * Java's ^ never matches at the very end of a text, also after a line end, so an empty last
         * line, as most files have after their last line end, would be no line for ^ and ^$. There
         * it is tried once more, with a line end put after it that only this one place sees.
         */
        private boolean atEnd(Matcher match, int touched) {
            int at = content.length();
            if (endTried || end < text.size() || !text.line(end - 1).isEmpty()
                    || match.regionEnd() != at || match.regionStart() > at || touched == at
                    || lastFrom == at) {
                return false;
            }
            endTried = true;
            match.reset(content + "\n").region(at, at);
            if (match.find() && match.start() == at) {
                lastFrom = at;
                return true;
            }
            return false;
        }
    }

    /** Lets a regular expression that would go on for hours be stopped. */
    private static final class Watched implements CharSequence {
        private final String text;
        private final Cancel cancel;
        private int reads;

        Watched(String text, Cancel cancel) {
            this.text = text;
            this.cancel = cancel;
        }

        @Override
        public char charAt(int index) {
            if ((++reads & 0xFFFF) == 0) {
                cancel.check();
            }
            return text.charAt(index);
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public CharSequence subSequence(int start, int end) {
            return text.substring(start, end);
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** Where the blocks for {@code range} start, and where the last one ends. */
    private int[] blocks(Hit range) {
        int end = range.endLine + 1;
        if (query.spans()) {
            return new int[] {0, text.size()};
        }
        List<Integer> starts = new ArrayList<>();
        int at = range.line;
        while (at < end) {
            starts.add(at);
            at = TextFile.blockEnd(text, at, end, BLOCK);
        }
        starts.add(end);
        return starts.stream().mapToInt(i -> i).toArray();
    }

    private <T> List<T> each(int[] blocks, IntFunction<T> work, TextFile.Progress progress) {
        var done = new java.util.concurrent.atomic.AtomicInteger();
        int count = blocks.length - 1;
        IntFunction<T> one =
                i -> {
                    cancel.check();
                    T result = work.apply(i);
                    progress.at((double) done.incrementAndGet() / count);
                    return result;
                };
        if (count == 1) {
            return List.of(one.apply(0));
        }
        var failed = new java.util.concurrent.atomic.AtomicBoolean();
        List<Future<T>> parts = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int number = i;
            parts.add(
                    POOL.submit(
                            () -> {
                                if (failed.get()) {
                                    throw new CancellationException();
                                }
                                try {
                                    return one.apply(number);
                                } catch (RuntimeException | Error e) {
                                    failed.set(true);
                                    throw e;
                                }
                            }));
        }
        List<T> results = new ArrayList<>(count);
        Throwable problem = null;
        for (Future<T> part : parts) { // all of them, so that nothing goes on behind one's back
            try {
                results.add(part.get());
            } catch (InterruptedException e) {
                failed.set(true);
                cancel.cancel();
                problem = new CancellationException();
            } catch (ExecutionException e) {
                if (problem == null || problem instanceof CancellationException) {
                    problem = e.getCause();
                }
            }
        }
        if (problem == null) {
            return results;
        }
        cancel.check();
        switch (problem) {
            case RuntimeException e -> throw e;
            case Error e -> throw e;
            default -> throw new IllegalStateException(problem);
        }
    }

    /** Counts the matches in {@code range} and notes the first {@code limit}. */
    public Found find(Hit range, int limit, TextFile.Progress progress) {
        int[] blocks = blocks(range);
        List<Found> parts =
                each(
                        blocks,
                        i -> {
                            Block block = new Block(blocks[i], blocks[i + 1]);
                            Matcher match = block.matcher(range);
                            int touched = block.touched(range);
                            long count = 0;
                            List<Hit> hits = new ArrayList<>();
                            while (block.find(match, touched)) {
                                if (hits.size() < limit) {
                                    hits.add(block.hit(match));
                                }
                                if ((++count & 0xFFFF) == 0) {
                                    cancel.check();
                                }
                            }
                            return new Found(count, hits);
                        },
                        progress);
        long count = 0;
        List<Hit> hits = new ArrayList<>();
        for (Found part : parts) {
            count += part.count;
            hits.addAll(part.hits.subList(0, Math.min(part.hits.size(), limit - hits.size())));
        }
        return new Found(count, hits);
    }

    /** How many matches in {@code range} start before {@code hit}. */
    public long before(Hit hit, Hit range) {
        int[] blocks = blocks(new Hit(range.line, range.column, hit.line, 0));
        return each(
                        blocks,
                        i -> {
                            Block block = new Block(blocks[i], blocks[i + 1]);
                            Matcher match = block.matcher(range);
                            int touched = block.touched(range);
                            int end = block.offset(hit.line, hit.column);
                            long count = 0;
                            while (block.find(match, touched) && match.start() < end) {
                                count++;
                            }
                            return count;
                        },
                        share -> {})
                .stream()
                .mapToLong(i -> i)
                .sum();
    }

    /** The same in all of the text. */
    public Hit next(int line, int column, boolean after) {
        return next(all(text), line, column, after);
    }

    /**
     * The first match within {@code range} that starts at or after a place, or null. {@code after}
     * skips an empty match right there, to get on from the one found before.
     */
    public Hit next(Hit range, int line, int column, boolean after) {
        if (line < range.line || line == range.line && column < range.column) {
            return next(range, range.line, range.column, false);
        }
        int bytes = 64 << 10;
        int last = range.endLine + 1;
        for (int from = query.spans() ? 0 : line, to; from < last; from = to) {
            to = query.spans() ? text.size() : TextFile.blockEnd(text, from, last, bytes);
            Block block = new Block(from, to);
            int end = block.offset(range.endLine, range.endColumn);
            if (block.offset(line, column) > end) {
                return null;
            }
            Matcher match = block.matcher(new Hit(line, column, range.endLine, range.endColumn));
            int touched = block.touched(range);
            while (block.find(match, touched)) {
                Hit hit = block.hit(match);
                if (!(after && hit.isEmpty() && hit.line == line && hit.column == column)) {
                    return hit;
                }
            }
            bytes = Math.min(BLOCK, bytes * 4);
        }
        return null;
    }

    /** The same in all of the text. */
    public Hit previous(int line, int column, boolean before) {
        return previous(all(text), line, column, before);
    }

    /**
     * The last match within {@code range} that ends at or before a place, or null. {@code before}
     * skips an empty one right there.
     */
    public Hit previous(Hit range, int line, int column, boolean before) {
        int bytes = 64 << 10;
        int start = Math.min(line, range.endLine) + 1;
        for (int to = query.spans() ? text.size() : start, from; to > range.line; to = from) {
            from = query.spans() ? 0 : Math.max(range.line, blockStart(to, bytes));
            Block block = new Block(from, to);
            Matcher match = block.matcher(range);
            int touched = block.touched(range);
            int end = block.offset(line, column);
            boolean here = line < to;
            int lastFrom = -1;
            int lastTo = -1;
            while (block.find(match, touched) && match.end() <= end) {
                if (before && here && match.start() == end) {
                    break;
                }
                lastFrom = match.start();
                lastTo = match.end();
            }
            if (lastFrom >= 0) {
                return block.hit(lastFrom, lastTo);
            }
            if (from == 0) {
                return null;
            }
            bytes = Math.min(BLOCK, bytes * 4);
        }
        return null;
    }

    private int blockStart(int end, int bytes) {
        long sum = 0;
        int from = end;
        do {
            long line = text.lines()[--from];
            sum += text.store().end(line) - Store.start(line) + 1;
        } while (from > 0 && sum < bytes);
        return from;
    }

    /** What replacing the match at {@code hit} gives, or null if there is none exactly there. */
    public Preview preview(Hit hit) {
        return preview(hit, all(text));
    }

    /** The same, if matches must lie within {@code range}. */
    public Preview preview(Hit hit, Hit range) {
        if (compare(hit.line, hit.column, range.line, range.column) < 0
                || compare(hit.endLine, hit.endColumn, range.endLine, range.endColumn) > 0) {
            return null;
        }
        Block block = query.spans()
                ? new Block(0, text.size())
                : new Block(hit.line, hit.endLine + 1);
        Matcher match =
                block.matcher(new Hit(hit.line, hit.column, range.endLine, range.endColumn));
        if (!match.lookingAt() || !block.hit(match).equals(hit)) {
            // lookingAt takes the first way that fits from here, as find does
            return null;
        }
        StringBuilder out = new StringBuilder();
        if (query.replacement() != null) {
            query.replacement().appendTo(out, match);
        }
        List<String> groups = new ArrayList<>();
        for (int i = 1; i <= match.groupCount(); i++) {
            groups.add(match.group(i));
        }
        return new Preview(match.group(), out.toString(), groups);
    }

    private static int compare(int line, int column, int otherLine, int otherColumn) {
        return line != otherLine ? Integer.compare(line, otherLine) : Integer.compare(column, otherColumn);
    }

    /** Replaces every match in {@code range}. */
    public Replaced replace(Hit range, TextFile.Progress progress) {
        record Part(long count, long[] lines) {}
        int[] blocks = blocks(range);
        List<Part> parts =
                each(
                        blocks,
                        i -> {
                            Block block = new Block(blocks[i], blocks[i + 1]);
                            Matcher match = block.matcher(range);
                            int touched = block.touched(range);
                            StringBuilder out = null;
                            int kept = 0;
                            long count = 0;
                            while (block.find(match, touched)) {
                                if (out == null) {
                                    out = new StringBuilder(block.content.length() + 64);
                                }
                                out.append(block.content, kept, match.start());
                                query.replacement().appendTo(out, match);
                                kept = match.end();
                                if ((++count & 0xFFFF) == 0) {
                                    cancel.check();
                                }
                            }
                            if (count == 0) {
                                return new Part(0, null);
                            }
                            int end = block.content.length() - (block.end < text.size() ? 1 : 0);
                            out.append(block.content, kept, end);
                            Store.Writer writer = text.store().new Writer();
                            Snapshot.split(out.toString(), writer);
                            return new Part(count, writer.finish());
                        },
                        progress);
        long count = 0;
        for (Part part : parts) {
            count += part.count;
        }
        if (count == 0) {
            return new Replaced(0, text, range);
        }
        References lines = new References(text.size());
        lines.addAll(text.lines(), 0, blocks[0]);
        for (int i = 0; i < parts.size(); i++) {
            Part part = parts.get(i);
            if (part.count == 0) {
                lines.addAll(text.lines(), blocks[i], blocks[i + 1]);
            } else {
                lines.addAll(part.lines, 0, part.lines.length);
            }
        }
        lines.addAll(text.lines(), blocks[blocks.length - 1], text.size());
        Snapshot after = new Snapshot(text.store(), lines.toArray());
        // What comes after the range stayed as it was.
        int last = range.endLine + after.size() - text.size();
        int rest = text.line(range.endLine).length() - range.endColumn;
        Hit now = new Hit(range.line, range.column, last, after.line(last).length() - rest);
        return new Replaced(count, after, now);
    }
}
