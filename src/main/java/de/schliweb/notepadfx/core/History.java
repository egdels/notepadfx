package de.schliweb.notepadfx.core;

import java.util.ArrayDeque;

/**
 * What was changed, for undo and redo. Letters typed one after another are one step, up to the next
 * word; a change of many lines keeps only references to them.
 */
public final class History {

    /** Beyond so many characters the oldest steps go, but never the last few. */
    private final long most;

    private static final int FEW = 5;

    /** A change from one state to the next. */
    public sealed interface Step {}

    /** At a place, {@code removed} went and {@code added} came. */
    public record Typed(int line, int column, String removed, String added) implements Step {}

    /** From {@code line} on, the lines {@code before} became {@code after}. */
    public record Lines(int line, long[] before, long[] after) implements Step {}

    private record Entry(Step step, long before, long after) {}

    private final ArrayDeque<Entry> undo = new ArrayDeque<>();
    private final ArrayDeque<Entry> redo = new ArrayDeque<>();
    private long size;
    private long state;
    private long lastState;
    private long saved;
    private boolean open;

    public History() {
        this(Math.max(200_000_000, Runtime.getRuntime().maxMemory() / 8));
    }

    History(long most) {
        this.most = most;
    }

    private static long size(Step step) {
        return switch (step) {
            case Typed typed -> typed.removed.length() + typed.added.length() + 40L;
            case Lines lines -> (lines.before.length + lines.after.length) * 8L;
        };
    }

    public void add(Step step) {
        redo.clear();
        Entry last = undo.peekLast();
        Typed joined =
                open && last != null && state != saved
                                && last.step instanceof Typed one
                                && step instanceof Typed two
                        ? join(one, two)
                        : null;
        long before = state;
        state = ++lastState;
        if (joined != null) {
            undo.removeLast();
            size += size(joined) - size(last.step);
            undo.addLast(new Entry(joined, last.before, state));
        } else {
            undo.addLast(new Entry(step, before, state));
            size += size(step);
        }
        while (size > most && undo.size() > FEW) {
            size -= size(undo.removeFirst().step);
        }
        open = true;
    }

    /** Drops the older half of the steps, to give back the lines they hold. */
    boolean forget() {
        int drop = Math.min((undo.size() + 1) / 2, undo.size() - 1);
        for (int i = 0; i < drop; i++) {
            size -= size(undo.removeFirst().step);
        }
        return drop > 0;
    }

    /** Shows every reference to a line that undo or redo may bring back. */
    void references(java.util.function.Consumer<long[]> to) {
        for (var steps : java.util.List.of(undo, redo)) {
            for (Entry entry : steps) {
                if (entry.step instanceof Lines lines) {
                    to.accept(lines.before);
                    to.accept(lines.after);
                }
            }
        }
    }

    private static Typed join(Typed one, Typed two) {
        if (one.line != two.line || has(one) || has(two)) {
            return null;
        }
        if (two.removed.isEmpty() && one.removed.isEmpty()) {
            boolean adjacent = two.column == one.column + one.added.length();
            boolean newWord =
                    !one.added.isEmpty()
                            && Character.isWhitespace(one.added.charAt(one.added.length() - 1))
                            && !Character.isWhitespace(two.added.charAt(0));
            return adjacent && !newWord && two.added.length() <= 2
                    ? new Typed(one.line, one.column, "", one.added + two.added)
                    : null;
        }
        if (two.added.isEmpty() && one.added.isEmpty() && two.removed.length() <= 2) {
            if (two.column + two.removed.length() == one.column) { // backspace
                return new Typed(one.line, two.column, two.removed + one.removed, "");
            }
            if (two.column == one.column) { // delete
                return new Typed(one.line, one.column, one.removed + two.removed, "");
            }
        }
        return null;
    }

    private static boolean has(Typed step) {
        return step.added.indexOf('\n') >= 0 || step.removed.indexOf('\n') >= 0;
    }

    /** The next letter starts a step of its own. */
    public void close() {
        open = false;
    }

    public boolean canUndo() {
        return !undo.isEmpty();
    }

    public boolean canRedo() {
        return !redo.isEmpty();
    }

    /** The step to take back, or null. */
    public Step undo() {
        Entry entry = undo.pollLast();
        if (entry == null) {
            return null;
        }
        size -= size(entry.step);
        redo.addLast(entry);
        state = entry.before;
        open = false;
        return entry.step;
    }

    /** The step to do again, or null. */
    public Step redo() {
        Entry entry = redo.pollLast();
        if (entry == null) {
            return null;
        }
        size += size(entry.step);
        undo.addLast(entry);
        state = entry.after;
        open = false;
        return entry.step;
    }

    /** A number for the text as it is now; the same again after undo. */
    public long state() {
        return state;
    }

    /** The file holds the text as it was at {@code state}. */
    public void saved(long state) {
        saved = state;
        open = false;
    }

    public void saved() {
        saved(state);
    }

    /** The text is not as in any file, whatever is undone. */
    public void neverSaved() {
        saved = -1;
    }

    public boolean isSaved() {
        return state == saved;
    }

    public void clear() {
        undo.clear();
        redo.clear();
        size = 0;
        state = ++lastState;
        open = false;
    }
}
