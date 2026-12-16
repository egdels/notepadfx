package de.schliweb.notepadfx.ui;

import static de.schliweb.notepadfx.ui.Texts.text;

import de.schliweb.notepadfx.core.Cancel;
import de.schliweb.notepadfx.core.Diff;
import de.schliweb.notepadfx.core.Snapshot;
import de.schliweb.notepadfx.core.Store;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javafx.application.Platform;
import javafx.geometry.Orientation;
import javafx.scene.Node;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollBar;
import javafx.scene.control.Tab;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import jfx.incubator.scene.control.richtext.CodeArea;
import jfx.incubator.scene.control.richtext.SyntaxDecorator;
import jfx.incubator.scene.control.richtext.TextPos;
import jfx.incubator.scene.control.richtext.model.BasicTextModel;
import jfx.incubator.scene.control.richtext.model.CodeTextModel;
import jfx.incubator.scene.control.richtext.model.RichParagraph;
import jfx.incubator.scene.control.richtext.model.StyleAttributeMap;

/**
 * Two texts side by side. Lines that belong together stand opposite each other; where one side has
 * none, the row is empty.
 */
final class CompareTab extends Tab {

    /** One side: an open text, which can be changed, or one that only stands there. */
    record Side(String title, Document document, Snapshot fixed) {
        Snapshot text() {
            return document == null ? fixed : document.snapshot();
        }
    }

    /** More of a line is not shown: the view would take too long to set it. */
    private static final int SHOWN = 100_000;

    /** Beyond that, single words are not marked. */
    private static final int MARKED = 5000;

    private final MainWindow window;
    private final Side left;
    private final Side right;
    private final Pane leftView = new VBox();
    private final Pane rightView = new VBox();
    private final CheckBox ignoreSpace = new CheckBox(text("compare.space"));
    private final CheckBox ignoreCase = new CheckBox(text("compare.case"));
    private final Label count = new Label();
    private final Button previous = button("compare.previous", () -> go(-1));
    private final Button next = button("compare.next", () -> go(1));
    private final Button toLeft = button("compare.toLeft", () -> take(true));
    private final Button toRight = button("compare.toRight", () -> take(false));
    private final Canvas map = new Canvas(14, 100);

    private Snapshot leftText;
    private Snapshot rightText;
    private List<Diff.Change> changes = List.of();

    /** For each change which lines stand opposite each other, or null if simply in their order. */
    private int[][][] lines = {};

    /** The row each change starts at. */
    private int[] starts = {};

    private int rows;

    /** The change being looked at, or -1. */
    private int at = -1;

    private View one;
    private View two;

    private boolean comparing;

    /** The side that was scrolled last. */
    private View leader;

    /** The side that was changed or clicked last. */
    private Side last;

    /** While the app itself moves the carets. */
    private boolean showing;

    private final Label leftTitle = new Label();
    private final Label rightTitle = new Label();

    CompareTab(MainWindow window, Side left, Side right) {
        this.window = window;
        this.left = left;
        this.right = right;
        setText(left.title + " ↔ " + right.title);
        refreshTitles();
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        HBox bar =
                new HBox(8, previous, next, count, space, toLeft, toRight, ignoreSpace, ignoreCase);
        bar.getStyleClass().add("compare-bar");
        Pane mapHolder = new Pane(map);
        mapHolder.setMinWidth(14);
        map.heightProperty().bind(mapHolder.heightProperty());
        map.heightProperty().addListener((o, was, now) -> drawMap());
        map.setOnMousePressed(e -> jump(e.getY()));
        map.setOnMouseDragged(e -> jump(e.getY()));
        HBox both = new HBox(side(leftTitle, leftView), mapHolder, side(rightTitle, rightView));
        for (Node node : List.of(both.getChildren().get(0), both.getChildren().get(2))) {
            HBox.setHgrow(node, Priority.ALWAYS);
        }
        BorderPane all = new BorderPane(both);
        all.setTop(bar);
        all.getStyleClass().add("compare");
        setContent(all);
        ignoreSpace.selectedProperty().addListener((o, was, now) -> compare(true, true));
        ignoreCase.selectedProperty().addListener((o, was, now) -> compare(true, true));
        selectedProperty()
                .addListener(
                        (o, was, now) -> {
                            refreshTitles();
                            if (now && leftText != null && !comparing
                                    && (left.text() != leftText || right.text() != rightText)) {
                                compare(true);
                            }
                        });
        compare(false);
    }

    private static Button button(String key, Runnable action) {
        Button button = new Button(text(key));
        button.setOnAction(e -> action.run());
        button.setMinWidth(Region.USE_PREF_SIZE);
        return button;
    }

    private static VBox side(Label title, Pane view) {
        title.getStyleClass().add("compare-title");
        VBox.setVgrow(view, Priority.ALWAYS);
        VBox all = new VBox(title, view);
        all.setPrefWidth(400);
        return all;
    }

    /** What is different, and how it is set in rows. */
    private record Found(List<Diff.Change> changes, int[][][] lines, int[] starts, int rows) {}

    private static Found find(
            Snapshot a, Snapshot b, boolean space, boolean letters, Cancel cancel) {
        List<Diff.Change> changes = Diff.of(a, b, space, letters, cancel);
        int[][][] lines = new int[changes.size()][][];
        int[] starts = new int[changes.size()];
        int more = 0; // rows that are empty on the left so far
        for (int i = 0; i < starts.length; i++) {
            Diff.Change c = changes.get(i);
            lines[i] = Diff.rows(a, b, c, cancel);
            starts[i] = c.leftFrom() + more;
            more += height(c, lines[i]) - (c.leftTo() - c.leftFrom());
        }
        return new Found(changes, lines, starts, a.size() + more);
    }

    private static int height(Diff.Change c, int[][] lines) {
        return lines != null
                ? lines.length
                : Math.max(c.leftTo() - c.leftFrom(), c.rightTo() - c.rightFrom());
    }

    private void compare(boolean stay) {
        compare(stay, false);
    }

    /** With {@code nearest} the difference nearest to what is in sight is chosen. */
    private void compare(boolean stay, boolean nearest) {
        Snapshot a = left.text();
        Snapshot b = right.text();
        boolean space = ignoreSpace.isSelected();
        boolean letters = ignoreCase.isSelected();
        comparing = true;
        window.work.run(
                text("busy.compare"),
                (cancel, progress) -> find(a, b, space, letters, cancel),
                found -> {
                    if (getContent() == null) {
                        return; // closed meanwhile
                    }
                    boolean again = stay && one != null;
                    int top = again ? edge(true) : 0;
                    int bottom = again ? edge(false) : 0;
                    leftText = a;
                    rightText = b;
                    changes = found.changes;
                    lines = found.lines;
                    starts = found.starts;
                    rows = found.rows;
                    at = Math.min(Math.max(at, 0), starts.length - 1);
                    if (nearest && at >= 0) {
                        at = Math.max(0, changeAt(top));
                        if (at + 1 < starts.length && starts[at] + height(at) <= top) {
                            at++; // the first one in sight or below
                        }
                    }
                    if (one == null) {
                        one = new View(true);
                        two = new View(false);
                        leader = one;
                        leftView.getChildren().setAll(one);
                        rightView.getChildren().setAll(two);
                    } else {
                        // The same views again: JavaFX never lets go of one that was shown.
                        one.renew();
                        two.renew();
                    }
                    refresh();
                    boolean inSight = again
                            && (at < 0 || starts[at] >= top && starts[at] <= bottom);
                    Platform.runLater(
                            () -> {
                                if (leftText == null) {
                                    return;
                                }
                                tie();
                                if (inSight) {
                                    place(top, bottom, at < 0 ? top : starts[at]);
                                } else {
                                    showRow(at < 0 ? 0 : starts[at]);
                                }
                            });
                },
                () -> comparing = false);
    }

    /** The change that has row {@code row} or comes before it, or -1. */
    private int changeAt(int row) {
        int found = java.util.Arrays.binarySearch(starts, row);
        return found >= 0 ? found : -found - 2;
    }

    private int height(int change) {
        return height(changes.get(change), lines[change]);
    }

    /** The line shown in a row, or -1 where this side has none. */
    private int line(boolean onLeft, int row) {
        int i = changeAt(row);
        if (i < 0) {
            return row;
        }
        Diff.Change c = changes.get(i);
        int into = row - starts[i];
        int from = onLeft ? c.leftFrom() : c.rightFrom();
        int to = onLeft ? c.leftTo() : c.rightTo();
        if (into < height(i)) {
            if (lines[i] != null) {
                return lines[i][into][onLeft ? 0 : 1];
            }
            return from + into < to ? from + into : -1;
        }
        return to + into - height(i);
    }

    /** A line as far as it is shown. */
    private String shown(boolean onLeft, int line) {
        String text = (onLeft ? leftText : rightText).line(line);
        return text.length() > SHOWN ? text.substring(0, SHOWN) : text;
    }

    /** How many characters of a line are not shown. */
    private int hidden(boolean onLeft, int line) {
        Snapshot text = onLeft ? leftText : rightText;
        long at = text.lines()[line];
        // A character has at least one byte: most lines need not be read for this.
        return text.store().end(at) - Store.start(at) <= SHOWN
                ? 0
                : Math.max(0, text.line(line).length() - SHOWN);
    }

    private final class Rows implements BasicTextModel.Content {
        private final boolean onLeft;

        Rows(boolean onLeft) {
            this.onLeft = onLeft;
        }

        @Override
        public int size() {
            return rows;
        }

        @Override
        public String getText(int row) {
            int line = line(onLeft, row);
            return line < 0 ? "" : shown(onLeft, line);
        }

        @Override
        public int insertTextSegment(int index, int offset, String text, StyleAttributeMap attrs) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void insertLineBreak(int index, int offset) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void removeRange(TextPos start, TextPos end) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isWritable() {
            return false;
        }
    }

    /** One side's text area. */
    private final class View extends CodeArea {
        private final boolean onLeft;

        View(boolean onLeft) {
            this.onLeft = onLeft;
            setEditable(false);
            getInputMap().registerFunction(Tag.COPY, CompareTab.this::copy);
            renew();
            VBox.setVgrow(this, Priority.ALWAYS);
            caretPositionProperty()
                    .addListener(
                            (o, was, now) -> {
                                if (!showing && now != null) {
                                    choose(now.index());
                                }
                            });
            focusedProperty()
                    .addListener(
                            (o, was, now) -> {
                                if (now) {
                                    last = onLeft ? left : right;
                                }
                            });
            addEventFilter(ScrollEvent.ANY, e -> leader = this);
            addEventFilter(MouseEvent.MOUSE_PRESSED, e -> leader = this);
            EditorArea.dragsKeepTheirSelection(this);
            addEventFilter(KeyEvent.KEY_PRESSED, e -> leader = this);
            setStyle(window.codeStyle());
        }

        /** Shows what was found last. */
        private void renew() {
            showing = true;
            CodeTextModel model = new CodeTextModel(new Rows(onLeft));
            model.setDecorator(new Colours(onLeft));
            setModel(model);
            setLeftDecorator(
                    new Numbers(
                            () -> Math.max(leftText.size(), rightText.size()),
                            row -> line(onLeft, row)));
            showing = false;
        }

        ScrollBar bar(Orientation orientation) {
            for (Node node : lookupAll(".scroll-bar")) {
                if (node instanceof ScrollBar bar && bar.getOrientation() == orientation) {
                    return bar;
                }
            }
            return null;
        }
    }

    private final class Colours implements SyntaxDecorator {
        private final boolean onLeft;
        private final Map<Integer, Diff.Inline> known = new HashMap<>();

        Colours(boolean onLeft) {
            this.onLeft = onLeft;
        }

        @Override
        public RichParagraph createRichParagraph(CodeTextModel model, int row) {
            RichParagraph.Builder out = RichParagraph.builder();
            if (leftText == null || row >= rows) {
                return out.build();
            }
            int i = changeAt(row);
            int line = line(onLeft, row);
            String text = line < 0 ? "" : shown(onLeft, line);
            out.addSegment(text);
            int hidden = line < 0 ? 0 : hidden(onLeft, line);
            if (hidden > 0) {
                out.addWithStyleNames(text("line.more", Texts.number(hidden)), "c-comment");
            }
            if (i < 0 || row - starts[i] >= height(i)) {
                return out.build();
            }
            int other = line(!onLeft, row);
            boolean dark = window.isDark();
            Color colour =
                    line < 0
                            ? Color.gray(dark ? 0.16 : 0.91)
                            : other < 0
                                    ? onLeft
                                            ? Color.web(dark ? "#4A2327" : "#FFDEDC")
                                            : Color.web(dark ? "#1E4028" : "#D6F5DC")
                                    : Color.web(dark ? "#3F3A1C" : "#FFF4C8");
            if (i == at) {
                colour = colour.deriveColor(0, 1.25, dark ? 1.35 : 0.94, 1);
            }
            out.setParagraphAttributes(
                    StyleAttributeMap.builder().set(StyleAttributeMap.BACKGROUND, colour).build());
            if (line >= 0 && other >= 0) {
                if (known.size() > 2000) {
                    known.clear();
                }
                Diff.Inline words =
                        known.computeIfAbsent(
                                row,
                                r -> {
                                    String a = shown(true, line(true, r));
                                    String b = shown(false, line(false, r));
                                    return a.length() > MARKED || b.length() > MARKED
                                            ? new Diff.Inline(List.of(), List.of())
                                            : Diff.inline(
                                                    a, b, ignoreSpace.isSelected(),
                                                    ignoreCase.isSelected());
                                });
                for (Diff.Span span : onLeft ? words.left() : words.right()) {
                    out.addHighlight(span.from(), span.to() - span.from(), "mark-changed");
                }
            }
            return out.build();
        }

        @Override
        public void handleChange(
                CodeTextModel model, TextPos start, TextPos end, int top, int added, int bottom) {}
    }

    private final Set<ScrollBar> tied = new HashSet<>();

    /** Both sides scroll together: the one that is being used takes the other along. */
    private void tie() {
        // They can only scroll once they have their size.
        if (getContent().getScene() != null) {
            getContent().getScene().getRoot().applyCss();
            getContent().getScene().getRoot().layout();
        }
        for (Orientation orientation : Orientation.values()) {
            ScrollBar a = one.bar(orientation);
            ScrollBar b = two.bar(orientation);
            if (a != null && b != null && tied.add(a)) {
                a.valueProperty().addListener((o, was, now) -> follow(one, a, b));
                b.valueProperty().addListener((o, was, now) -> follow(two, b, a));
            }
        }
    }

    /** Only after the layout, which is when scroll bars change. */
    private void follow(View from, ScrollBar leading, ScrollBar following) {
        if (from == leader) {
            Platform.runLater(
                    () -> {
                        if (from == leader) {
                            following.setValue(
                                    leading.getOrientation() == Orientation.VERTICAL
                                            ? leading.getValue()
                                            : sideways(
                                                    leading.getValue(), leading.getVisibleAmount(),
                                                    following.getVisibleAmount()));
                        }
                    });
        }
    }

    /**
     * The value at which the other side is moved by just as much. The bars say where they are
     * between the ends, and the sides are differently wide.
     */
    static double sideways(double value, double visible, double otherVisible) {
        if (visible <= 0 || otherVisible <= 0 || otherVisible >= 1) {
            return 0;
        }
        return Math.clamp(value * (1 / visible - 1) / (1 / otherVisible - 1), 0, 1);
    }

    /** The letters' size or the colours have changed. */
    void restyle() {
        if (one != null) {
            one.setStyle(window.codeStyle());
            two.setStyle(window.codeStyle());
            refresh();
        }
    }

    /** For trial runs: the row shown last. */
    int row() {
        return topRow();
    }

    private int topRow() {
        TextPos caret = one.getCaretPosition();
        return caret == null ? 0 : caret.index();
    }

    /** The first or the last row in sight. */
    private int edge(boolean top) {
        var area = one.localToScreen(one.getLayoutBounds());
        TextPos found =
                area == null
                        ? null
                        : one.getTextPosition(
                                area.getCenterX(), top ? area.getMinY() + 2 : area.getMaxY() - 2);
        return found == null ? topRow() : found.index();
    }

    /** From the top, so that a short text does not move at all. */
    private void visit(int... all) {
        showing = true;
        for (View view : new View[] {one, two}) {
            for (int row : all) {
                view.select(TextPos.ofLeading(Math.clamp(row, 0, rows - 1), 0));
                view.layout();
            }
        }
        showing = false;
    }

    private void showRow(int row) {
        leader = one;
        // A little of what is around the row should be in sight as well.
        visit(0, row + 8, row - 3, row);
    }

    /** The rows that were in sight before, with the caret in one of them. */
    private void place(int top, int bottom, int row) {
        leader = one;
        visit(0, bottom, top, Math.min(row, bottom));
    }

    /** The difference in a row that was clicked is the one to take over. */
    private void choose(int row) {
        int i = changeAt(row);
        if (i >= 0 && i != at && row - starts[i] < height(i)) {
            at = i;
            refresh();
        }
    }

    private void go(int step) {
        if (changes.isEmpty()) {
            return;
        }
        at = Math.clamp(at + step, 0, changes.size() - 1);
        showRow(starts[at]);
        refresh();
    }

    void goNext(boolean forward) {
        go(forward ? 1 : -1);
    }

    private void jump(double y) {
        if (rows > 0 && map.getHeight() > 0) {
            int row = Math.clamp((long) (y / map.getHeight() * rows), 0, rows - 1);
            at = changes.isEmpty() ? -1 : Math.max(0, changeAt(row));
            showRow(row);
            refresh();
        }
    }

    private void refresh() {
        boolean some = at >= 0 && at < changes.size();
        count.setText(
                changes.isEmpty()
                        ? text("compare.same")
                        : some
                                ? text("compare.number", Texts.number(at + 1L), Texts.number(changes.size()))
                                : Texts.count("compare.count", changes.size()));
        previous.setDisable(at <= 0);
        next.setDisable(at >= changes.size() - 1);
        toLeft.setDisable(!some || !window.has(left.document));
        toRight.setDisable(!some || !window.has(right.document));
        refreshTitles();
        for (View view : new View[] {one, two}) {
            ((CodeTextModel) view.getModel())
                    .fireStyleChangeEvent(TextPos.ZERO, TextPos.ofLeading(rows - 1, 0));
        }
        drawMap();
    }

    /** Where in the text the changes are. */
    private void drawMap() {
        GraphicsContext pen = map.getGraphicsContext2D();
        double height = map.getHeight();
        pen.clearRect(0, 0, map.getWidth(), height);
        double last = -2;
        for (int i = 0; i < changes.size() && rows > 0; i++) {
            double from = starts[i] * height / rows;
            double size = Math.max(2, height(i) * height / rows);
            if (from + size < last + 1 && i != at) {
                continue; // it would lie on the one before
            }
            last = from + size;
            Diff.Change c = changes.get(i);
            pen.setFill(
                    i == at
                            ? Color.web("#1A73E8")
                            : c.leftFrom() == c.leftTo()
                                    ? Color.web("#43A047")
                                    : c.rightFrom() == c.rightTo()
                                            ? Color.web("#E05252")
                                            : Color.web("#D9A400"));
            pen.fillRect(2, from, 10, size);
        }
    }

    /** Takes the change being looked at over to the other side. */
    private void take(boolean toLeftSide) {
        Side side = toLeftSide ? left : right;
        if (at < 0 || !window.has(side.document) || side.document.busy) {
            return;
        }
        if (window.watched(side.document)) {
            window.say(Texts.text("watch.readOnly"));
            return;
        }
        if (left.text() != leftText || right.text() != rightText) {
            compare(true); // a text has changed since
            return;
        }
        if (starts[at] > edge(false) || starts[at] + height(at) <= edge(true)) {
            showRow(starts[at]); // nothing is changed that cannot be seen
            window.say(text("compare.shown"));
            return;
        }
        Diff.Change c = changes.get(at);
        Snapshot from = toLeftSide ? rightText : leftText;
        Store.Writer writer = side.document.store().new Writer();
        int first = toLeftSide ? c.rightFrom() : c.leftFrom();
        int end = toLeftSide ? c.rightTo() : c.leftTo();
        for (int i = first; i < end; i++) {
            long line = from.lines()[i];
            writer.line(from.store().bytes(line), Store.start(line), from.store().end(line));
        }
        side.document.apply(
                toLeftSide ? c.leftFrom() : c.rightFrom(), toLeftSide ? c.leftTo() : c.rightTo(),
                writer.finish());
        last = side;
        compare(true);
    }

    /** With ● where something is not saved. */
    void refreshTitles() {
        leftTitle.setText(title(left));
        rightTitle.setText(title(right));
    }

    private static String title(Side side) {
        return side.document != null && !side.document.isSaved() ? "● " + side.title : side.title;
    }

    /** The text to save: the one changed or clicked last, if there is something to save in it. */
    Document changed() {
        Side other = last == left ? right : left;
        for (Side side : new Side[] {last, other, right}) {
            if (side != null && window.has(side.document) && !side.document.isSaved()) {
                return side.document;
            }
        }
        return null;
    }

    /** Takes back, or does again, what was done last in the side changed or clicked last. */
    void undo(boolean back) {
        EditorTab tab = last == null ? null : window.tabOf(last.document);
        if (tab == null || !(back ? tab.document().canUndo() : tab.document().canRedo())) {
            window.say(text(back ? "compare.noUndo" : "compare.noRedo"));
            return;
        }
        if (back) {
            tab.area().undoStep();
        } else {
            tab.area().redoStep();
        }
        compare(true);
    }

    private View used() {
        return two != null && last == right ? two : one;
    }

    /** Copies lines as they are in the text, without the empty rows and the notes. */
    void copy() {
        View view = used();
        var selected = view == null ? null : view.getSelection();
        if (selected == null || selected.isCollapsed()) {
            return;
        }
        try {
            String words = textOf(view.onLeft, selected.getMin(), selected.getMax());
            var content = new javafx.scene.input.ClipboardContent();
            content.putString(words.replace("\n", System.lineSeparator()));
            javafx.scene.input.Clipboard.getSystemClipboard().setContent(content);
        } catch (Snapshot.TooLarge | OutOfMemoryError e) {
            window.failed(e);
        }
    }

    String textOf(boolean onLeft, TextPos from, TextPos to) {
        Snapshot all = onLeft ? leftText : rightText;
        StringBuilder out = new StringBuilder();
        boolean first = true;
        for (int row = from.index(); row <= to.index(); row++) {
            int line = line(onLeft, row);
            if (line < 0) {
                continue;
            }
            String words = all.line(line);
            int end = row == to.index() ? Math.min(to.offset(), words.length()) : words.length();
            int start = row == from.index() ? Math.min(from.offset(), end) : 0;
            if (out.length() + (long) end - start > 500_000_000) {
                throw new Snapshot.TooLarge();
            }
            out.append(first ? "" : "\n").append(words, start, end);
            first = false;
        }
        return out.toString();
    }

    void selectAll() {
        if (used() != null) {
            used().selectAll();
        }
    }

    void focus() {
        if (used() != null) {
            used().requestFocus();
        }
    }

    /** Lets go of the texts when the tab is closed. */
    void release() {
        for (View view : new View[] {one, two}) {
            if (view != null) {
                view.setCaretBlinkPeriod(javafx.util.Duration.ZERO);
                view.setModel(null);
                view.setLeftDecorator(null);
            }
        }
        setContent(null);
        leftText = null;
        rightText = null;
        changes = List.of();
        lines = new int[0][][];
        starts = new int[0];
        rows = 0;
        one = null;
        two = null;
        leader = null;
    }
}
