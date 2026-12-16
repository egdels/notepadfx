package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.Encoding;
import de.schliweb.notepadfx.core.Eol;
import de.schliweb.notepadfx.core.History;
import de.schliweb.notepadfx.core.Language;
import de.schliweb.notepadfx.core.Lines;
import de.schliweb.notepadfx.core.Search.Hit;
import de.schliweb.notepadfx.core.Snapshot;
import de.schliweb.notepadfx.core.Store;
import de.schliweb.notepadfx.core.Tail;
import de.schliweb.notepadfx.core.TextFile;
import java.nio.file.Path;
import java.util.Arrays;
import jfx.incubator.scene.control.richtext.TextPos;
import jfx.incubator.scene.control.richtext.model.CodeTextModel;

/** A text being edited, the file it belongs to and its undo steps. Only for JavaFX's thread. */
final class Document {

    private final Buffer buffer;
    final Model model;
    final Painter painter;
    private final History history = new History();

    /** The file, or null for a new text. */
    Path file;

    /** What it is called without a file. */
    String name;

    Encoding encoding;
    Eol eol;
    private Encoding savedEncoding;
    private Eol savedEol;

    /** The file as it was when read or written, to notice others writing to it. */
    Disk.Stamp stamp = Disk.Stamp.NONE;

    /** How the file was when the person was last told that others had written to it. */
    Disk.Stamp seen;

    /** Whether every byte of the file fitted its encoding. If not, saving would change the file. */
    boolean exact;

    /** Whether the lines of the file end differently. */
    boolean mixed;

    /** The encoding chosen with "Read again as", to read the file in when it is read anew; or null. */
    Encoding chosen;

    /** The part of the text to search in, or null. It moves along with changes. */
    Hit scope;

    private Language language;

    /** It is being worked on in the background and must stay as it is. */
    boolean busy;

    /** Counts every change of the text. */
    private long version;

    private Snapshot snapshot;
    private long snapshotVersion = -1;

    /** Called after every change of the text or its state. */
    Runnable changed = () -> {};

    /** Called after whole lines were exchanged: the text area is lost then. */
    Runnable exchanged = () -> {};

    /** Ends what is being put together by an input method, before anything else happens. */
    Runnable settle = () -> {};

    /** The text's and the app's way of undoing, so that both do not note the same. */
    private boolean noting = true;

    Document(TextFile text, Language language) {
        buffer = new Buffer(new Lines(text.text()));
        model = new Model(buffer);
        painter = new Painter(this);
        encoding = text.encoding();
        eol = text.eol();
        savedEncoding = encoding;
        savedEol = eol;
        exact = text.exact();
        mixed = text.mixed();
        history.saved();
        setLanguage(language);
        model.setDecorator(painter);
    }

    static Document empty(String name) {
        Document document =
                new Document(
                        new TextFile(
                                Snapshot.of(""), Encoding.UTF8, Eol.ofSystem(), false, true, false),
                        Language.PLAIN);
        document.name = name;
        return document;
    }

    /** Takes part in every change the text area makes. */
    final class Model extends CodeTextModel {
        Model(Content content) {
            super(content);
        }

        @Override
        public void fireChangeEvent(
                TextPos start, TextPos end, int charsTop, int linesAdded, int charsBottom) {
            clearUndoRedo(); // ours knows words and huge changes
            version++;
            scope = scope == null ? null : moved(scope, start, end, charsTop, linesAdded, charsBottom);
            String removed = buffer.takeRemoved();
            long[] removedLines = buffer.takeRemovedLines();
            if (noting) {
                int lastLine = start.index() + linesAdded;
                if (removed == null) {
                    history.add(
                            new History.Lines(
                                    start.index(), removedLines,
                                    buffer.lines.references(start.index(), lastLine + 1)));
                } else {
                    int lastColumn = linesAdded == 0 ? start.offset() + charsTop : charsBottom;
                    String added =
                            buffer.text(start.index(), start.offset(), lastLine, lastColumn);
                    if (!removed.isEmpty() || !added.isEmpty()) {
                        history.add(
                                new History.Typed(
                                        start.index(), start.offset(), removed, added));
                    }
                }
            }
            super.fireChangeEvent(start, end, charsTop, linesAdded, charsBottom);
            changed.run();
        }
    }

    /** Where {@code range} is after a change. */
    private static Hit moved(
            Hit range, TextPos start, TextPos end, int charsTop, int linesAdded, int charsBottom) {
        int line = start.index() + linesAdded;
        int column = linesAdded == 0 ? start.offset() + charsTop : charsBottom;
        TextPos from = at(range.line(), range.column());
        TextPos to = at(range.endLine(), range.endColumn());
        if (from.compareTo(end) >= 0 && from.compareTo(start) > 0) {
            from = moved(from, end, line, column);
        } else if (from.compareTo(start) > 0) {
            from = start;
        }
        if (to.compareTo(end) >= 0) {
            to = moved(to, end, line, column);
        } else if (to.compareTo(start) > 0) {
            to = at(line, column);
        }
        return new Hit(from.index(), from.offset(), to.index(), to.offset());
    }

    private static TextPos moved(TextPos place, TextPos end, int line, int column) {
        return place.index() == end.index()
                ? at(line, column + place.offset() - end.offset())
                : at(place.index() - end.index() + line, place.offset());
    }

    int size() {
        return buffer.size();
    }

    String line(int index) {
        return buffer.getText(index);
    }

    Store store() {
        return buffer.lines.store();
    }

    long version() {
        return version;
    }

    /** The text as it is now, for work in the background. */
    Snapshot snapshot() {
        settle.run();
        return asShown();
    }

    /** The same, with what an input method is still putting together. */
    Snapshot asShown() {
        if (snapshotVersion != version) {
            if (!busy) { // else lines are being made for this store
                buffer.lines.trim(history);
            }
            snapshot = buffer.lines.snapshot();
            snapshotVersion = version;
        }
        return snapshot;
    }

    static TextPos at(int line, int column) {
        return TextPos.ofLeading(line, column);
    }

    String text(Hit range) {
        if (range.endLine() - range.line() > Buffer.MANY) {
            Snapshot all = snapshot();
            String middle = all.text(range.line(), range.endLine() + 1);
            int cut = all.line(range.endLine()).length() - range.endColumn();
            return middle.substring(range.column(), middle.length() - cut);
        }
        return buffer.text(range.line(), range.column(), range.endLine(), range.endColumn());
    }

    /** Puts {@code text} in place of {@code range} and returns where it ends. */
    TextPos replace(Hit range, String text) {
        settle.run();
        if (range.endLine() - range.line() <= Buffer.MANY && text.length() < 1 << 16
                && !isSlow(range, text)) {
            return model.replace(
                    null, at(range.line(), range.column()), at(range.endLine(), range.endColumn()),
                    text, false);
        }
        String rest = line(range.endLine()).substring(range.endColumn());
        String all = line(range.line()).substring(0, range.column()) + text;
        Store.Writer writer = store().new Writer();
        int start = 0;
        for (int end; (end = all.indexOf('\n', start)) >= 0; start = end + 1) {
            writer.line(all.substring(start, end));
        }
        int column = all.length() - start;
        writer.line(all.substring(start) + rest);
        long[] lines = writer.finish();
        apply(range.line(), range.endLine() + 1, lines);
        return at(range.line() + lines.length - 1, column);
    }

    /** Whether the rest of a very long line would be copied for each of many new lines. */
    private boolean isSlow(Hit range, String text) {
        int ends = text.indexOf('\n') < 0 ? 0 : (int) text.chars().filter(c -> c == '\n').count();
        return ends > 1 && (long) ends * line(range.endLine()).length() > 10_000_000;
    }

    /** Puts {@code after} in place of the lines {@code from} to before {@code to}, as one step. */
    void apply(int from, int to, long[] after) {
        settle.run();
        long[] before = buffer.lines.references(from, to);
        int same = 0;
        int least = Math.min(before.length, after.length);
        while (same < least && before[same] == after[same]) {
            same++;
        }
        int sameEnd = 0;
        while (sameEnd < least - same
                && before[before.length - 1 - sameEnd] == after[after.length - 1 - sameEnd]) {
            sameEnd++;
        }
        if (same == before.length && same == after.length) {
            return;
        }
        before = Arrays.copyOfRange(before, same, before.length - sameEnd);
        after = Arrays.copyOfRange(after, same, after.length - sameEnd);
        int line = from + same;
        if (before.length == 0 || after.length == 0) { // a change has a line on both sides
            int more = line > 0 ? line - 1 : line + before.length;
            long[] extra =
                    more < size()
                            ? buffer.lines.references(more, more + 1)
                            : new long[0]; // all lines go
            if (extra.length == 0) {
                Store.Writer writer = store().new Writer();
                writer.line("");
                after = writer.finish();
            } else if (line > 0) {
                line--;
                before = joined(extra, before);
                after = joined(extra, after);
            } else {
                before = joined(before, extra);
                after = joined(after, extra);
            }
        }
        History.Lines step = new History.Lines(line, before, after);
        put(line, before.length, after);
        history.add(step);
        history.close();
        changed.run();
    }

    private static long[] joined(long[] one, long[] two) {
        long[] all = Arrays.copyOf(one, one.length + two.length);
        System.arraycopy(two, 0, all, one.length, two.length);
        return all;
    }

    /** Exchanges lines without noting it. */
    private void put(int line, int count, long[] after) {
        int lastLength = line(line + count - 1).length();
        buffer.lines.replace(line, line + count, after);
        noting = false;
        try {
            model.fireChangeEvent(
                    at(line, 0), at(line + count - 1, lastLength), line(line).length(),
                    after.length - 1,
                    after.length == 1 ? 0 : line(line + after.length - 1).length());
        } finally {
            noting = true;
        }
        exchanged.run();
    }

    boolean canUndo() {
        return history.canUndo();
    }

    boolean canRedo() {
        return history.canRedo();
    }

    /** Takes back one step and returns what to select then, or null. */
    Hit undo() {
        settle.run();
        return switch (history.undo()) {
            case null -> null;
            case History.Typed step -> put(step, step.added(), step.removed());
            case History.Lines step -> put(step, step.after(), step.before());
        };
    }

    Hit redo() {
        settle.run();
        return switch (history.redo()) {
            case null -> null;
            case History.Typed step -> put(step, step.removed(), step.added());
            case History.Lines step -> put(step, step.before(), step.after());
        };
    }

    private Hit put(History.Typed step, String now, String then) {
        TextPos start = at(step.line(), step.column());
        noting = false;
        TextPos end;
        try {
            end = model.replace(null, start, end(start, now), then, false);
        } finally {
            noting = true;
        }
        changed.run();
        // What comes back is selected if it was more than a few letters, else the caret is enough.
        boolean much = then.indexOf('\n') >= 0;
        return new Hit(
                much ? start.index() : end.index(), much ? start.offset() : end.offset(),
                end.index(), end.offset());
    }

    private static TextPos end(TextPos start, String text) {
        int last = text.lastIndexOf('\n');
        if (last < 0) {
            return at(start.index(), start.offset() + text.length());
        }
        int lines = (int) text.chars().filter(c -> c == '\n').count();
        return at(start.index() + lines, text.length() - last - 1);
    }

    private Hit put(History.Lines step, long[] now, long[] then) {
        put(step.line(), now.length, then);
        changed.run();
        return new Hit(step.line(), 0, step.line(), 0);
    }

    /** The next letter typed is a step of its own. */
    void closeStep() {
        history.close();
    }

    /** Changes the text without a trace in the undo steps, while characters are put together. */
    TextPos compose(TextPos from, TextPos to, String text) {
        noting = false;
        try {
            return model.replace(null, from, to, text, false);
        } finally {
            noting = true;
        }
    }

    long state() {
        return history.state();
    }

    /** The file holds the text as it was at {@code state}, written in this way. */
    void saved(long state, Encoding encoding, Eol eol) {
        history.saved(state);
        savedEncoding = encoding;
        savedEol = eol;
        if (chosen != null && chosen != encoding) {
            chosen = null; // written in another one now, which is found again when read
        }
        exact = true;
        mixed = false;
        changed.run();
    }

    /** How the file is written, whatever it is to be turned into. */
    Encoding savedEncoding() {
        return savedEncoding;
    }

    /** It is not as in its file, whatever is undone: taken over from an earlier run. */
    void neverSaved() {
        history.neverSaved();
        changed.run();
    }

    boolean isSaved() {
        return history.isSaved() && encoding.equals(savedEncoding) && eol == savedEol;
    }

    /** Nothing was ever written into it. */
    boolean isUntouched() {
        return file == null && isSaved() && size() == 1 && line(0).isEmpty();
    }

    void setFormat(Encoding encoding, Eol eol) {
        this.encoding = encoding;
        this.eol = eol;
        changed.run();
    }

    /** Starts over with what was read from the file. */
    void reset(TextFile text) {
        settle.run();
        scope = null;
        noting = false;
        int count = size();
        int lastLength = line(count - 1).length();
        buffer.lines.reset(text.text());
        try {
            model.fireChangeEvent(
                    TextPos.ZERO, at(count - 1, lastLength), line(0).length(), size() - 1,
                    size() == 1 ? 0 : line(size() - 1).length());
        } finally {
            noting = true;
        }
        exchanged.run();
        history.clear();
        encoding = text.encoding();
        eol = text.eol();
        saved(history.state(), encoding, eol);
        exact = text.exact();
        mixed = text.mixed();
        changed.run();
    }

    /**
     * Puts what was added to the file in place of the last line, which may have been unfinished. It
     * is the file's text then; nothing of it can be undone.
     */
    void grow(Tail.Grown grown) {
        settle.run();
        boolean wasExact = exact;
        boolean wasMixed = mixed;
        boolean wasSaved = isSaved();
        boolean hadEnds = size() > 1;
        Store.Writer writer = store().new Writer();
        grown.writeTo(writer);
        put(size() - 1, 1, writer.finish());
        history.clear();
        if (wasSaved) {
            saved(history.state(), encoding, eol);
        } else {
            neverSaved(); // what was changed here is still not in the file
        }
        exact = wasExact && grown.done().exact() && grown.rest().exact();
        mixed = wasMixed
                || grown.done().mixed()
                || grown.ended() && hadEnds && grown.done().eol() != eol;
        if (grown.ended() && !hadEnds) {
            eol = grown.done().eol();
            savedEol = eol;
        }
        changed.run();
    }

    /** Lets go of everything that takes room, when its tab is closed. */
    void release() {
        changed = () -> {};
        exchanged = () -> {};
        settle = () -> {};
        painter.mark(null, java.util.List.of());
        buffer.lines.reset(Snapshot.of(""));
        history.clear();
        version++;
        snapshot = null;
    }

    Language language() {
        return language;
    }

    void setLanguage(Language language) {
        this.language = language;
        painter.setLexer(language.lexer);
        changed.run();
    }

    String title() {
        return file == null ? name : file.getFileName().toString();
    }
}
