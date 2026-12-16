package de.schliweb.notepadfx.ui;

import static de.schliweb.notepadfx.ui.Texts.text;

import de.schliweb.notepadfx.core.Cancel;
import de.schliweb.notepadfx.core.Query;
import de.schliweb.notepadfx.core.Query.Mode;
import de.schliweb.notepadfx.core.Search;
import de.schliweb.notepadfx.core.Search.Hit;
import de.schliweb.notepadfx.core.Snapshot;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.PatternSyntaxException;
import javafx.animation.PauseTransition;
import javafx.geometry.Side;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Control;
import javafx.scene.control.CustomMenuItem;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.util.Duration;

/** Searching and replacing, below the text and always at hand. */
final class FindPanel extends VBox {

    /** Where to look when listing or replacing all. */
    enum Scope {
        TEXT,
        SELECTION,
        OPEN,
        FOLDER
    }

    private final MainWindow window;
    private final Settings settings;
    private final Work quiet;

    final TextField find = field("find.find");
    final TextField replace = field("find.replace");
    private final ToggleGroup modes = new ToggleGroup();
    private final ToggleGroup scopes = new ToggleGroup();
    private final CheckBox matchCase = new CheckBox(text("find.case"));
    private final CheckBox wholeWord = new CheckBox(text("find.word"));
    private final CheckBox dotAll = new CheckBox(text("find.dot"));
    private final Label count = new Label();
    private final Label note = new Label();
    private final TextField folder = field("find.folder");
    private final TextField filter = field("find.filter");
    private final CheckBox below = new CheckBox(text("find.below"));
    private final HBox folderRow;
    private final Button previous;
    private final Button next;
    private final Button stopCounting;
    private final Button replaceOne;
    private final Button replaceAll;
    private final PauseTransition wait = new PauseTransition(Duration.millis(180));

    /** When counting takes longer than that, it is said. */
    private final PauseTransition slow = new PauseTransition(Duration.millis(400));

    /** The match selected last, which is no selection of the person's. */
    private Hit own;

    /** What is searched for has changed: the first match from the caret on is to be selected. */
    private boolean jump;

    /** So many matches are marked if they may go over line ends and so are not found while painting. */
    private static final int MOST_MARKS = 1_000_000;

    FindPanel(MainWindow window, Settings settings) {
        this.window = window;
        this.settings = settings;
        quiet = new Work("count", this::problem);
        getStyleClass().add("find");

        previous = button("find.previous", () -> next(false));
        next = button("find.next", () -> next(true));
        Button all = button("find.list", this::list);
        stopCounting = button("stop", this::stopCounting);
        stopCounting.managedProperty().bind(stopCounting.visibleProperty());
        stopCounting.setVisible(false);
        slow.setOnFinished(e -> counting());
        count.setMinWidth(Region.USE_PREF_SIZE);
        replaceOne = button("find.replaceOne", this::replaceOne);
        replaceAll = button("find.replaceAll", this::replaceAll);
        Button close = button("find.close", this::close);
        close.setText("✕");
        close.setAccessibleText(text("find.close"));
        close.setTooltip(new Tooltip(text("find.close")));
        Button help = button("find.help", () -> {});
        help.setText("?");
        help.setAccessibleText(text("find.help"));
        help.setOnAction(e -> help(help));

        GridPane grid = new GridPane(8, 6);
        grid.add(new HBox(0, find, history(find, "find")), 0, 0);
        grid.add(new HBox(6, previous, next, all, count, stopCounting), 1, 0);
        grid.add(close, 2, 0);
        grid.add(new HBox(0, replace, history(replace, "replace")), 0, 1);
        grid.add(new HBox(6, replaceOne, replaceAll), 1, 1);
        GridPane.setHgrow(grid.getChildren().get(1), Priority.ALWAYS);
        for (TextField field : List.of(find, replace)) {
            field.getStyleClass().add("code");
            HBox.setHgrow(field, Priority.ALWAYS);
            field.setPrefWidth(420);
        }

        HBox how = new HBox(0);
        for (Mode mode : Mode.values()) {
            how.getChildren().add(toggle(modes, mode, "mode." + mode));
        }
        HBox where = new HBox(0);
        for (Scope scope : Scope.values()) {
            where.getChildren().add(toggle(scopes, scope, "scope." + scope));
        }
        // In a narrow window it goes on in the next row.
        FlowPane options =
                new FlowPane(12, 6, new HBox(6, how, help), matchCase, wholeWord, dotAll, where);
        options.setRowValignment(javafx.geometry.VPos.CENTER);
        for (CheckBox box : List.of(matchCase, wholeWord, dotAll, below)) {
            box.setMinWidth(Region.USE_PREF_SIZE);
        }

        folder.setPrefWidth(420);
        Button choose = button("find.choose", this::chooseFolder);
        folderRow = new HBox(8, folder, choose, filter, below);
        folderRow.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        note.setWrapText(true);
        note.getStyleClass().addAll("note", "code");
        getChildren().addAll(grid, options, folderRow, note);

        matchCase.setSelected(settings.is("find.case", false));
        wholeWord.setSelected(settings.is("find.word", false));
        dotAll.setSelected(settings.is("find.dot", false));
        below.setSelected(settings.is("find.below", true));
        folder.setText(settings.get("find.folder", ""));
        filter.setText(settings.get("find.filter", "*"));
        select(modes, modeOf(settings.get("find.mode", "PLAIN")));
        select(scopes, Scope.TEXT);

        wait.setOnFinished(e -> refresh());
        find.textProperty().addListener((o, was, now) -> jumpLater());
        replace.textProperty().addListener((o, was, now) -> later());
        for (CheckBox box : List.of(matchCase, wholeWord, dotAll)) {
            box.selectedProperty().addListener((o, was, now) -> jumpLater());
        }
        modes.selectedToggleProperty().addListener((o, was, now) -> keepOne(modes, was, now));
        scopes.selectedToggleProperty().addListener((o, was, now) -> keepOne(scopes, was, now));
        addEventFilter(
                KeyEvent.KEY_PRESSED,
                e -> {
                    if (e.getCode() == KeyCode.ESCAPE) {
                        close();
                        e.consume();
                    }
                });
        find.setOnKeyPressed(
                e -> {
                    if (e.getCode() == KeyCode.ENTER) {
                        if (isWide()) {
                            list();
                        } else {
                            next(!e.isShiftDown());
                        }
                        e.consume();
                    }
                });
        folder.setOnAction(e -> list());
        filter.setOnAction(e -> list());
        replace.setOnAction(e -> replaceOne());
        arrange();
        say("", false);
        setVisible(false);
        managedProperty().bind(visibleProperty());
    }

    private static Mode modeOf(String name) {
        try {
            return Mode.valueOf(name);
        } catch (IllegalArgumentException e) {
            return Mode.PLAIN;
        }
    }

    /** Whether more than one text is searched. */
    private boolean isWide() {
        return scope() == Scope.OPEN || scope() == Scope.FOLDER;
    }

    /** A field has one line and no tabs: what is pasted into it is written so that none gets lost. */
    private final class Field extends TextField {
        @Override
        public void paste() {
            String text = Clipboard.getSystemClipboard().getString();
            if (text == null || !put(this, text)) {
                super.paste();
            }
        }
    }

    /** Writes a text with tabs or line ends in place of what is selected. False if it has none. */
    boolean put(TextField field, String text) {
        String lines = text.replace("\r\n", "\n").replace('\r', '\n');
        lines = lines.endsWith("\n") ? lines.substring(0, lines.length() - 1) : lines;
        if (lines.chars().noneMatch(Character::isISOControl)) {
            return false;
        }
        if (mode() == Mode.PLAIN) {
            // What is there becomes longer by this, so the place is counted anew.
            var range = field.getSelection();
            int from = escaped(field.getText().substring(0, range.getStart())).length();
            int to = escaped(field.getText().substring(0, range.getEnd())).length();
            escapeAll();
            field.selectRange(from, to);
        }
        field.replaceSelection(
                mode() == Mode.ESCAPED ? escaped(lines) : controls(lines));
        return true;
    }

    /** From plain to escaped, without a change of what is meant. */
    private void escapeAll() {
        find.setText(escaped(find.getText()));
        replace.setText(escaped(replace.getText()));
        setMode(Mode.ESCAPED);
    }

    private static String escaped(String text) {
        return controls(text.replace("\\", "\\\\"));
    }

    private static String controls(String text) {
        StringBuilder out = new StringBuilder();
        for (char c : text.toCharArray()) {
            out.append(
                    c == '\n' ? "\\n"
                            : c == '\t' ? "\\t"
                                    : Character.isISOControl(c) ? "\\x%02X".formatted((int) c)
                                            : String.valueOf(c));
        }
        return out.toString();
    }

    /** {@code text} as an expression that matches just that. */
    private static String quoted(String text) {
        return controls(text.replaceAll("[\\\\.\\[\\]{}()*+?^$|]", "\\\\$0"));
    }

    private Field field(String key) {
        Field field = new Field();
        field.setPromptText(text(key));
        field.setAccessibleText(text(key));
        return field;
    }

    private static Button button(String key, Runnable action) {
        Button button = new Button(text(key));
        button.setMinWidth(Region.USE_PREF_SIZE);
        button.setOnAction(e -> action.run());
        return button;
    }

    private static ToggleButton toggle(ToggleGroup group, Object value, String key) {
        ToggleButton button = new ToggleButton(text(key));
        button.setMinWidth(Region.USE_PREF_SIZE);
        button.setUserData(value);
        button.setToggleGroup(group);
        return button;
    }

    private static void select(ToggleGroup group, Object value) {
        group.getToggles().stream()
                .filter(one -> one.getUserData() == value)
                .forEach(group::selectToggle);
    }

    private void keepOne(
            ToggleGroup group, javafx.scene.control.Toggle was, javafx.scene.control.Toggle now) {
        if (now == null) {
            group.selectToggle(was); // a second click does not switch it off
        } else {
            arrange();
        }
        if (group == scopes) {
            takeSelection();
            later();
        } else {
            jumpLater();
        }
    }

    /** Remembers what is selected, if that is where to search: the selection itself moves on. */
    private void takeSelection() {
        EditorTab tab = window.current();
        if (tab == null || tab.document() == null) {
            return;
        }
        Hit selected = tab.area().selected();
        if (scope() != Scope.SELECTION) {
            limit(tab.document(), null);
        } else if (!selected.isEmpty() && !selected.equals(own)) {
            limit(tab.document(), selected);
        }
    }

    private static void limit(Document document, Hit range) {
        if (!java.util.Objects.equals(document.scope, range)) {
            document.scope = range;
            document.painter.repaint();
        }
    }

    /** Something was selected in the text. Several lines are the new place to search in. */
    void selected(EditorTab tab) {
        if (!java.util.Objects.equals(tab.area().selected(), tab.document().painter.current())) {
            tab.document().painter.current(null); // the search frames it anew if it is a match
        }
        if (isVisible() && scope() == Scope.SELECTION) {
            Hit selected = tab.area().selected();
            if (selected.endLine() > selected.line() && !selected.equals(own)
                    && !selected.equals(tab.document().scope)) {
                limit(tab.document(), selected);
                later();
            }
        }
    }

    private void select(EditorTab tab, Hit hit) {
        own = hit;
        tab.area().select(hit);
    }

    Mode mode() {
        return (Mode) modes.getSelectedToggle().getUserData();
    }

    void setMode(Mode mode) {
        select(modes, mode);
    }

    Scope scope() {
        return (Scope) scopes.getSelectedToggle().getUserData();
    }

    private void arrange() {
        dotAll.setVisible(mode() == Mode.REGEX);
        dotAll.setManaged(mode() == Mode.REGEX);
        folderRow.setVisible(scope() == Scope.FOLDER);
        folderRow.setManaged(scope() == Scope.FOLDER);
        replaceOne.setDisable(isWide());
        previous.setDisable(isWide());
        next.setDisable(isWide());
    }

    /** The last texts, with a click or the arrow keys. */
    private Button history(TextField field, String key) {
        Button open = new Button("▾");
        open.setAccessibleText(text("find.history"));
        open.setTooltip(new Tooltip(text("find.history")));
        open.setFocusTraversable(false);
        open.setOnAction(
                e -> {
                    ContextMenu menu = new ContextMenu();
                    for (String old : settings.list("history." + key)) {
                        MenuItem item =
                                new MenuItem(old.length() > 80 ? old.substring(0, 80) + "…" : old);
                        item.setMnemonicParsing(false);
                        item.setOnAction(chosen -> field.setText(old));
                        menu.getItems().add(item);
                    }
                    if (!menu.getItems().isEmpty()) {
                        menu.show(field, Side.BOTTOM, 0, 0);
                    }
                });
        int[] at = {-1};
        field.addEventFilter(
                KeyEvent.KEY_PRESSED,
                e -> {
                    int step =
                            e.getCode() == KeyCode.UP ? 1 : e.getCode() == KeyCode.DOWN ? -1 : 0;
                    if (step == 0) {
                        at[0] = e.getCode().isModifierKey() ? at[0] : -1;
                        return;
                    }
                    List<String> old = settings.list("history." + key);
                    int next = at[0] + step;
                    if (next >= 0 && next < old.size()) {
                        at[0] = next;
                        field.setText(old.get(next));
                        field.end();
                    }
                    e.consume();
                });
        return open;
    }

    private void help(Button at) {
        String key = mode() == Mode.REGEX ? "help.regex" : mode() == Mode.ESCAPED ? "help.escaped" : "help.plain";
        Label words = new Label(text(key));
        words.getStyleClass().addAll("code", "help");
        CustomMenuItem item = new CustomMenuItem(words, true);
        item.getStyleClass().add("help-item");
        new ContextMenu(item).show(at, Side.TOP, 0, 0);
    }

    private void chooseFolder() {
        DirectoryChooser chooser = new DirectoryChooser();
        java.io.File now = new java.io.File(folder.getText());
        if (now.isDirectory()) {
            chooser.setInitialDirectory(now);
        }
        java.io.File chosen = chooser.showDialog(getScene().getWindow());
        if (chosen != null) {
            folder.setText(chosen.toString());
        }
    }

    /** Shows the panel, with the selected word to search for. */
    void open(Scope scope, boolean replacing) {
        EditorTab tab = window.current();
        if (tab != null && tab.area() != null) {
            Hit selected = tab.area().selected();
            // Several lines selected are where to search, unless they are the match found last.
            if (selected.line() != selected.endLine() && !selected.equals(own)) {
                scope = scope == Scope.TEXT ? Scope.SELECTION : scope;
            } else if (!selected.isEmpty() && selected.endColumn() - selected.column() < 10_000) {
                take(tab.document().text(selected), selected.equals(own));
            }
            if (folder.getText().isBlank() && tab.file() != null) {
                folder.setText(tab.file().toAbsolutePath().getParent().toString());
            }
        }
        boolean same = scope == scope();
        select(scopes, scope);
        if (same) {
            takeSelection();
        }
        setVisible(true);
        TextField first = replacing && !find.getText().isEmpty() ? replace : find;
        first.requestFocus();
        first.selectAll();
        jumpLater();
    }

    /** Puts the selected text into the field, written so that it is what is found. */
    private void take(String text, boolean found) {
        if (mode() == Mode.REGEX) {
            // A match of the expression that is there says nothing new.
            if (found || isMatch(text)) {
                return;
            }
            if (!find.getText().isEmpty()) {
                settings.remember("history.find", find.getText(), 20);
            }
            find.setText(quoted(text));
        } else {
            if (mode() == Mode.PLAIN && text.chars().anyMatch(Character::isISOControl)) {
                escapeAll();
            }
            find.setText(mode() == Mode.ESCAPED ? escaped(text) : text);
        }
    }

    /**
     * Whether {@code text} is a match of what is in the field, as the search sees it. This runs on the
     * window's thread, so an expression that would take long is given up: then it is no match.
     */
    private boolean isMatch(String text) {
        if (find.getText().isEmpty() || text.length() >= 1000) {
            return false;
        }
        try {
            return query().ready().pattern().matcher(new Brief(text)).matches();
        } catch (PatternSyntaxException | StackOverflowError | Brief.Enough e) {
            return false;
        }
    }

    /** A text that may be looked at only so often. */
    private record Brief(String text, int[] reads) implements CharSequence {
        private static final int MOST = 1_000_000;

        private static final class Enough extends RuntimeException {
            private static final long serialVersionUID = 1;

            Enough() {
                super(null, null, false, false);
            }
        }

        Brief(String text) {
            this(text, new int[1]);
        }

        @Override
        public char charAt(int index) {
            if (++reads[0] > MOST) {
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

    void close() {
        setVisible(false);
        quiet.cancel();
        slow.stop();
        stopCounting.setVisible(false);
        window.loadedTabs().forEach(one -> limit(one.document(), null));
        EditorTab tab = window.current();
        if (tab != null && tab.area() != null) {
            tab.document().painter.mark(null, List.of());
            tab.document().painter.current(null);
            tab.area().requestFocus();
        }
    }

    /** Searches anew in a moment and selects the first match from the caret on. */
    private void jumpLater() {
        jump = true;
        later();
    }

    /** Counts and marks anew in a moment: what is searched for or the text has changed. */
    void later() {
        if (isVisible()) {
            wait.playFromStart();
        }
    }

    private Query query() {
        return new Query(
                mode(), find.getText(), replace.getText(), matchCase.isSelected(),
                wholeWord.isSelected(), mode() == Mode.REGEX && dotAll.isSelected());
    }

    /** The search made ready, or null after saying what is wrong with it. */
    private Query.Ready ready() {
        if (find.getText().isEmpty()) {
            say("", false);
            return null;
        }
        try {
            return query().ready();
        } catch (PatternSyntaxException e) {
            String what = Texts.regex(e.getDescription());
            boolean replacement = e.getPattern().equals(replace.getText())
                    && !e.getPattern().equals(find.getText());
            int at = Math.clamp(e.getIndex() + 1, 1, e.getPattern().length() + 1);
            say(text(replacement ? "find.wrongReplacement" : "find.wrong", at, what), true);
            return null;
        } catch (StackOverflowError e) {
            say(text("error.deep"), true);
            return null;
        }
    }

    private void say(String words, boolean error) {
        note.setText(words);
        note.setManaged(!words.isEmpty());
        note.getStyleClass().remove("error");
        if (error) {
            note.getStyleClass().add("error");
            count.setText("");
        }
    }

    private void problem(Throwable problem) {
        String words = Work.explain(problem);
        if (words != null) {
            say(words, true);
        }
    }

    /** Counting takes a while: the number that is there belongs to the last search. */
    private void counting() {
        if (quiet.isBusy()) {
            count.setText(text("busy.find"));
            stopCounting.setVisible(true);
        }
    }

    private void stopCounting() {
        quiet.cancel();
        slow.stop();
        stopCounting.setVisible(false);
        count.setText(text("stopped"));
    }

    private record Looked(
            long count, long number, List<Hit> hits, Search.Preview preview, boolean here,
            Hit next) {}

    private void refresh() {
        EditorTab tab = window.current();
        if (!isVisible() || tab == null || tab.document() == null) {
            return;
        }
        if (tab.area().isComposing()) {
            later();
            return;
        }
        Document document = tab.document();
        Query.Ready query = ready();
        boolean jumping = jump && scope() == Scope.TEXT;
        jump = false;
        stopCounting.setVisible(false);
        slow.stop();
        if (query == null) {
            quiet.cancel();
            count.setText("");
            document.painter.mark(null, List.of());
            document.painter.current(null);
            return;
        }
        if (!query.spans()) {
            document.painter.mark(query.pattern(), List.of());
        }
        Snapshot text = document.snapshot();
        long version = document.version();
        Hit selected = tab.area().selected();
        Hit range = range(tab);
        if (range == null) {
            quiet.cancel();
            say(text("find.noSelection"), true);
            return;
        }
        slow.playFromStart();
        quiet.instead(
                (cancel, progress) -> {
                    Search search = new Search(text, query, cancel);
                    Search.Found found =
                            search.find(range, query.spans() ? MOST_MARKS : 0, share -> {});
                    Search.Preview preview =
                            selected.endLine() - selected.line() < 1000
                                    ? search.preview(selected, range)
                                    : null;
                    long number = 0;
                    if (preview != null && text.size() < 1_000_000) {
                        number = search.before(selected, range) + 1;
                    }
                    boolean here = preview != null;
                    Hit next = null;
                    if (!here && found.count() > 0) {
                        next = fromCaret(search, range, selected.line(), selected.column(), false);
                        next = next == null
                                ? search.next(range, range.line(), range.column(), false)
                                : next;
                        preview = next == null ? null : search.preview(next, range);
                    }
                    return new Looked(found.count(), number, found.hits(), preview, here, next);
                },
                looked -> {
                    slow.stop();
                    stopCounting.setVisible(false);
                    if (document.version() != version) {
                        later();
                        return;
                    }
                    if (query.spans()) {
                        document.painter.mark(null, looked.hits);
                    }
                    boolean still = tab == window.current() && selected.equals(tab.area().selected());
                    if (jumping && still && looked.next != null) {
                        // While typing, as in other editors: which match this is shows at once.
                        select(tab, looked.next);
                        refresh();
                        return;
                    }
                    document.painter.current(looked.here && still ? selected : null);
                    // With several texts the number of one of them would only mislead.
                    count.setText(
                            isWide() ? "" : looked.count == 0
                                    ? text("find.none")
                                    : looked.number > 0
                                            ? text("find.number", Texts.number(looked.number),
                                                    Texts.number(looked.count))
                                            : Texts.count("find.count", looked.count));
                    String words = looked.preview == null ? "" : describe(looked.preview);
                    if (query.spans() && looked.count > looked.hits.size()) {
                        words += (words.isEmpty() ? "" : "\n")
                                + text("find.marked", Texts.number(looked.hits.size()));
                    }
                    say(words, false);
                });
    }

    /** "1 = 17 · 2 = km → km=17" */
    private String describe(Search.Preview preview) {
        StringBuilder out = new StringBuilder();
        if (mode() == Mode.REGEX) {
            for (int i = 0; i < Math.min(9, preview.groups().size()); i++) {
                String group = preview.groups().get(i);
                out.append(i == 0 ? "" : "   ").append("$").append(i + 1).append(" = ")
                        .append(group == null ? "–" : brief(group));
            }
        }
        if (!replace.getText().isEmpty()) {
            out.append(out.isEmpty() ? "" : "\n").append(brief(preview.match())).append("  →  ")
                    .append(brief(preview.replacement()));
        }
        return out.toString();
    }

    private static String brief(String text) {
        String shown = text.length() > 120 ? text.substring(0, 120) + "…" : text;
        return shown.replace("\n", "⏎").replace("\t", "⇥");
    }

    private void remember() {
        settings.remember("history.find", find.getText(), 20);
        if (!replace.getText().isEmpty()) {
            settings.remember("history.replace", replace.getText(), 20);
        }
        settings.set("find.case", matchCase.isSelected());
        settings.set("find.word", wholeWord.isSelected());
        settings.set("find.dot", dotAll.isSelected());
        settings.set("find.below", below.isSelected());
        settings.set("find.folder", folder.getText());
        settings.set("find.filter", filter.getText());
        settings.set("find.mode", mode());
        settings.save();
    }

    /** Goes to the next match or the one before, around the end if need be. */
    void next(boolean forward) {
        EditorTab tab = window.current();
        Query.Ready query = ready();
        if (tab == null || tab.document() == null || query == null) {
            return;
        }
        remember();
        Hit from = tab.area().selected();
        next(tab, query, forward, from, from.isEmpty());
    }

    private void next(
            EditorTab tab, Query.Ready query, boolean forward, Hit from, boolean after) {
        Snapshot text = tab.document().snapshot();
        long version = tab.document().version();
        Hit range = range(tab);
        if (range == null) {
            say(text("find.noSelection"), true);
            return;
        }
        boolean[] around = {false};
        window.work.run(
                text("busy.find"),
                (cancel, progress) -> {
                    Search search = new Search(text, query, cancel);
                    Hit hit =
                            forward
                                    ? from.isEmpty()
                                            ? fromCaret(search, range, from.line(), from.column(), after)
                                            : search.next(range, from.endLine(), from.endColumn(), after)
                                    : search.previous(range, from.line(), from.column(), after);
                    if (hit == null) {
                        around[0] = true;
                        hit = forward
                                ? search.next(range, range.line(), range.column(), false)
                                : search.previous(range, range.endLine(), range.endColumn(), false);
                    }
                    return hit;
                },
                hit -> {
                    if (hit == null) {
                        count.setText(text("find.none"));
                        window.say(text("find.none"));
                    } else if (tab.document().version() == version) {
                        select(tab, hit);
                        window.say(around[0] ? text(forward ? "find.around" : "find.aroundBack") : "");
                        refresh();
                    }
                });
    }

    /**
     * The first match that does not begin before the caret, found from the start of its line: a
     * match found from the caret itself, such as "345" in "12345", would be none of those that are
     * counted and replaced. With {@code after} an empty match right at the caret is passed by.
     */
    private static Hit fromCaret(Search search, Hit range, int line, int column, boolean after) {
        int start = line == range.line() ? range.column() : 0;
        Hit hit = search.next(range, line, Math.min(start, column), false);
        while (hit != null && hit.line() == line
                && (hit.column() < column || after && hit.isEmpty() && hit.column() == column)) {
            hit = search.next(range, hit.endLine(), hit.endColumn(), hit.isEmpty());
        }
        return hit;
    }

    /** Replaces the selected match and goes to the next one. */
    private void replaceOne() {
        EditorTab tab = window.current();
        Query.Ready query = ready();
        if (tab == null || tab.document() == null || query == null || !tab.area().isEditable()
                || replaceOne.isDisable()) {
            return;
        }
        remember();
        Snapshot text = tab.document().snapshot();
        long version = tab.document().version();
        Hit selected = tab.area().selected();
        Hit range = range(tab);
        if (range == null) {
            say(text("find.noSelection"), true);
            return;
        }
        window.work.run(
                text("busy.find"),
                (cancel, progress) -> java.util.Optional.ofNullable(
                        new Search(text, query, cancel).preview(selected, range)),
                preview -> {
                    if (tab.document().version() != version || !tab.area().isEditable()) {
                        window.say(text("busy")); // something else is changing the text
                        return;
                    }
                    if (preview.isEmpty()) {
                        next(tab, query, true, new Hit(0, 0, selected.line(), selected.column()), false);
                        return;
                    }
                    tab.document().closeStep();
                    var end = tab.document().replace(selected, preview.get().replacement());
                    tab.document().closeStep();
                    // An empty match would be found at once again.
                    next(tab, query, true, new Hit(0, 0, end.index(), end.offset()), selected.isEmpty());
                });
    }

    /** The range to search, count, list or replace in; null if nothing was selected for it. */
    private Hit range(EditorTab tab) {
        // Closed, the panel keeps no selection to search in: F3 goes through all of the text then.
        if (scope() == Scope.SELECTION && isVisible()) {
            return tab.document().scope;
        }
        return new Hit(0, 0, tab.document().size() - 1, tab.document().line(tab.document().size() - 1).length());
    }

    void replaceAll() {
        Query.Ready query = ready();
        if (query == null) {
            return;
        }
        remember();
        switch (scope()) {
            case TEXT, SELECTION -> {
                EditorTab tab = window.current();
                if (tab == null || tab.document() == null) {
                    return;
                }
                if (range(tab) == null) {
                    say(text("find.noSelection"), true);
                    return;
                }
                replaceIn(List.of(tab), query, 0, 0, false);
            }
            case OPEN ->
                    window.loadAll(() -> replaceIn(window.loadedTabs(), query, 0, 0, false));
            case FOLDER -> window.loadAll(() -> folder(query, true));
        }
    }

    /** {@code skipped} if one of the texts could not be changed just then. */
    private void replaceIn(
            List<EditorTab> tabs, Query.Ready query, int at, long before, boolean skipped) {
        if (at == tabs.size()) {
            String words = Texts.count("find.replaced", before)
                    + (skipped ? ". " + text("find.skipped") : "");
            window.say(words);
            say(words, skipped);
            later();
            if (window.current() != null && window.current().area() != null) {
                window.current().area().requestFocus(); // so that undo means the text
            }
            return;
        }
        EditorTab tab = tabs.get(at);
        Document document = tab.document();
        if (!tab.area().isEditable()) {
            replaceIn(tabs, query, at + 1, before, true);
            return;
        }
        boolean[] went = {false};
        Hit range = range(tab);
        boolean selection = scope() == Scope.SELECTION;
        window.change(
                tab, text("busy.replace"),
                (text, cancel, progress) -> new Search(text, query, cancel).replace(range, progress),
                done -> {
                    if (done.count() > 0) {
                        int line = tab.area().selected().line();
                        document.apply(0, document.size(), done.text().lines());
                        if (selection) {
                            limit(document, done.range());
                            select(tab, done.range());
                        } else {
                            tab.area().select(Document.at(Math.min(line, document.size() - 1), 0));
                        }
                    }
                    went[0] = true;
                    replaceIn(tabs, query, at + 1, before + done.count(), skipped);
                },
                () -> {
                    if (!went[0]) { // cancelled, failed, or changed meanwhile: said what was done
                        replaceIn(tabs, query, tabs.size(), before, true);
                    }
                });
    }

    /** Lists all matches below the text. */
    void list() {
        Query.Ready query = ready();
        if (query == null) {
            return;
        }
        remember();
        switch (scope()) {
            case FOLDER -> window.loadAll(() -> folder(query, false));
            case OPEN -> window.loadAll(() -> list(query));
            default -> list(query);
        }
    }

    private void list(Query.Ready query) {
        EditorTab current = window.current();
        List<EditorTab> tabs =
                scope() == Scope.OPEN
                        ? window.loadedTabs()
                        : current == null || current.document() == null
                                ? List.of()
                                : List.of(current);
        if (tabs.stream().anyMatch(tab -> range(tab) == null)) {
            say(text("find.noSelection"), true);
            return;
        }
        record Part(EditorTab tab, Snapshot text, Hit range) {}
        List<Part> parts =
                tabs.stream().map(t -> new Part(t, t.document().snapshot(), range(t))).toList();
        window.work.run(
                text("busy.find"),
                (cancel, progress) -> {
                    Results.Collector all = new Results.Collector();
                    for (Part part : parts) {
                        var found = new Search(part.text, query, cancel)
                                .find(part.range, all.room(), progress);
                        all.add(part.tab.document().title(), null, part.tab, part.text, found, cancel);
                    }
                    return all;
                },
                window::showResults);
    }

    private void noFolder() {
        say(text("find.noFolder"), true);
        folder.requestFocus();
    }

    private void folder(Query.Ready query, boolean replacing) {
        Path start;
        try {
            start = Path.of(folder.getText().strip());
        } catch (java.nio.file.InvalidPathException e) {
            start = null;
        }
        if (start == null || folder.getText().isBlank()) {
            noFolder();
            return;
        }
        Path where = start;
        String patterns = filter.getText();
        boolean deeper = below.isSelected();
        record Open(Path file, EditorTab tab, Snapshot text) {}
        List<Open> open = new ArrayList<>();
        for (EditorTab tab : window.editorTabs()) {
            if (tab.file() != null) {
                open.add(new Open(tab.file(), tab, tab.document() == null ? null : tab.document().snapshot()));
            }
        }
        FolderSearch[] made = {null};
        window.work.run(
                text("busy.folder"),
                (cancel, progress) -> {
                    // Asked here, not on the window's thread: the folder may be on a slow drive.
                    if (!java.nio.file.Files.isDirectory(where)) {
                        return null;
                    }
                    made[0] = new FolderSearch(where, patterns, deeper, query);
                    for (Open one : open) {
                        if (one.text() != null) {
                            made[0].open(one.file(), one.tab(), one.text());
                        } else {
                            made[0].notReady(one.file());
                        }
                    }
                    return made[0].find(cancel, progress);
                },
                found -> {
                    if (found == null) {
                        noFolder();
                        return;
                    }
                    FolderSearch search = made[0];
                    window.showResults(found);
                    if (replacing && found.count() > 0) {
                        window.replaceInFiles(search, found, query);
                    }
                });
    }
}
