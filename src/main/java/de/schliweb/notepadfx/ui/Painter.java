package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.Lexer;
import de.schliweb.notepadfx.core.Search.Hit;
import de.schliweb.notepadfx.core.Snapshot;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javafx.application.Platform;
import jfx.incubator.scene.control.richtext.SyntaxDecorator;
import jfx.incubator.scene.control.richtext.TextPos;
import jfx.incubator.scene.control.richtext.model.CodeTextModel;
import jfx.incubator.scene.control.richtext.model.RichParagraph;

/**
 * Colours the lines that are in sight and marks what was searched for. The state of the lexer
 * before each line is kept. Where it is not known yet, far down in a huge text, colours are guessed
 * from a few lines above until a thread has gone through everything.
 */
final class Painter implements SyntaxDecorator {

    /** Longer lines stay plain: no one reads them, and colours would slow down typing. */
    private static final int LONGEST = 20_000;

    /** So much of a line is shown. All of it is there for searching, changing and saving. */
    static final int SHOWN = 1_000_000;

    /** So many lines are gone through at once. */
    private static final int AHEAD = 5_000;

    private static final int MOST_MARKS = 500;

    /** So many characters are looked at for the marks of all lines in sight together. */
    private static final long MOST_READS = 10_000_000;

    private static final long MOST_OF_LINE = 2_000_000;

    private static final ExecutorService THREAD =
            Executors.newSingleThreadExecutor(
                    run -> {
                        Thread thread = new Thread(run, "colours");
                        thread.setDaemon(true);
                        thread.setPriority(Thread.MIN_PRIORITY);
                        return thread;
                    });

    private final Document document;
    private Lexer lexer;

    /** The state before each line, right for the first {@link #known} lines. */
    private byte[] states = new byte[64];

    private int known = 1;
    private boolean running;

    /** Matches are found line by line while painting, or given if they go over line ends. */
    private Pattern mark;

    private List<Hit> marks = List.of();

    /** The match that is selected, framed so that it stands out among all the others. */
    private Hit current;

    private Pattern word;

    /** An expression that takes too long to be looked for while painting. */
    private Pattern slow;

    /** How much looking for marks may still cost until the next time lines are drawn. */
    private long left;

    private long lastDrawn;

    Painter(Document document) {
        this.document = document;
    }

    void setLexer(Lexer lexer) {
        this.lexer = lexer;
        known = 1;
        repaint();
    }

    /** Marks every match of {@code pattern}, or {@code hits}; null and none to mark nothing. */
    void mark(Pattern pattern, List<Hit> hits) {
        if (mark != pattern || marks != hits && !(marks.isEmpty() && hits.isEmpty())) {
            mark = pattern;
            marks = hits;
            slow = null;
            repaint();
        }
    }

    /** Frames {@code hit} as the match that is selected; null for none. */
    void current(Hit hit) {
        Hit now = hit == null || hit.isEmpty() ? null : hit;
        if (!java.util.Objects.equals(current, now)) {
            current = now;
            repaint();
        }
    }

    Hit current() {
        return current;
    }

    /** Marks where else the selected word is. */
    void markWord(String text) {
        Pattern next =
                text == null
                        ? null
                        : Pattern.compile(
                                "(?<![\\p{L}\\p{N}_])" + Pattern.quote(text) + "(?![\\p{L}\\p{N}_])");
        if (!String.valueOf(next).equals(String.valueOf(word))) {
            word = next;
            repaint();
        }
    }

    void repaint() {
        document.model.fireStyleChangeEvent(
                TextPos.ZERO, Document.at(document.size() - 1, 0));
    }

    private int after(String line, int state, Lexer.Sink sink) {
        return after(lexer, line, state, sink);
    }

    private static int after(Lexer lexer, String line, int state, Lexer.Sink sink) {
        try {
            return line.length() > LONGEST ? state : lexer.line(line, state, sink);
        } catch (StackOverflowError e) {
            return state; // without colours, but the text must be seen
        }
    }

    private static final Lexer.Sink NOWHERE = (from, to, kind) -> {};

    /** The state before {@code index}. */
    private int state(int index) {
        if (index < known) {
            return states[index];
        }
        if (index - known > AHEAD) {
            learnAll();
            int state = 0;
            for (int i = Math.max(0, index - 60); i < index; i++) {
                state = after(document.line(i), state, NOWHERE);
            }
            return state;
        }
        room(index + 1);
        while (known <= index) {
            states[known] = (byte) after(document.line(known - 1), states[known - 1], NOWHERE);
            known++;
        }
        return states[index];
    }

    private void room(int size) {
        if (states.length < size) {
            states = Arrays.copyOf(states, Math.max(size, states.length + (states.length >> 1)));
        }
    }

    private void learnAll() {
        if (running) {
            return;
        }
        running = true;
        Snapshot text = document.asShown();
        long version = document.version();
        Lexer with = lexer;
        THREAD.execute(
                () -> {
                    byte[] all;
                    try {
                        all = new byte[text.size() + 1];
                        for (int i = 0; i < text.size(); i++) {
                            all[i + 1] = (byte) after(with, text.line(i), all[i], NOWHERE);
                        }
                    } catch (RuntimeException | OutOfMemoryError e) {
                        System.err.println("Cannot learn the colours: " + e);
                        Platform.runLater(() -> running = false);
                        return;
                    }
                    Platform.runLater(
                            () -> {
                                running = false;
                                if (document.version() == version && lexer == with) {
                                    states = all;
                                    known = text.size();
                                }
                                repaint(); // asks again if something changed meanwhile
                            });
                });
    }

    @Override
    public void handleChange(
            CodeTextModel model, TextPos start, TextPos end, int top, int added, int bottom) {
        int first = start.index();
        int last = end.index();
        int moved = added - (last - first);
        if (!marks.isEmpty() && moved != 0) {
            marks = List.of(); // the search finds them anew
        }
        current = null; // it may be no match any more
        if (lexer == null || first + 1 >= known) {
            known = Math.max(1, Math.min(known, first + 1));
            return;
        }
        if (last + 1 >= known) {
            known = first + 1;
            return;
        }
        int before = states[last + 1];
        int rest = known - (last + 1);
        room(known + Math.max(0, moved));
        System.arraycopy(states, last + 1, states, first + added + 1, rest);
        int wasKnown = known + moved;
        known = first + 1;
        if (added > AHEAD) {
            return;
        }
        int now = state(first + added + 1 < document.size() ? first + added + 1 : first + added);
        if (first + added + 1 >= document.size()) {
            return;
        }
        if (now == before) {
            known = wasKnown;
        } else {
            // A comment begun or ended: what is below looks different now.
            Platform.runLater(this::repaint);
        }
    }

    @Override
    public RichParagraph createRichParagraph(CodeTextModel model, int index) {
        RichParagraph.Builder out = RichParagraph.builder();
        if (index >= document.size()) {
            return out.addSegment("").build(); // see Buffer.getText
        }
        String whole = document.line(index);
        String rest =
                whole.length() > SHOWN
                        ? Texts.text("line.more", Texts.number(whole.length() - SHOWN))
                        : null;
        String line = rest == null ? whole : whole.substring(0, SHOWN);
        if (lexer == null || line.length() > LONGEST) {
            out.addSegment(line);
        } else {
            int[] at = {0};
            after(
                    line, state(index),
                    (from, to, kind) -> {
                        if (from > at[0]) {
                            out.addSegment(line.substring(at[0], from));
                        }
                        out.addWithStyleNames(
                                line.substring(from, to),
                                "c-" + kind.name().toLowerCase(Locale.ROOT));
                        at[0] = to;
                    });
            if (at[0] < line.length()) {
                out.addSegment(line.substring(at[0]));
            }
        }
        Hit part = document.scope;
        if (part != null && index >= part.line() && index <= part.endLine()) {
            int from = index == part.line() ? Math.min(part.column(), line.length()) : 0;
            int to = index == part.endLine() ? Math.min(part.endColumn(), line.length()) : line.length();
            if (from < to) {
                out.addHighlight(from, to - from, "mark-scope");
            }
        }
        long now = System.nanoTime();
        if (now - lastDrawn > 100_000_000) {
            left = MOST_READS; // lines are drawn one right after the other
        }
        highlight(out, line, word, "mark-word", null);
        if (mark != slow) {
            highlight(out, line, mark, "mark-found", part == null ? null : new int[] {
                index < part.line() || index > part.endLine() ? line.length() + 1
                        : index == part.line() ? part.column() : 0,
                index == part.endLine() ? part.endColumn() : line.length()
            });
        }
        lastDrawn = System.nanoTime();
        for (int i = firstMark(index); i < marks.size(); i++) {
            Hit hit = marks.get(i);
            if (hit.line() > index) {
                break;
            }
            if (hit.endLine() >= index) {
                int from = hit.line() == index ? hit.column() : 0;
                int to = hit.endLine() == index ? hit.endColumn() : line.length();
                to = Math.min(to, line.length());
                if (from < to) {
                    out.addHighlight(from, to - from, "mark-found");
                }
            }
        }
        if (current != null && index >= current.line() && index <= current.endLine()) {
            int from = index == current.line() ? Math.min(current.column(), line.length()) : 0;
            int to = index == current.endLine()
                    ? Math.min(current.endColumn(), line.length()) : line.length();
            if (from < to) {
                out.addHighlight(from, to - from, "mark-current");
            }
        }
        if (rest != null) {
            out.addWithStyleNames(rest, "c-comment");
        }
        return out.build();
    }

    /** The first of {@link #marks} that ends in line {@code index} or below. */
    private int firstMark(int index) {
        int low = 0;
        int high = marks.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (marks.get(middle).endLine() < index) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return low;
    }

    /** {@code within}, if given, are the columns a match must lie between. */
    private void highlight(
            RichParagraph.Builder out, String line, Pattern pattern, String style, int[] within) {
        if (pattern == null || left <= 0 || within != null && within[0] > line.length()) {
            return;
        }
        Brief text = new Brief(line, Math.min(left, MOST_OF_LINE));
        Matcher match = pattern.matcher(text);
        if (within != null) {
            match.useTransparentBounds(true).useAnchoringBounds(false)
                    .region(within[0], Math.min(within[1], line.length()));
        }
        try {
            for (int i = 0; i < MOST_MARKS && match.find(); i++) {
                if (match.end() > match.start()) {
                    out.addHighlight(match.start(), match.end() - match.start(), style);
                }
            }
        } catch (Brief.Enough | StackOverflowError e) {
            // Such an expression is left to the search, which can be stopped.
            if (pattern == mark && text.most == MOST_OF_LINE) {
                slow = pattern;
            }
        }
        left -= text.reads();
    }

    /** A line that is not looked at endlessly: painting must not wait for a search. */
    private static final class Brief implements CharSequence {
        private static final class Enough extends RuntimeException {
            private static final long serialVersionUID = 1;

            Enough() {
                super(null, null, false, false);
            }
        }

        private final String text;
        private final long most;
        private long left;

        Brief(String text, long most) {
            this.text = text;
            this.most = most;
            left = most;
        }

        long reads() {
            return most - left;
        }

        @Override
        public char charAt(int index) {
            if (--left < 0) {
                throw new Enough();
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
}
