package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.LineOps;
import de.schliweb.notepadfx.core.Search.Hit;
import de.schliweb.notepadfx.core.Snapshot;
import javafx.application.Platform;
import javafx.geometry.Bounds;
import javafx.geometry.Point2D;
import javafx.scene.Node;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.InputMethodRequests;
import javafx.scene.input.InputMethodTextRun;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import jfx.incubator.scene.control.input.KeyBinding;
import jfx.incubator.scene.control.richtext.CodeArea;
import jfx.incubator.scene.control.richtext.SelectionSegment;
import jfx.incubator.scene.control.richtext.TextPos;

/** The text area for a {@link Document}: everything that changes the text goes through that. */
final class EditorArea extends CodeArea {

    private final Document document;
    private final Settings settings;

    /** Text still being put together by an input method, such as ^ before its letter. */
    private TextPos composedFrom;

    private TextPos composedTo;

    /** What the area cannot do alone. */
    interface Window {
        /** Works on many lines in the background. */
        void inBackground(
                EditorArea area, LineOps.Operation operation, int from, int to,
                java.util.function.Consumer<long[]> done);

        void failed(Throwable problem);
    }

    /** With more lines than this the window would stand still for a moment. */
    static final int MANY = 20_000;

    private final Window window;

    /** What to scroll to as soon as the area has a size. */
    private Hit wanted;

    EditorArea(Document document, Settings settings, Window window) {
        super(document.model);
        this.document = document;
        this.settings = settings;
        this.window = window;
        document.settle = this::endComposition;
        setLeftDecorator(new Numbers(document::size, row -> row));
        setHighlightCurrentParagraph(true);

        var keys = getInputMap();
        keys.registerFunction(Tag.UNDO, this::undoStep);
        keys.registerFunction(Tag.REDO, this::redoStep);
        keys.registerFunction(Tag.COPY, this::copySelection);
        keys.registerFunction(Tag.CUT, this::cutSelection);
        keys.registerFunction(Tag.PASTE, this::pasteText);
        keys.registerFunction(Tag.PASTE_PLAIN_TEXT, this::pasteText);
        keys.registerFunction(Tag.INSERT_LINE_BREAK, this::breakLine);
        keys.registerFunction(Tag.INSERT_TAB, this::indent);
        keys.register(KeyBinding.shift(KeyCode.TAB), this::outdent);
        keys.registerFunction(Tag.BACKSPACE, () -> remove(Tag.BACKSPACE));
        keys.registerFunction(Tag.DELETE, () -> remove(Tag.DELETE));
        // These belong to the menus.
        for (KeyBinding one :
                new KeyBinding[] {
                    KeyBinding.shortcut(KeyCode.D), KeyBinding.control(KeyCode.H),
                    KeyBinding.controlShift(KeyCode.UP), KeyBinding.controlShift(KeyCode.DOWN),
                    KeyBinding.control(KeyCode.TAB), KeyBinding.controlShift(KeyCode.TAB)
                }) {
            keys.disableKeyBinding(one);
        }
        addEventFilter(
                KeyEvent.KEY_TYPED,
                e -> {
                    if (isEditable() && isHuge() && isText(e)) {
                        replaceSelection("");
                    }
                });
        addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> endComposition());
        dragsKeepTheirSelection(this);
        focusedProperty().addListener((o, was, now) -> endComposition());
        setOnInputMethodTextChanged(this::compose);
        setInputMethodRequests(new Requests());
        heightProperty()
                .addListener(
                        (o, was, now) -> {
                            if (wanted != null) {
                                Platform.runLater(this::showWanted);
                            }
                        });
        document.exchanged = () -> wanted(selected());
        select(TextPos.ZERO); // without a caret typing would do nothing
    }

    /**
     * A second or third click selects a word or the line, but the area does so even when the mouse
     * was dragged after pressing: what was dragged over would then be lost on letting go.
     */
    static void dragsKeepTheirSelection(CodeArea area) {
        area.addEventFilter(
                javafx.scene.input.MouseEvent.MOUSE_CLICKED,
                e -> {
                    if (e.getClickCount() > 1 && !e.isStillSincePress()) {
                        e.consume();
                    }
                });
    }

    /** Scrolls to a place even if it is selected already. */
    private void wanted(Hit hit) {
        wanted = hit;
        showWanted();
    }

    private void showWanted() {
        if (wanted != null && getHeight() > 0) {
            Hit hit = wanted;
            wanted = null;
            select(TextPos.ZERO); // the same again would not count as a change
            select(hit);
        }
    }

    private static boolean isText(KeyEvent e) {
        return !e.getCharacter().isEmpty()
                && e.getCharacter().charAt(0) >= ' '
                && e.getCharacter().charAt(0) != 127
                && !e.isShortcutDown()
                && !(e.isControlDown() && !e.isAltDown());
    }

    /** The selection, or an empty range at the caret. */
    Hit selected() {
        SelectionSegment selection = getSelection();
        if (selection == null) {
            return new Hit(0, 0, 0, 0);
        }
        TextPos from = selection.getMin();
        TextPos to = selection.getMax();
        return new Hit(from.index(), from.offset(), to.index(), to.offset());
    }

    void select(Hit hit) {
        if (getHeight() == 0) {
            wanted = hit; // it cannot scroll there yet
        }
        select(
                Document.at(hit.line(), hit.column()),
                Document.at(hit.endLine(), hit.endColumn()));
    }

    /** The lines the selection touches; one that only its end reaches is not meant. */
    int[] selectedLines() {
        Hit hit = selected();
        boolean onlyTouched = hit.endColumn() == 0 && hit.endLine() > hit.line();
        return new int[] {hit.line(), hit.endLine() + (onlyTouched ? 0 : 1)};
    }

    private boolean isHuge() {
        Hit hit = selected();
        return hit.endLine() - hit.line() > Buffer.MANY;
    }

    void replaceSelection(String text) {
        if (!isEditable()) {
            return;
        }
        endComposition();
        TextPos end = document.replace(selected(), text);
        select(end);
    }

    private void remove(jfx.incubator.scene.control.input.FunctionTag how) {
        if (isHuge()) {
            replaceSelection("");
        } else if (isEditable()) {
            executeDefault(how);
        }
    }

    void undoStep() {
        if (isEditable()) {
            show(document.undo());
        }
    }

    void redoStep() {
        if (isEditable()) {
            show(document.redo());
        }
    }

    private void show(Hit hit) {
        if (hit != null) {
            select(hit);
        }
    }

    void copySelection() {
        copied();
    }

    /** False if there was nothing to copy or too much. */
    private boolean copied() {
        if (selected().isEmpty()) {
            return false;
        }
        try {
            String text = document.text(selected());
            if (!System.lineSeparator().equals("\n")) {
                text = text.replace("\n", System.lineSeparator());
            }
            var content = new ClipboardContent();
            content.putString(text);
            return Clipboard.getSystemClipboard().setContent(content);
        } catch (Snapshot.TooLarge | OutOfMemoryError e) {
            window.failed(e);
            return false;
        }
    }

    void cutSelection() {
        if (isEditable() && copied()) {
            replaceSelection("");
        }
    }

    void pasteText() {
        String text = Clipboard.getSystemClipboard().getString();
        if (text != null && isEditable()) {
            document.closeStep();
            replaceSelection(text.replace("\r\n", "\n").replace('\r', '\n'));
            document.closeStep();
        }
    }

    /** The new line starts as far in as the one before. */
    private void breakLine() {
        Hit at = selected();
        String line = document.line(at.line());
        int end = 0;
        while (end < Math.min(line.length(), at.column())
                && (line.charAt(end) == ' ' || line.charAt(end) == '\t')) {
            end++;
        }
        replaceSelection("\n" + line.substring(0, end));
    }

    private void indent() {
        if (!isEditable()) {
            return;
        }
        Hit at = selected();
        String unit = settings.indent();
        if (at.endLine() > at.line()) {
            changeLines(line -> line.isEmpty() ? line : unit + line);
        } else if (settings.spaces()) {
            int column = LineOps.tabsToSpaces(
                    document.line(at.line()).substring(0, at.column()), settings.tabWidth()).length();
            replaceSelection(" ".repeat(settings.tabWidth() - column % settings.tabWidth()));
        } else {
            replaceSelection("\t");
        }
    }

    private void outdent() {
        if (!isEditable()) {
            return;
        }
        int width = settings.tabWidth();
        changeLines(
                line -> {
                    int end = 0;
                    while (end < Math.min(width, line.length()) && line.charAt(end) == ' ') {
                        end++;
                    }
                    return line.substring(end == 0 && line.startsWith("\t") ? 1 : end);
                });
    }

    /** Changes each selected line and selects them again. */
    void changeLines(java.util.function.UnaryOperator<String> change) {
        changeLines(LineOps.each(change));
    }

    void changeLines(LineOps.Operation operation) {
        document.settle.run();
        int[] lines = selectedLines();
        boolean one = selected().endLine() == selected().line();
        int column = selected().endColumn();
        int before = document.line(lines[0]).length();
        run(
                operation, lines[0], lines[1],
                after -> {
                    document.apply(lines[0], lines[1], after);
                    if (one) {
                        int moved = document.line(lines[0]).length() - before;
                        select(Document.at(lines[0], Math.max(0, column + moved)));
                    } else {
                        select(
                                Document.at(lines[0], 0),
                                Document.at(lines[1] - 1, document.line(lines[1] - 1).length()));
                    }
                });
    }

    /** Changes the selected characters, line by line, and selects them again. */
    void changeSelection(java.util.function.UnaryOperator<String> change) {
        document.settle.run();
        Hit at = selected();
        if (at.isEmpty() || !isEditable()) {
            return;
        }
        int rest = document.line(at.endLine()).length() - at.endColumn();
        run(
                (text, from, to, cancel) -> {
                    Snapshot all = text;
                    var writer = all.store().new Writer();
                    for (int i = from; i < to; i++) {
                        if ((i & 0xFFF) == 0) {
                            cancel.check();
                        }
                        String line = all.line(i);
                        int start = i == at.line() ? at.column() : 0;
                        int end = i == at.endLine() ? at.endColumn() : line.length();
                        writer.line(line.substring(0, start) + change.apply(line.substring(start, end))
                                + line.substring(end));
                    }
                    return writer.finish();
                },
                at.line(), at.endLine() + 1,
                after -> {
                    document.apply(at.line(), at.endLine() + 1, after);
                    select(new Hit(
                            at.line(), at.column(), at.endLine(),
                            document.line(at.endLine()).length() - rest));
                });
    }

    private void run(
            LineOps.Operation operation, int from, int to,
            java.util.function.Consumer<long[]> done) {
        if (to - from > MANY) {
            window.inBackground(this, operation, from, to, done);
        } else {
            done.accept(
                    operation.apply(
                            document.snapshot(), from, to,
                            new de.schliweb.notepadfx.core.Cancel()));
        }
    }

    boolean isComposing() {
        return composedFrom != null;
    }

    /** Takes out what was not put together yet: places in the text are about to change. */
    private void endComposition() {
        if (composedFrom != null) {
            TextPos from = composedFrom;
            TextPos to = composedTo;
            composedFrom = null;
            composedTo = null;
            document.compose(from, to, "");
            select(from);
        }
    }

    /** Lets go of the text. JavaFX holds on to every area whose caret still blinks. */
    void release() {
        setCaretBlinkPeriod(javafx.util.Duration.ZERO);
        setContextMenu(null);
        composedFrom = null;
        setModel(null);
        document.release();
    }

    private void compose(InputMethodEvent e) {
        endComposition();
        if (!isEditable()) {
            return;
        }
        if (!e.getCommitted().isEmpty()) {
            replaceSelection(e.getCommitted());
        }
        StringBuilder text = new StringBuilder();
        for (InputMethodTextRun run : e.getComposed()) {
            text.append(run.getText());
        }
        if (!text.isEmpty()) {
            if (!selected().isEmpty()) {
                replaceSelection("");
            }
            composedFrom = getCaretPosition();
            composedTo = document.compose(composedFrom, composedFrom, text.toString());
            select(composedTo);
        }
        e.consume();
    }

    /** Tells the input method where to show its choices. */
    private final class Requests implements InputMethodRequests {
        @Override
        public Point2D getTextLocation(int offset) {
            Node caret = lookup(".caret");
            Bounds at = (caret == null ? EditorArea.this : caret)
                    .localToScreen((caret == null ? EditorArea.this : caret).getBoundsInLocal());
            return at == null ? Point2D.ZERO : new Point2D(at.getMinX(), at.getMaxY());
        }

        @Override
        public int getLocationOffset(int x, int y) {
            return 0;
        }

        @Override
        public void cancelLatestCommittedText() {}

        @Override
        public String getSelectedText() {
            return isHuge() ? "" : document.text(selected());
        }
    }
}
