package de.schliweb.notepadfx.ui;

import static de.schliweb.notepadfx.ui.Texts.text;

import de.schliweb.notepadfx.core.Cancel;
import de.schliweb.notepadfx.core.Encoding;
import de.schliweb.notepadfx.core.Eol;
import de.schliweb.notepadfx.core.FormatException;
import de.schliweb.notepadfx.core.Json;
import de.schliweb.notepadfx.core.Language;
import de.schliweb.notepadfx.core.LineOps;
import de.schliweb.notepadfx.core.Query;
import de.schliweb.notepadfx.core.Search.Hit;
import de.schliweb.notepadfx.core.Snapshot;
import de.schliweb.notepadfx.core.Tail;
import de.schliweb.notepadfx.core.TextFile;
import de.schliweb.notepadfx.core.Xml;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import javafx.animation.Animation;
import javafx.animation.PauseTransition;
import javafx.application.ColorScheme;
import javafx.application.Platform;
import javafx.css.PseudoClass;
import javafx.geometry.Orientation;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.RadioMenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.TextInputDialog;
import javafx.scene.control.ToggleGroup;
import javafx.scene.input.DragEvent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.ScrollEvent;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.text.Font;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.Duration;

/** The app's only window. */
final class MainWindow {

    private static final boolean MAC =
            System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT).contains("mac");

    /** A text that is changed in the background as a whole. */
    interface Change<T> {
        T make(Snapshot text, Cancel cancel, TextFile.Progress progress) throws Exception;
    }

    final Stage stage;
    final Work work = new Work("work", this::failed);

    /** Keeps copies of what is not saved. */
    private final Work keeper = new Work("keep", this::notKept);

    /** Whether what is not saved was put away the last time. */
    private boolean kept = true;

    private final Settings settings;
    private final TabPane tabs = new TabPane();
    private final SplitPane split = new SplitPane();
    private final FindPanel find;
    private final Results results;
    private final BorderPane root = new BorderPane();
    private final Label message = new Label();
    private final Label place = new Label();
    private final MenuButton languages = new MenuButton();
    private final MenuButton encodings = new MenuButton();
    private final MenuButton eols = new MenuButton();
    private final Menu recent = new Menu(text("menu.recent"));
    private final Label failure = new Label();

    /** Files that are being read, and what is to happen with each of them then. */
    private final Map<Path, List<Consumer<EditorTab>>> opening = new HashMap<>();

    /** The text whose format is being looked at, to show where it goes wrong. */
    private EditorTab formatting;

    private final Deque<Session.Entry> closed = new ArrayDeque<>();
    private final PauseTransition keepLater = new PauseTransition(Duration.seconds(3));
    private final PauseTransition lookAgain = new PauseTransition(Duration.seconds(1));
    private final PauseTransition watchAgain = new PauseTransition(Duration.millis(500));
    private final Work watcher = new Work("watch", this::notWatched);
    private final ToggleButton watchButton = new ToggleButton();
    private final CheckMenuItem watchItem = new CheckMenuItem(text("menu.watch"));
    private final PauseTransition wordLater = new PauseTransition(Duration.millis(250));
    private int newNumber = 1;
    private boolean quitting;
    private boolean stopped;
    private boolean asking;

    MainWindow(Stage stage, Settings settings) {
        this.stage = stage;
        this.settings = settings;
        find = new FindPanel(this, settings);
        results = new Results(this::open, this::closeResults);
        tabs.setTabDragPolicy(TabPane.TabDragPolicy.REORDER);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.ALL_TABS);
        split.setOrientation(Orientation.VERTICAL);
        split.getItems().add(tabs);
        root.setTop(menus());
        root.setCenter(split);
        root.setBottom(new VBox(find, statusBar()));
        root.getStyleClass().add("window");
        Scene scene = new Scene(root, settings.number("width", 1100, 400, 10_000),
                settings.number("height", 760, 300, 10_000));
        scene.getStylesheets().add(MainWindow.class.getResource("app.css").toExternalForm());
        scene.addEventFilter(DragEvent.DRAG_OVER, e -> {
            if (e.getDragboard().hasFiles()) {
                e.acceptTransferModes(TransferMode.COPY);
                e.consume();
            }
        });
        scene.addEventFilter(DragEvent.DRAG_DROPPED, e -> {
            if (e.getDragboard().hasFiles()) {
                open(e.getDragboard().getFiles().stream().map(File::toPath).toList());
                e.setDropCompleted(true);
                e.consume();
            }
        });
        scene.addEventFilter(KeyEvent.KEY_PRESSED, this::key);
        scene.addEventFilter(
                ScrollEvent.SCROLL,
                e -> {
                    if (!MAC && e.isControlDown() && e.getDeltaY() != 0) {
                        zoom(e.getDeltaY() > 0 ? 1 : -1);
                        e.consume();
                    }
                });
        stage.setScene(scene);
        styleCode();
        stage.setTitle("NotepadFX");
        stage.setOnCloseRequest(
                e -> {
                    e.consume();
                    quit();
                });
        stage.focusedProperty()
                .addListener(
                        (o, was, now) -> {
                            if (now) {
                                lookForChanges();
                            } else {
                                keep();
                            }
                        });
        tabs.getSelectionModel()
                .selectedItemProperty()
                .addListener(
                        (o, was, now) -> {
                            if (was instanceof EditorTab tab && tab.document() != null) {
                                tab.document().painter.mark(null, List.of());
                                tab.document().painter.current(null);
                            }
                            say("");
                            if (now instanceof CompareTab compare) {
                                find.setVisible(false); // there is nothing to search in
                                Platform.runLater(compare::focus);
                            }
                            if (now instanceof EditorTab tab) {
                                load(tab);
                                focus(tab);
                            }
                            refresh();
                            find.later();
                        });
        keepLater.setOnFinished(e -> keep());
        wordLater.setOnFinished(e -> markWord());
        Platform.getPreferences().colorSchemeProperty().addListener((o, was, now) -> theme());
        theme();
        say("");
    }

    private void closeResults() {
        split.getItems().remove(results);
        focus();
    }

    /** Keys that no menu entry can have: they differ between keyboards, or a field would take them. */
    private void key(KeyEvent e) {
        boolean plain = !e.isAltDown() && !e.isShiftDown();
        switch (e.getCode()) {
            case TAB -> {
                if (e.isControlDown() && !e.isAltDown() && !e.isMetaDown()) {
                    step(e.isShiftDown() ? -1 : 1);
                    e.consume();
                }
            }
            case H -> {
                // In a text field it would delete a character.
                if (!MAC && e.isControlDown() && plain) {
                    openFind(FindPanel.Scope.TEXT, true);
                    e.consume();
                }
            }
            case EQUALS, ADD -> {
                if (e.isShortcutDown() && !e.isAltDown()) {
                    zoom(1);
                    e.consume();
                }
            }
            case SUBTRACT -> {
                if (e.isShortcutDown() && plain) {
                    zoom(-1);
                    e.consume();
                }
            }
            case NUMPAD0 -> {
                if (e.isShortcutDown() && plain) {
                    zoom(0);
                    e.consume();
                }
            }
            case DIGIT7, DIVIDE -> { // where / is on a German keyboard, and on the block of digits
                if (e.isShortcutDown() && !e.isAltDown()
                        && (e.getCode() == KeyCode.DIVIDE || e.isShiftDown())) {
                    comment();
                    e.consume();
                }
            }
            case ESCAPE -> {
                boolean inText = stage.getScene().getFocusOwner() instanceof EditorArea area
                        && !area.isComposing();
                if (inText && find.isVisible()) {
                    find.close();
                    e.consume();
                } else if (inText && split.getItems().contains(results)) {
                    closeResults();
                    e.consume();
                }
            }
            default -> {}
        }
    }

    private void openFind(FindPanel.Scope scope, boolean replacing) {
        if (compared() != null) {
            say(text("compare.noFind"));
        } else {
            find.open(scope, replacing);
        }
    }

    /** The comparison being looked at, or null. */
    private CompareTab compared() {
        return tabs.getSelectionModel().getSelectedItem() instanceof CompareTab compare
                ? compare
                : null;
    }

    FindPanel find() {
        return find;
    }

    // ---- Menus

    private MenuItem item(String key, String keys, Runnable action) {
        MenuItem item = new MenuItem(text("menu." + key));
        if (keys != null) {
            item.setAccelerator(KeyCombination.valueOf(keys));
        }
        item.setOnAction(e -> action.run());
        return item;
    }

    private static Menu menu(String key, MenuItem... items) {
        Menu menu = new Menu(text("menu." + key));
        menu.getItems().addAll(items);
        return menu;
    }

    private static MenuItem line() {
        return new SeparatorMenuItem();
    }

    private MenuBar menus() {
        Menu file =
                menu(
                        "file",
                        item("new", "Shortcut+N", this::newText),
                        item("open", "Shortcut+O", this::chooseAndOpen),
                        recent,
                        line(),
                        item("save", "Shortcut+S", this::saveCurrent),
                        item("saveAs", "Shortcut+Shift+S",
                                () -> ifCurrent(tab -> save(tab, true, () -> {}))),
                        item("reload", null, () -> ifCurrent(tab -> reload(tab, null, true))),
                        line(),
                        item("close", "Shortcut+W", this::closeCurrent),
                        item("reopen", "Shortcut+Shift+T", this::reopen));
        if (FileTypes.HERE != null) {
            file.getItems().addAll(line(), item("fileTypes", null, this::chooseFileTypes));
        }
        file.getItems().addAll(line(), item("quit", MAC ? null : "Shortcut+Q", this::quit));
        file.setOnShowing(e -> fillRecent());
        fillRecent();
        Menu edit =
                menu(
                        "edit",
                        item("undo", "Shortcut+Z", () -> {
                            if (compared() == null) {
                                edit(EditorArea::undoStep, TextInputControl::undo);
                            } else {
                                compared().undo(true);
                            }
                        }),
                        item("redo", MAC ? "Shortcut+Shift+Z" : "Shortcut+Y",
                                () -> {
                                    if (compared() == null) {
                                        edit(EditorArea::redoStep, TextInputControl::redo);
                                    } else {
                                        compared().undo(false);
                                    }
                                }),
                        line(),
                        item("cut", "Shortcut+X", () -> edit(EditorArea::cutSelection, TextInputControl::cut)),
                        item("copy", "Shortcut+C", () -> {
                            if (compared() == null) {
                                edit(EditorArea::copySelection, TextInputControl::copy);
                            } else {
                                compared().copy();
                            }
                        }),
                        item("paste", "Shortcut+V", () -> edit(EditorArea::pasteText, TextInputControl::paste)),
                        item("selectAll", "Shortcut+A", () -> {
                            if (compared() == null) {
                                edit(EditorArea::selectAll, TextInputControl::selectAll);
                            } else {
                                compared().selectAll();
                            }
                        }),
                        line(),
                        item("upper", "Shortcut+Shift+U",
                                () -> changeSelection(t -> t.toUpperCase(java.util.Locale.getDefault()))),
                        item("lower", "Shortcut+U",
                                () -> changeSelection(t -> t.toLowerCase(java.util.Locale.getDefault()))),
                        item("comment", "Shortcut+Slash", this::comment));
        Menu search =
                menu(
                        "search",
                        item("find", "Shortcut+F", () -> openFind(FindPanel.Scope.TEXT, false)),
                        item("replace", MAC ? "Shortcut+Alt+F" : "Shortcut+H",
                                () -> openFind(FindPanel.Scope.TEXT, true)),
                        item("findFiles", "Shortcut+Shift+F",
                                () -> openFind(FindPanel.Scope.FOLDER, false)),
                        line(),
                        item("next", MAC ? "Shortcut+G" : "F3", () -> goNext(true)),
                        item("previous", MAC ? "Shortcut+Shift+G" : "Shift+F3", () -> goNext(false)),
                        line(),
                        item("goTo", MAC ? "Shortcut+L" : "Shortcut+G", this::goToLine));
        Menu lines =
                menu(
                        "lines",
                        item("duplicate", "Shortcut+D", this::duplicate),
                        item("delete", "Shortcut+Shift+K", this::deleteLines),
                        item("up", MAC ? "Ctrl+Shift+Up" : "Ctrl+Shift+Up", () -> move(-1)),
                        item("down", MAC ? "Ctrl+Shift+Down" : "Ctrl+Shift+Down", () -> move(1)),
                        item("join", "Shortcut+J", () -> lines(LineOps.JOIN, Lines.NEXT_TOO)),
                        line(),
                        item("sort", null, () -> lines(LineOps.SORT, Lines.SEVERAL)),
                        item("sortDown", null, () -> lines(LineOps.SORT_DOWN, Lines.SEVERAL)),
                        item("sortWords", null, () -> lines(LineOps.SORT_WORDS, Lines.SEVERAL)),
                        item("sortNumbers", null, () -> lines(LineOps.SORT_NUMBERS, Lines.SEVERAL)),
                        item("reverse", null, () -> lines(LineOps.REVERSE, Lines.SEVERAL)),
                        line(),
                        item("unique", null, () -> lines(LineOps.UNIQUE, Lines.SEVERAL)),
                        item("uniqueNeighbours", null, () -> lines(LineOps.UNIQUE_NEIGHBOURS, Lines.SEVERAL)),
                        item("removeEmpty", null, () -> lines(LineOps.REMOVE_EMPTY, Lines.ANY)),
                        line(),
                        item("trimEnd", null, () -> lines(LineOps.TRIM_END, Lines.ANY)),
                        item("trim", null, () -> lines(LineOps.TRIM, Lines.ANY)),
                        item("toSpaces", null,
                                () -> lines(LineOps.each(l -> LineOps.tabsToSpaces(l, settings.tabWidth())), Lines.ANY)),
                        item("toTabs", null,
                                () -> lines(LineOps.each(l -> LineOps.spacesToTabs(l, settings.tabWidth())), Lines.ANY)));
        Menu tools =
                menu(
                        "tools",
                        item("pretty", "Shortcut+Shift+P", () -> format(true)),
                        item("minify", null, () -> format(false)),
                        line(),
                        item("compareTabs", "Shortcut+Shift+D", this::compareTabs),
                        item("compareFile", null, this::compareFile),
                        item("compareSaved", null, this::compareSaved));
        CheckMenuItem wrap = check("wrap", false, on -> forAreas(area -> area.setWrapText(on)));
        Menu tabWidth = new Menu(text("menu.tabWidth"));
        ToggleGroup widths = new ToggleGroup();
        for (int width : new int[] {2, 3, 4, 8}) {
            RadioMenuItem one = new RadioMenuItem(String.valueOf(width));
            one.setToggleGroup(widths);
            one.setSelected(width == settings.tabWidth());
            one.setOnAction(
                    e -> {
                        settings.set("tabWidth", width);
                        settings.save();
                        forAreas(area -> area.setTabSize(width));
                    });
            tabWidth.getItems().add(one);
        }
        tabWidth.getItems().addAll(line(), check("spaces", true, on -> {}));
        Menu looks = new Menu(text("menu.looks"));
        ToggleGroup themes = new ToggleGroup();
        for (String one : List.of("system", "light", "dark")) {
            RadioMenuItem item = new RadioMenuItem(text("menu.looks." + one));
            item.setToggleGroup(themes);
            item.setSelected(settings.get("looks", "system").equals(one));
            item.setOnAction(
                    e -> {
                        settings.set("looks", one);
                        settings.save();
                        theme();
                    });
            looks.getItems().add(item);
        }
        watchItem.setOnAction(e -> toggleWatch());
        Menu view =
                menu(
                        "view",
                        wrap,
                        tabWidth,
                        looks,
                        line(),
                        watchItem,
                        line(),
                        item("larger", "Shortcut+Plus", () -> zoom(1)),
                        item("smaller", "Shortcut+Minus", () -> zoom(-1)),
                        item("usual", "Shortcut+0", () -> zoom(0)),
                        line(),
                        item("nextTab", "Ctrl+Tab", () -> step(1)),
                        item("previousTab", "Ctrl+Shift+Tab", () -> step(-1)));
        Menu encoding = new Menu(text("status.encoding"));
        encoding.getItems().setAll(encodingItems());
        Menu eol = new Menu(text("status.eol"));
        eol.getItems().setAll(eolItems());
        Menu language = new Menu(text("status.language"));
        language.getItems().setAll(languageItems());
        Menu format = menu("format", encoding, eol, language);
        format.setOnShowing(
                e -> encoding.getItems().getFirst()
                        .setDisable(current() == null || current().file() == null));
        MenuBar bar = new MenuBar(file, edit, search, lines, tools, format, view);
        bar.setUseSystemMenuBar(true);
        return bar;
    }

    private CheckMenuItem check(String key, boolean usual, Consumer<Boolean> action) {
        CheckMenuItem item = new CheckMenuItem(text("menu." + key));
        item.setSelected(settings.is(key, usual));
        item.setOnAction(
                e -> {
                    settings.set(key, item.isSelected());
                    settings.save();
                    action.accept(item.isSelected());
                });
        return item;
    }

    private void fillRecent() {
        recent.getItems().clear();
        for (String one : settings.list("recent")) {
            MenuItem item = new MenuItem(one);
            item.setMnemonicParsing(false);
            item.setOnAction(e -> open(List.of(Path.of(one))));
            recent.getItems().add(item);
        }
        recent.setDisable(recent.getItems().isEmpty());
    }

    private HBox statusBar() {
        ProgressBar progress = new ProgressBar();
        progress.progressProperty().bind(work.shareProperty());
        Button stop = new Button(text("stop"));
        stop.setOnAction(e -> work.cancel());
        Label doing = new Label();
        doing.textProperty().bind(work.labelProperty());
        HBox busy = new HBox(8, doing, progress, stop);
        busy.setVisible(false);
        busy.setManaged(false);
        // What is done at once need not flash up.
        PauseTransition soon = new PauseTransition(Duration.millis(300));
        soon.setOnFinished(e -> {
            busy.setVisible(work.isBusy());
            busy.setManaged(work.isBusy());
        });
        lookAgain.setOnFinished(e -> lookForChanges());
        watchAgain.setOnFinished(e -> lookAtWatched());
        work.labelProperty()
                .addListener(
                        (o, was, now) -> {
                            if (now == null) {
                                soon.stop();
                                busy.setVisible(false);
                                busy.setManaged(false);
                            } else if (was == null) {
                                soon.playFromStart();
                            }
                        });
        Region space = new Region();
        HBox.setHgrow(space, Priority.ALWAYS);
        languages.getItems().setAll(languageItems());
        eols.getItems().setAll(eolItems());
        encodings.getItems().setAll(encodingItems());
        failure.getStyleClass().add("failure");
        message.getStyleClass().add("message");
        failure.managedProperty().bind(failure.textProperty().isNotEmpty());
        languages.setTooltip(new javafx.scene.control.Tooltip(text("status.language")));
        encodings.setTooltip(new javafx.scene.control.Tooltip(text("status.encoding")));
        eols.setTooltip(new javafx.scene.control.Tooltip(text("status.eol")));
        Region eye = new Region();
        eye.getStyleClass().add("watching");
        watchButton.setGraphic(eye);
        watchButton.setTooltip(new javafx.scene.control.Tooltip(text("menu.watch")));
        watchButton.setAccessibleText(text("menu.watch"));
        watchButton.setFocusTraversable(false);
        watchButton.setOnAction(e -> toggleWatch());
        watchButton.managedProperty().bind(watchButton.visibleProperty());
        HBox bar = new HBox(10, failure, message, busy, space, watchButton, place, languages, encodings, eols);
        bar.getStyleClass().add("status");
        HBox.setHgrow(message, Priority.SOMETIMES);
        message.setMinWidth(0);
        for (Region one : List.of(place, languages, encodings, eols)) {
            one.setMinWidth(Region.USE_PREF_SIZE);
        }
        return bar;
    }

    private List<MenuItem> languageItems() {
        List<MenuItem> items = new ArrayList<>();
        for (Language one : Language.values()) {
            MenuItem item = new MenuItem(one.label);
            item.setOnAction(e -> ifCurrent(tab -> tab.document().setLanguage(one)));
            items.add(item);
        }
        return items;
    }

    private List<MenuItem> eolItems() {
        List<MenuItem> items = new ArrayList<>();
        for (Eol one : Eol.values()) {
            MenuItem item = new MenuItem(text("eol." + one));
            item.setOnAction(
                    e -> ifCurrent(tab -> convert(tab, tab.document().encoding, one)));
            items.add(item);
        }
        return items;
    }

    /** Writes the text in another encoding or with other line ends from now on; not while watched. */
    private void convert(EditorTab tab, Encoding encoding, Eol eol) {
        if (tab.watching != null) {
            say(text("watch.readOnly"));
            return;
        }
        tab.document().setFormat(encoding, eol);
    }

    /** Whether the file of {@code document} is being watched: then its text is the file's. */
    boolean watched(Document document) {
        return editorTabs().stream().anyMatch(one -> one.watching != null && one.document() == document);
    }

    private List<MenuItem> encodingItems() {
        Menu again = new Menu(text("encoding.read"));
        Menu convert = new Menu(text("encoding.write"));
        for (Menu menu : List.of(again, convert)) {
            List<Encoding> all = new ArrayList<>(Encoding.UNICODE);
            all.addAll(Encoding.OTHERS);
            for (Encoding one : all) {
                if (menu == again && one.equals(Encoding.UTF8_MARK)) {
                    continue; // whether there is a mark, the file says
                }
                if (one.equals(Encoding.OTHERS.getFirst())) {
                    menu.getItems().add(line());
                }
                MenuItem item = new MenuItem(one.label());
                item.setOnAction(
                        e ->
                                ifCurrent(
                                        tab -> {
                                            if (menu == again) {
                                                reload(tab, one, true);
                                            } else {
                                                convert(tab, one, tab.document().eol);
                                            }
                                        }));
                menu.getItems().add(item);
            }
        }
        return List.of(again, convert);
    }

    // ---- What is there

    /** The text being looked at, or null. */
    EditorTab current() {
        return tabs.getSelectionModel().getSelectedItem() instanceof EditorTab tab ? tab : null;
    }

    private void ifCurrent(Consumer<EditorTab> action) {
        EditorTab tab = current();
        if (tab != null && tab.document() != null) {
            action.accept(tab);
        } else if (compared() != null) {
            say(text("compare.notHere"));
        }
    }

    /** Edits the text, or the field that is being typed in. */
    private void edit(Consumer<EditorArea> inText, Consumer<TextInputControl> inField) {
        javafx.scene.Node owner = stage.getScene().getFocusOwner();
        if (owner instanceof TextInputControl field) {
            inField.accept(field);
        } else if (!within(owner, find)) {
            // Not on a check box or button of the find panel: the text there is not what is in mind.
            ifCurrent(tab -> inText.accept(tab.area()));
        }
    }

    private static boolean within(javafx.scene.Node node, javafx.scene.Node ancestor) {
        for (javafx.scene.Node one = node; one != null; one = one.getParent()) {
            if (one == ancestor) {
                return true;
            }
        }
        return false;
    }

    List<EditorTab> editorTabs() {
        return tabs.getTabs().stream()
                .filter(EditorTab.class::isInstance)
                .map(EditorTab.class::cast)
                .toList();
    }

    List<EditorTab> loadedTabs() {
        return editorTabs().stream().filter(tab -> tab.document() != null).toList();
    }

    boolean has(Document document) {
        return document != null && loadedTabs().stream().anyMatch(t -> t.document() == document);
    }

    /** The tab with {@code document}, or null. */
    EditorTab tabOf(Document document) {
        return loadedTabs().stream().filter(t -> t.document() == document).findFirst().orElse(null);
    }

    /** Reads what is still waiting since the start, and then goes on. */
    void loadAll(Runnable then) {
        boolean waiting = false;
        for (EditorTab tab : editorTabs()) {
            if (tab.document() == null) {
                waiting = true;
                load(tab);
            }
        }
        if (waiting) {
            // One thing after another is done, so this comes after the last text.
            work.run(text("busy.find"), (cancel, progress) -> null, done -> then.run());
        } else {
            then.run();
        }
    }

    private void forAreas(Consumer<EditorArea> action) {
        loadedTabs().forEach(tab -> action.accept(tab.area()));
    }

    Font font() {
        String family =
                List.of("JetBrains Mono", "Menlo", "Consolas", "DejaVu Sans Mono", "Liberation Mono")
                        .stream()
                        .filter(one -> Font.getFamilies().contains(one))
                        .findFirst()
                        .orElse("Monospaced");
        return Font.font(family, settings.number("fontSize", 13, 6, 48));
    }

    /** The font as a style, as one set in any other way gives way to the window's. */
    String codeStyle() {
        Font font = font();
        return "-fx-font-family: \"" + font.getFamily() + "\"; -fx-font-size: " + font.getSize() + "px;";
    }

    /** Which font there is and its size differ, so this part of the style sheet is written here. */
    private void styleCode() {
        Font font = font();
        String family = "-fx-font-family: \"" + font.getFamily() + "\";";
        String css =
                ".code { " + family + " }\n.code-area Text { " + family
                        + " -fx-font-size: " + font.getSize() + "px; }";
        List<String> sheets = stage.getScene().getStylesheets();
        while (sheets.size() > 1) {
            sheets.removeLast();
        }
        sheets.add(
                "data:text/css;base64,"
                        + java.util.Base64.getEncoder()
                                .encodeToString(
                                        css.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    private void zoom(int step) {
        settings.set("fontSize", step == 0 ? 13 : settings.number("fontSize", 13, 6, 48) + step);
        settings.save();
        styleCode();
        for (Tab tab : tabs.getTabs()) {
            if (tab instanceof CompareTab compare) {
                compare.restyle();
            }
        }
        forAreas(area -> area.setStyle(codeStyle()));
    }

    boolean isDark() {
        String looks = settings.get("looks", "system");
        return looks.equals("system")
                ? Platform.getPreferences().getColorScheme() == ColorScheme.DARK
                : looks.equals("dark");
    }

    private void theme() {
        root.pseudoClassStateChanged(PseudoClass.getPseudoClass("dark"), isDark());
        // Lines already drawn keep their colours otherwise.
        Platform.runLater(
                () -> {
                    loadedTabs().forEach(tab -> tab.document().painter.repaint());
                    for (Tab tab : tabs.getTabs()) {
                        if (tab instanceof CompareTab compare) {
                            compare.restyle();
                        }
                    }
                });
    }

    private void step(int by) {
        int size = tabs.getTabs().size();
        if (size > 0) {
            int at = tabs.getSelectionModel().getSelectedIndex();
            tabs.getSelectionModel().select(Math.floorMod(at + by, size));
            focus();
        }
    }

    void say(String words) {
        say(words, false);
    }

    private void say(String words, boolean error) {
        message.setText(words);
        message.getStyleClass().remove("error");
        if (error) {
            message.getStyleClass().add("error");
        }
    }

    void failed(Throwable problem) {
        if (problem instanceof FormatException wrong) {
            showMistake(wrong);
            return;
        }
        String words = Work.explain(problem);
        if (words == null) {
            say(text("stopped"));
        } else {
            ask(Alert.AlertType.ERROR, words, ButtonType.OK);
        }
    }

    private void showMistake(FormatException wrong) {
        EditorTab tab = formatting;
        if (tab != null && tab.document() != null && tabs.getTabs().contains(tab)) {
            tabs.getSelectionModel().select(tab);
            int at = Math.clamp(wrong.line, 0, tab.document().size() - 1);
            String line = tab.document().line(at);
            int from = Math.min(wrong.column, line.length());
            int to = from < line.length() ? line.offsetByCodePoints(from, 1) : from;
            // The caret at its start, so that the status names the same column as the message.
            tab.area().select(Document.at(at, to), Document.at(at, from));
            focus(tab);
        }
        say(text("format." + wrong.reason, wrong.line + 1, wrong.column + 1, wrong.what), true);
    }

    private ButtonType ask(Alert.AlertType type, String words, ButtonType... buttons) {
        return answers == null ? showAlert(type, words, buttons) : answers.apply(words, buttons);
    }

    /** For trial runs, which cannot click on a dialog. */
    java.util.function.BiFunction<String, ButtonType[], ButtonType> answers;

    /** For trial runs: the file to save to, in place of the system's dialog, which they cannot use. */
    java.util.function.Function<FileChooser, File> savesTo;

    private ButtonType showAlert(Alert.AlertType type, String words, ButtonType... buttons) {
        Alert alert = new Alert(type, words, buttons);
        alert.setHeaderText(null);
        alert.setTitle("NotepadFX");
        if (stage.isShowing()) {
            alert.initOwner(stage);
        }
        alert.getDialogPane().setMinHeight(Region.USE_PREF_SIZE);
        dress(alert);
        return alert.showAndWait().orElse(ButtonType.CANCEL);
    }

    /** Gives a dialog the window's look, dark as well. */
    void dress(javafx.scene.control.Dialog<?> dialog) {
        var pane = dialog.getDialogPane();
        pane.getStylesheets().setAll(stage.getScene().getStylesheets());
        if (!pane.getStyleClass().contains("window")) {
            pane.getStyleClass().add("window");
        }
        pane.pseudoClassStateChanged(PseudoClass.getPseudoClass("dark"), isDark());
    }

    /** Which files a double click opens here. */
    private void chooseFileTypes() {
        if (!FileTypes.HERE.canSet()) { // Windows leaves that to the person
            if (ask(Alert.AlertType.INFORMATION, text("fileTypes.windows"),
                    choice("fileTypes.settings", ButtonBar.ButtonData.OK_DONE), ButtonType.CANCEL)
                    .getButtonData() == ButtonBar.ButtonData.OK_DONE) {
                work.run(null, (cancel, progress) -> FileTypes.HERE.showSettings(), done -> {});
            }
            return;
        }
        work.run(text("busy.fileTypes"), (cancel, progress) -> FileTypes.HERE.ours(),
                ours -> {
                    FileTypesDialog dialog = new FileTypesDialog(
                            settings.is("fileTypes", false) ? ours : EnumSet.allOf(Language.class));
                    if (stage.isShowing()) {
                        dialog.initOwner(stage);
                    }
                    dress(dialog);
                    dialog.showAndWait().ifPresent(this::setFileTypes);
                });
    }

    void setFileTypes(Set<Language> chosen) {
        work.run(text("busy.fileTypes"),
                (cancel, progress) -> FileTypes.HERE.set(chosen, settings.folder.resolve("filetypes.properties")),
                left -> {
                    settings.set("fileTypes", true);
                    settings.save();
                    if (left.isEmpty()) {
                        say(text("fileTypes.done"));
                    } else if (MAC && left.equals(List.of(Language.HTML.label))) {
                        ask(Alert.AlertType.INFORMATION, text("fileTypes.left.html"), ButtonType.OK);
                    } else {
                        ask(Alert.AlertType.WARNING, text("fileTypes.left", String.join(", ", left)),
                                ButtonType.OK);
                    }
                });
    }

    private static ButtonType choice(String key, ButtonBar.ButtonData kind) {
        return new ButtonType(text(key), kind);
    }

    // ---- Watching a file, as tail -f does

    private void toggleWatch() {
        ifCurrent(tab -> watch(tab, tab.watching == null));
        refresh();
    }

    private void showWatch(EditorTab tab) {
        boolean can = tab != null && tab.document().file != null;
        boolean on = tab != null && tab.watching != null;
        watchItem.setDisable(!can);
        watchItem.setSelected(on);
        watchButton.setVisible(can);
        watchButton.setSelected(on);
    }

    /**
     * Shows what is added to the file as it comes, as long as {@code on}. Meanwhile the text cannot
     * be changed: it is the file's.
     */
    void watch(EditorTab tab, boolean on) {
        Document document = tab.document();
        if (!on) {
            if (tab.watching != null) {
                tab.watching = null;
                if (!document.busy) {
                    tab.area().setEditable(true);
                }
                tab.refreshTitle();
                say(text("watch.off", document.title()));
            }
            return;
        }
        if (tab.watching != null) {
            return;
        }
        if (document.file == null) {
            say(text("watch.noFile"));
            return;
        }
        if (!document.isSaved()) {
            say(text("watch.unsaved"), true);
            return;
        }
        if (!tab.area().isEditable()) {
            say(text("busy"));
            return;
        }
        EditorTab.Watching watching = new EditorTab.Watching();
        watching.size = document.stamp.size();
        tab.watching = watching;
        tab.area().setEditable(false);
        tab.refreshTitle();
        tab.area().select(Document.at(document.size() - 1, 0));
        say(text("watch.on", document.title()));
        lookAtWatched();
    }

    /** What a look at a watched file found. */
    private sealed interface Watched {
        record Same() implements Watched {}

        record Gone() implements Watched {}

        record Grew(Tail.Grown grown, long size, Object key, Disk.Stamp stamp) implements Watched {}

        /** It was emptied or another file took its place: read anew. */
        record Anew(TextFile text, long next, long size, Object key, Disk.Stamp stamp)
                implements Watched {}
    }

    private void lookAtWatched() {
        watchAgain.stop();
        boolean any = false;
        for (EditorTab tab : loadedTabs()) {
            EditorTab.Watching watching = tab.watching;
            if (watching == null) {
                continue;
            }
            any = true;
            if (watching.reading) {
                continue;
            }
            watching.reading = true;
            Document document = tab.document();
            Path file = document.file;
            Encoding encoding = document.encoding;
            long next = watching.next;
            long known = watching.size;
            Object key = watching.key;
            Disk.Stamp stamp = document.stamp;
            boolean back = watching.gone; // whatever is there now is another file
            watcher.run(
                    null,
                    (cancel, progress) -> look(file, encoding, next, known, key, stamp, back, cancel),
                    seen -> took(tab, watching, seen),
                    () -> watching.reading = false);
        }
        if (any) {
            watchAgain.playFromStart();
        }
    }

    /** In the background. */
    private static Watched look(
            Path file, Encoding encoding, long next, long known, Object key, Disk.Stamp stamp,
            boolean back, Cancel cancel)
            throws IOException {
        Disk.Stamp now = Disk.Stamp.of(file);
        if (now == Disk.Stamp.NONE) {
            return new Watched.Gone();
        }
        Object nowKey = fileKey(file);
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            long size = channel.size(); // what the system says about the file may lag behind
            boolean first = next < 0;
            // Shorter than before, also if that happened just after the look at its stamp.
            boolean anew = back || size < known || key != null && !key.equals(nowKey);
            if (first && !anew) {
                // the text was read up to a carriage return at its end, which waits now
                anew = !now.equals(stamp) || Tail.usable(channel, known, encoding) != known;
            }
            if (anew) {
                TextFile text = Tail.whole(channel, size, null, cancel, at -> {});
                return new Watched.Anew(
                        text, Tail.lastLine(channel, size, text.encoding()), size, nowKey, now);
            }
            if (!first && size == known) {
                return new Watched.Same();
            }
            long from = first ? Tail.lastLine(channel, known, encoding) : next;
            return new Watched.Grew(Tail.read(channel, from, size, encoding, cancel), size, nowKey, now);
        }
    }

    private static Object fileKey(Path file) {
        try {
            Object key = Files.readAttributes(file, BasicFileAttributes.class).fileKey();
            return key != null ? key : WindowsFiles.key(file);
        } catch (IOException e) {
            return null;
        }
    }

    private void took(EditorTab tab, EditorTab.Watching watching, Watched seen) {
        if (tab.watching != watching || !tabs.getTabs().contains(tab)) {
            return;
        }
        Document document = tab.document();
        if (seen instanceof Watched.Gone) {
            if (!watching.gone) {
                watching.gone = true;
                say(text("watch.gone", document.title()));
            }
            return;
        }
        if (seen instanceof Watched.Same) {
            return;
        }
        Hit at = tab.area().selected();
        boolean follow = at.isEmpty() && at.line() == document.size() - 1;
        if (seen instanceof Watched.Grew grew) {
            document.grow(grew.grown());
            watching.next = grew.grown().next();
            watching.size = grew.size();
            watching.key = grew.key();
            document.stamp = grew.stamp();
        } else if (seen instanceof Watched.Anew anew) {
            document.reset(anew.text());
            watching.next = anew.next();
            watching.size = anew.size();
            watching.key = anew.key();
            document.stamp = anew.stamp();
            say(text("watch.anew", document.title()));
        }
        if (watching.gone) {
            watching.gone = false;
            say(text("watch.on", document.title()));
        }
        document.seen = null;
        if (follow) {
            tab.area().select(Document.at(document.size() - 1, 0));
        }
        if (tab == current()) {
            refresh();
        }
    }

    /** A look that went wrong is said, not asked about: it is tried again soon. */
    private void notWatched(Throwable problem) {
        String words = Work.explain(problem);
        if (words != null) {
            say(words, true);
        }
    }

    /** Shows the current text's name, place and format. */
    private void refresh() {
        EditorTab tab = current();
        boolean some = tab != null && tab.document() != null;
        for (Region one : List.of(languages, encodings, eols, place)) {
            one.setVisible(some);
        }
        showWatch(some ? tab : null);
        if (!some) {
            stage.setTitle("NotepadFX");
            return;
        }
        Document document = tab.document();
        tab.refreshTitle();
        stage.setTitle(
                (document.isSaved() ? "" : "● ") + document.title()
                        + (document.file == null ? "" : " – " + document.file.toAbsolutePath().getParent())
                        + " – NotepadFX");
        show(languages, "status.language", document.language().label, "");
        show(encodings, "status.encoding", document.encoding.label(),
                document.exact ? "" : text("status.inexact"));
        show(eols, "status.eol", document.eol.name(), document.mixed ? text("status.mixed") : "");
        encodings.getItems().getFirst().setDisable(document.file == null);
        showPlace(tab);
    }

    /** Also for those who have the window read to them. */
    private static void show(MenuButton button, String what, String value, String warning) {
        button.setText(warning.isEmpty() ? value : "⚠ " + value);
        String name = text(what) + ": " + value;
        button.setAccessibleText(warning.isEmpty() ? name : name + ". " + warning);
        button.getTooltip().setText(warning.isEmpty() ? text(what) : warning);
    }

    private void showPlace(EditorTab tab) {
        Hit at = tab.area().selected();
        var caret = tab.area().getCaretPosition();
        if (caret == null) {
            return;
        }
        String words = text("status.place", Texts.number(caret.index() + 1L), Texts.number(caret.offset() + 1L));
        if (!at.isEmpty()) {
            words += at.line() == at.endLine()
                    ? text("status.characters", Texts.number(at.endColumn() - (long) at.column()))
                    : text("status.lines", Texts.number(at.endLine() - at.line() + 1L));
        }
        place.setText(words);
    }

    private void markWord() {
        ifCurrent(
                tab -> {
                    Hit at = tab.area().selected();
                    String word = null;
                    if (at.line() == at.endLine() && at.endColumn() - at.column() >= 2
                            && at.endColumn() - at.column() < 100) {
                        String line = tab.document().line(at.line());
                        String chosen = line.substring(at.column(), Math.min(line.length(), at.endColumn()));
                        boolean whole =
                                chosen.matches("[\\p{L}\\p{N}_]+")
                                        && (at.column() == 0 || !isWord(line.charAt(at.column() - 1)))
                                        && (at.endColumn() >= line.length()
                                                || !isWord(line.charAt(at.endColumn())));
                        word = whole ? chosen : null;
                    }
                    tab.document().painter.markWord(word);
                });
    }

    private static boolean isWord(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    // ---- Texts and files

    private final EditorArea.Window background =
            new EditorArea.Window() {
                @Override
                public void inBackground(
                        EditorArea area, LineOps.Operation operation, int from, int to,
                        Consumer<long[]> done) {
                    for (EditorTab tab : loadedTabs()) {
                        if (tab.area() == area) {
                            change(
                                    tab, text("busy.lines"),
                                    (text, cancel, progress) -> operation.apply(text, from, to, cancel),
                                    done);
                        }
                    }
                }

                @Override
                public void failed(Throwable problem) {
                    MainWindow.this.failed(problem);
                }
            };

    private EditorArea area(Document document) {
        EditorArea area = new EditorArea(document, settings, background);
        area.setStyle(codeStyle());
        area.setTabSize(settings.tabWidth());
        area.setWrapText(settings.is("wrap", false));
        return area;
    }

    private void watch(EditorTab tab) {
        Document document = tab.document();
        EditorArea area = tab.area();
        document.changed =
                () -> {
                    if (tab == current()) {
                        refresh();
                        find.later();
                    } else {
                        tab.refreshTitle();
                    }
                    keepSoon();
                };
        area.selectionProperty()
                .addListener(
                        (o, was, now) -> {
                            if (tab == current()) {
                                showPlace(tab);
                                find.selected(tab);
                                wordLater.playFromStart();
                            }
                        });
        ContextMenu menu = new ContextMenu(
                item("cut", null, area::cutSelection), item("copy", null, area::copySelection),
                item("paste", null, area::pasteText), line(),
                item("selectAll", null, area::selectAll));
        area.setContextMenu(menu);
        tab.setOnCloseRequest(
                e -> {
                    e.consume();
                    close(tab);
                });
        tab.refreshTitle();
    }

    EditorTab newText() {
        Document document = Document.empty(text("new", newNumber++));
        return add(document, area(document));
    }

    private EditorTab add(Document document, EditorArea area) {
        EditorTab tab = new EditorTab(document, area);
        watch(tab);
        add(tab);
        return tab;
    }

    private void add(Tab tab) {
        // An empty new text makes room.
        EditorTab now = current();
        tabs.getTabs().add(tab);
        tabs.getSelectionModel().select(tab);
        if (now != null && now != tab && now.document() != null && now.document().isUntouched()
                && !(tab instanceof EditorTab other && other.file() == null)) {
            tabs.getTabs().remove(now);
        }
        if (tab instanceof EditorTab editor) {
            focus(editor);
            keepSoon();
        }
    }

    /** In a while, however much is typed until then. */
    private void keepSoon() {
        if (keepLater.getStatus() != Animation.Status.RUNNING) {
            keepLater.playFromStart();
        }
    }

    private void focus(EditorTab tab) {
        if (tab.area() != null) {
            Platform.runLater(tab.area()::requestFocus);
        }
    }

    /** Back to the text being looked at. */
    private void focus() {
        if (current() != null) {
            focus(current());
        } else if (compared() != null) {
            Platform.runLater(compared()::focus);
        }
    }

    private void chooseAndOpen() {
        FileChooser chooser = new FileChooser();
        folderOf(current(), chooser);
        List<File> chosen = chooser.showOpenMultipleDialog(stage);
        if (chosen != null) {
            open(chosen.stream().map(File::toPath).toList());
        }
    }

    private static void folderOf(EditorTab tab, FileChooser chooser) {
        if (tab != null && tab.file() != null) {
            File folder = tab.file().toAbsolutePath().getParent().toFile();
            if (folder.isDirectory()) {
                chooser.setInitialDirectory(folder);
            }
        }
    }

    void open(List<Path> files) {
        for (Path file : files) {
            open(file, null);
        }
    }

    /** Opens a file, or goes to it if it is open. */
    private void open(Path chosen, Consumer<EditorTab> then) {
        Path file = chosen.toAbsolutePath().normalize();
        for (EditorTab tab : editorTabs()) {
            if (file.equals(tab.file())) {
                goTo(tab, then == null ? List.of() : List.of(then));
                return;
            }
        }
        List<Consumer<EditorTab>> waiting = opening.get(file);
        if (waiting != null) { // it is being read already
            if (then != null) {
                waiting.add(then);
            }
            return;
        }
        List<Consumer<EditorTab>> after = new ArrayList<>();
        if (then != null) {
            after.add(then);
        }
        opening.put(file, after);
        List<EditorTab> open = editorTabs().stream().filter(tab -> tab.file() != null).toList();
        List<Path> theirs = open.stream().map(EditorTab::file).toList();
        record Opened(int same, boolean folder, Disk.Stamp stamp, TextFile read) {}
        work.run(
                text("busy.open", file.getFileName()),
                (cancel, progress) -> {
                    // All that asks the disk is done here: a network drive may not answer for long.
                    Path real = Disk.real(file);
                    for (int i = 0; i < theirs.size(); i++) {
                        cancel.check();
                        if (real.equals(Disk.real(theirs.get(i)))) {
                            return new Opened(i, false, null, null); // open under another name
                        }
                    }
                    if (Files.isDirectory(file)) {
                        return new Opened(-1, true, null, null);
                    }
                    Disk.Stamp stamp = Disk.Stamp.of(file);
                    return new Opened(-1, false, stamp, Disk.read(file, null, cancel, progress));
                },
                opened -> {
                    opening.remove(file);
                    if (opened.folder()) {
                        say(text("open.folder", file));
                    } else if (opened.read() == null) {
                        EditorTab tab = open.get(opened.same());
                        if (tabs.getTabs().contains(tab)) {
                            goTo(tab, after);
                        } else { // closed meanwhile
                            after.forEach(one -> open(file, one));
                            if (after.isEmpty()) {
                                open(file, null);
                            }
                        }
                    } else {
                        TextFile read = opened.read();
                        Document document = new Document(
                                read, Language.of(file.getFileName().toString(), read.text().line(0)));
                        document.file = file;
                        document.stamp = opened.stamp();
                        EditorTab tab = add(document, area(document));
                        settings.remember("recent", file.toString(), 12);
                        settings.save();
                        tell(read);
                        after.forEach(one -> one.accept(tab));
                    }
                },
                () -> opening.remove(file));
    }

    private void goTo(EditorTab tab, List<Consumer<EditorTab>> then) {
        tabs.getSelectionModel().select(tab);
        then.forEach(one -> load(tab, one));
    }

    /** Says what is special about a text that was read. */
    private void tell(TextFile read) {
        say(special(read), !read.exact());
    }

    private static String special(TextFile read) {
        return !read.exact()
                ? text("open.inexact", read.encoding().label())
                : read.binary()
                        ? text("open.binary")
                        : read.mixed() ? text("open.mixed", read.eol()) : "";
    }

    private void open(Results.Row row) {
        Results.Source source = row.source();
        Consumer<EditorTab> show =
                tab -> {
                    Hit hit = row.hit();
                    Document document = tab.document();
                    if (hit.endLine() < document.size()
                            && hit.column() <= document.line(hit.line()).length()
                            && hit.endColumn() <= document.line(hit.endLine()).length()) {
                        tab.area().select(hit);
                    } else { // it has changed since
                        tab.area().select(Document.at(Math.min(hit.line(), document.size() - 1), 0));
                    }
                };
        if (source.tab() != null && tabs.getTabs().contains(source.tab())) {
            tabs.getSelectionModel().select(source.tab());
            show.accept(source.tab());
        } else if (source.file() != null) {
            open(source.file(), show);
        }
    }

    /** Reads a text left by the last run. */
    private void load(EditorTab tab) {
        load(tab, done -> {});
    }

    private void load(EditorTab tab, Consumer<EditorTab> then) {
        if (tab.document() != null) {
            then.accept(tab);
            return;
        }
        if (tab.loading != null) {
            tab.loading.add(then);
            return;
        }
        List<Consumer<EditorTab>> after = new ArrayList<>(List.of(then));
        tab.loading = after;
        Session.Entry entry = tab.waiting;
        record Loaded(TextFile read, Disk.Stamp stamp) {}
        work.run(
                text("busy.open", entry.title()),
                (cancel, progress) -> {
                    Disk.Stamp stamp =
                            entry.file() == null ? Disk.Stamp.NONE : Disk.Stamp.of(entry.file());
                    // Another program may have written the file anew, in its own way; unless chosen.
                    Encoding encoding =
                            stamp.equals(entry.stamp()) || entry.chosen() ? entry.encoding() : null;
                    return new Loaded(
                            entry.kept() == null
                                    ? Disk.read(entry.file(), encoding, cancel, progress)
                                    : Disk.read(
                                            Session.keptFile(settings.folder, entry.kept()),
                                            Encoding.UTF8, cancel, progress),
                            stamp);
                },
                loaded -> {
                    TextFile read = loaded.read();
                    Disk.Stamp stamp = loaded.stamp();
                    Document document = new Document(read, entry.language());
                    document.file = entry.file();
                    document.name = entry.title();
                    if (entry.kept() != null) {
                        document.setFormat(entry.encoding(), entry.eol());
                        document.neverSaved();
                        document.stamp = entry.stamp(); // what the changes were made to
                        document.exact = entry.exact();
                        document.mixed = entry.mixed();
                    } else {
                        document.stamp = stamp;
                    }
                    document.chosen = entry.chosen() ? entry.encoding() : null;
                    EditorArea area = area(document);
                    tab.show(document, area);
                    tab.kept = entry.kept();
                    tab.keptVersion = document.version();
                    watch(tab);
                    Hit caret = entry.caret();
                    if (caret.endLine() < document.size()
                            && caret.column() <= document.line(caret.line()).length()
                            && caret.endColumn() <= document.line(caret.endLine()).length()) {
                        area.select(caret);
                    }
                    if (tab == current()) {
                        focus(tab);
                        refresh();
                        if (entry.kept() == null) {
                            tell(read);
                        }
                    }
                    after.forEach(one -> one.accept(tab));
                },
                () -> {
                    tab.loading = null;
                    if (tab.document() == null && entry.kept() == null) {
                        tabs.getTabs().remove(tab); // the file is gone, which was said
                        neverEmpty();
                    }
                });
    }

    private void reload(EditorTab tab, Encoding encoding, boolean ask) {
        reload(tab, encoding, ask, "");
    }

    /** {@code why} is said afterwards, if it worked. */
    private void reload(EditorTab tab, Encoding encoding, boolean ask, String why) {
        Document document = tab.document();
        if (document.file == null) {
            return;
        }
        if (ask && !document.isSaved()) {
            ButtonType again = choice("reload.yes", ButtonBar.ButtonData.OK_DONE);
            if (ask(Alert.AlertType.CONFIRMATION, text("reload.ask", document.title()), again,
                            ButtonType.CANCEL)
                    != again) {
                return;
            }
        }
        int line = tab.area().selected().line();
        // What was chosen once holds also when the file is read anew.
        Encoding in = encoding != null ? encoding : document.chosen;
        Path file = document.file;
        record Loaded(TextFile read, Disk.Stamp stamp) {}
        change(
                tab, text("busy.open", document.title()),
                (text, cancel, progress) -> {
                    Disk.Stamp stamp = Disk.Stamp.of(file);
                    return new Loaded(Disk.read(file, in, cancel, progress), stamp);
                },
                loaded -> {
                    TextFile read = loaded.read();
                    document.reset(read);
                    document.chosen = in;
                    document.stamp = loaded.stamp();
                    document.seen = null;
                    tab.area().select(Document.at(Math.min(line, document.size() - 1), 0));
                    String special = special(read);
                    say(why + (why.isEmpty() || special.isEmpty() ? "" : ". ") + special, !read.exact());
                });
    }

    /** Others may have written to the files meanwhile. */
    private void lookForChanges() {
        if (asking || work.isBusy()) {
            lookAgain.playFromStart();
            return;
        }
        record Seen(EditorTab tab, Disk.Stamp stamp) {}
        List<EditorTab> all =
                loadedTabs().stream()
                        .filter(tab -> tab.file() != null && tab.watching == null)
                        .toList();
        List<Path> files = all.stream().map(EditorTab::file).toList();
        keeper.run(
                null,
                (cancel, progress) -> {
                    List<Seen> seen = new ArrayList<>();
                    for (int i = 0; i < all.size(); i++) {
                        seen.add(new Seen(all.get(i), Disk.Stamp.of(files.get(i))));
                    }
                    return seen;
                },
                seen -> {
                    if (asking || work.isBusy()) {
                        lookAgain.playFromStart();
                        return;
                    }
                    asking = true;
                    try {
                        for (Seen one : seen) {
                            changedOutside(one.tab, one.stamp);
                        }
                    } finally {
                        asking = false;
                    }
                });
    }

    private void changedOutside(EditorTab tab, Disk.Stamp now) {
        Document document = tab.document();
        if (!tabs.getTabs().contains(tab) || document.stamp.equals(now) || now.equals(document.seen)) {
            return;
        }
        boolean saved = document.isSaved();
        // Until the new version is read, this is not the file's text: saving must ask then.
        document.seen = now;
        document.neverSaved();
        if (now == Disk.Stamp.NONE) {
            document.stamp = now;
            say(text("outside.gone", document.title()));
            return;
        }
        if (saved && !document.canUndo()) {
            reload(tab, null, false, text("outside.reloaded", document.title()));
            return;
        }
        tabs.getSelectionModel().select(tab);
        ButtonType again = choice("reload.yes", ButtonBar.ButtonData.OK_DONE);
        ButtonType keep = choice("outside.keep", ButtonBar.ButtonData.CANCEL_CLOSE);
        String words = text(saved ? "outside.ask" : "outside.askChanged", document.title());
        if (ask(Alert.AlertType.CONFIRMATION, words, again, keep) == again) {
            reload(tab, null, false, text("outside.reloaded", document.title()));
        } else {
            document.stamp = now;
        }
    }

    private void saveCurrent() {
        if (compared() == null) {
            ifCurrent(tab -> save(tab, false, () -> {}));
            return;
        }
        EditorTab changed = tabOf(compared().changed());
        if (changed == null) {
            say(text("compare.nothingToSave"));
        } else {
            save(changed, false, compared()::refreshTitles);
        }
    }

    private void save(EditorTab tab, boolean elsewhere, Runnable then) {
        if (tab.watching != null) {
            say(text("watch.readOnly"));
            return;
        }
        if (!tab.area().isEditable()) {
            say(text("busy")); // what is written now would be the old text
            return;
        }
        Document document = tab.document();
        Path file = document.file;
        boolean chose = file == null || elsewhere;
        if (chose) {
            FileChooser chooser = new FileChooser();
            folderOf(tab, chooser);
            chooser.setInitialFileName(file == null ? document.name + ".txt" : document.title());
            File chosen = savesTo == null ? chooser.showSaveDialog(stage) : savesTo.apply(chooser);
            if (chosen == null) {
                return;
            }
            file = chosen.toPath().toAbsolutePath().normalize();
        }
        Path target = file;
        Path own = document.file;
        Disk.Stamp known = document.stamp;
        Taken taken = Taken.of(document); // what is written is what there was when it was asked for
        List<EditorTab> others = chose
                ? editorTabs().stream().filter(one -> one != tab && one.file() != null).toList()
                : List.of();
        List<Path> theirs = others.stream().map(EditorTab::file).toList();
        record Looked(EditorTab other, boolean same, boolean changed) {}
        work.run(
                text("busy.save", target.getFileName()),
                (cancel, progress) -> {
                    // What the disk is asked comes first, here: a network drive may not answer soon.
                    Path real = Disk.real(target);
                    EditorTab other = null;
                    for (int i = 0; i < theirs.size() && other == null; i++) {
                        other = real.equals(Disk.real(theirs.get(i))) ? others.get(i) : null;
                    }
                    // Also when chosen again under its own name, or one spelt otherwise on a Mac.
                    boolean same = own != null && real.equals(Disk.real(own));
                    boolean changed =
                            same && Files.exists(target) && !known.equals(Disk.Stamp.of(target));
                    return new Looked(other, same, changed);
                },
                looked -> {
                    if (tabs.getTabs().contains(tab) && !tab.area().isEditable()) {
                        say(text("busy"));
                    } else if (tabs.getTabs().contains(tab)
                            && mayTake(tab, target, looked.other())
                            && askBeforeSaving(document, looked.same(), looked.changed())) {
                        save(tab, target, false, then, taken);
                    }
                });
    }

    /** The text as it was, with what it is to be written in. */
    private record Taken(Snapshot text, long state, Encoding encoding, Eol eol, boolean mixed) {
        static Taken of(Document document) {
            return new Taken(
                    document.snapshot(), document.state(), document.encoding, document.eol,
                    document.mixed);
        }
    }

    private boolean askBeforeSaving(Document document, boolean same, boolean changed) {
        if (changed) {
            ButtonType over = choice("save.over", ButtonBar.ButtonData.OK_DONE);
            if (ask(Alert.AlertType.WARNING, text("save.changedOutside", document.title()), over,
                            ButtonType.CANCEL)
                    != over) {
                return false;
            }
        }
        if (!document.exact && same) {
            ButtonType anyway = choice("save.inexactYes", ButtonBar.ButtonData.OK_DONE);
            return ask(Alert.AlertType.WARNING,
                            text("save.inexact", document.title(), document.savedEncoding().label()),
                            anyway, ButtonType.CANCEL)
                    == anyway;
        }
        return true;
    }

    /**
     * Whether {@code tab} may be saved as {@code file}. If {@code other} has that file, it is closed
     * first, asking as usual if it has unsaved changes: else the two would overwrite each other.
     */
    private boolean mayTake(EditorTab tab, Path file, EditorTab other) {
        if (other == null || !tabs.getTabs().contains(other)) {
            return true;
        }
        ButtonType replace = choice("save.closeOther", ButtonBar.ButtonData.OK_DONE);
        if (ask(Alert.AlertType.WARNING, text("save.openElsewhere", file.getFileName()), replace,
                        ButtonType.CANCEL)
                != replace) {
            return false;
        }
        close(other);
        if (tabs.getTabs().contains(other)) {
            return false; // closing it was cancelled, or it is still being read or saved
        }
        tabs.getSelectionModel().select(tab);
        return true;
    }

    private void save(EditorTab tab, Path file, boolean anyway, Runnable then) {
        save(tab, file, anyway, then, Taken.of(tab.document()));
    }

    private void save(EditorTab tab, Path file, boolean anyway, Runnable then, Taken taken) {
        Document document = tab.document();
        Snapshot text = taken.text();
        long state = taken.state();
        Encoding encoding = taken.encoding();
        Eol eol = taken.eol();
        boolean mixed = taken.mixed();
        work.run(
                text("busy.save", file.getFileName()),
                (cancel, progress) -> {
                    try {
                        return Disk.write(file, text, encoding, eol, anyway, cancel, progress);
                    } catch (TextFile.Unwritable missing) {
                        return missing;
                    }
                },
                done -> {
                    if (done instanceof TextFile.Unwritable missing) {
                        unwritable(tab, file, missing, then);
                        return;
                    }
                    boolean moved = !file.equals(document.file);
                    document.file = file;
                    document.stamp = (Disk.Stamp) done;
                    if (moved && document.language() == Language.PLAIN) {
                        document.setLanguage(Language.of(file.getFileName().toString(), document.line(0)));
                    }
                    document.seen = null;
                    document.saved(state, encoding, eol);
                    settings.remember("recent", file.toString(), 12);
                    settings.save();
                    say(text("saved", file.getFileName())
                            + (mixed ? ". " + text("saved.mixed", eol) : ""));
                    then.run();
                });
    }

    private void unwritable(EditorTab tab, Path file, TextFile.Unwritable missing, Runnable then) {
        Document document = tab.document();
        tabs.getSelectionModel().select(tab);
        tab.area().select(
                new Hit(missing.line, missing.column, missing.line,
                        missing.column + missing.character.length()));
        ButtonType utf8 = choice("save.utf8", ButtonBar.ButtonData.OK_DONE);
        ButtonType anyway = choice("save.anyway", ButtonBar.ButtonData.OTHER);
        ButtonType chosen =
                ask(Alert.AlertType.WARNING,
                        text("save.missing", document.encoding.label(), missing.character,
                                Texts.number(missing.line + 1L)),
                        utf8, anyway, ButtonType.CANCEL);
        if (chosen == utf8) {
            document.setFormat(Encoding.UTF8, document.eol);
            save(tab, file, false, then);
        } else if (chosen == anyway) {
            save(tab, file, true, then);
        }
    }

    // ---- Closing

    private void closeCurrent() {
        Tab tab = tabs.getSelectionModel().getSelectedItem();
        if (tab instanceof EditorTab editor) {
            close(editor);
        } else if (tab != null) {
            tabs.getTabs().remove(tab);
            ((CompareTab) tab).release();
            neverEmpty();
        }
    }

    private void neverEmpty() {
        if (tabs.getTabs().isEmpty()) {
            newText();
        }
    }

    private void close(EditorTab tab) {
        if (!tabs.getTabs().contains(tab)) {
            return;
        }
        if (tab.document() == null) {
            load(tab, loaded -> close(loaded));
            return;
        }
        if (tab.watching != null) {
            watch(tab, false);
        }
        if (!tab.area().isEditable()) {
            say(text("busy"));
            return;
        }
        Document document = tab.document();
        if (!document.isSaved()) {
            tabs.getSelectionModel().select(tab);
            ButtonType save = choice("close.save", ButtonBar.ButtonData.YES);
            ButtonType drop = choice("close.drop", ButtonBar.ButtonData.NO);
            ButtonType chosen =
                    ask(Alert.AlertType.CONFIRMATION, text("close.ask", document.title()), save, drop,
                            ButtonType.CANCEL);
            if (chosen == save) {
                // If something was typed meanwhile, this asks again.
                save(tab, false, () -> close(tab));
            } else if (chosen == drop) {
                remove(tab);
            }
            return;
        }
        remove(tab);
    }

    private void remove(EditorTab tab) {
        if (tab.document().file != null) {
            closed.push(entry(tab, null));
        }
        tabs.getTabs().remove(tab);
        tab.area().release();
        neverEmpty();
        keepSoon();
    }

    private void reopen() {
        if (!closed.isEmpty()) {
            Session.Entry entry = closed.pop();
            open(entry.file(), tab -> {
                if (entry.caret().line() < tab.document().size()) {
                    tab.area().select(Document.at(entry.caret().line(), 0));
                }
            });
        }
    }

    /** {@code kept} is the name of the copy with what is not saved. */
    private Session.Entry entry(EditorTab tab, String kept) {
        if (tab.document() == null) {
            return tab.waiting;
        }
        Document document = tab.document();
        return new Session.Entry(
                document.file, document.title(), document.isSaved() ? null : kept,
                document.encoding, document.eol, document.language(), tab.area().selected(),
                document.stamp, document.exact, document.mixed, document.chosen != null);
    }

    /** Writes down what is open and what is not saved, for the next run. */
    private void keep() {
        keepLater.stop();
        if (stopped) { // the window loses the focus once more while it goes
            return;
        }
        if (keeper.isBusy() || loadedTabs().stream().anyMatch(t -> t.area().isComposing())) {
            keepLater.playFromStart();
            return;
        }
        record Copy(EditorTab tab, String name, long version, Snapshot text) {}
        List<Copy> copies = new ArrayList<>();
        List<EditorTab> saved = new ArrayList<>();
        List<Session.Entry> entries = new ArrayList<>();
        int selected = 0;
        for (EditorTab tab : editorTabs()) {
            Document document = tab.document();
            if (document != null && document.isSaved()) {
                saved.add(tab);
            }
            if (document != null && document.isUntouched()) {
                continue;
            }
            String name = tab.kept;
            if (document != null && !document.isSaved()
                    && (name == null || tab.keptVersion != document.version())) {
                // Always a new name: the old copy counts until the list names the new one.
                name = UUID.randomUUID() + ".txt";
                copies.add(new Copy(tab, name, document.version(), document.snapshot()));
            }
            if (tab == current()) {
                selected = entries.size();
            }
            entries.add(entry(tab, name));
        }
        int shown = selected;
        long start = System.nanoTime();
        keeper.run(
                null,
                (cancel, progress) -> {
                    Path unsaved = settings.folder.resolve("unsaved");
                    if (!copies.isEmpty()) {
                        Disk.ownFolder(settings.folder);
                        Disk.ownFolder(unsaved);
                    }
                    for (Copy copy : copies) {
                        Disk.put(
                                Session.keptFile(settings.folder, copy.name), true,
                                // A text that begins with U+FEFF gets a mark before it, taken
                                // away when read: else the text's own would be taken for one.
                                out ->
                                        TextFile.write(
                                                copy.text,
                                                copy.text.line(0).startsWith("\uFEFF")
                                                        ? Encoding.UTF8_MARK
                                                        : Encoding.UTF8,
                                                Eol.LF, false, out, cancel, share -> {}));
                    }
                    if (!copies.isEmpty()) {
                        Disk.sync(unsaved);
                    }
                    return Session.write(settings.folder, entries, shown);
                },
                missing -> {
                    for (Copy copy : copies) {
                        copy.tab.kept = copy.name;
                        copy.tab.keptVersion = copy.version;
                    }
                    saved.forEach(tab -> tab.kept = null); // its copy is gone now
                    for (EditorTab tab : loadedTabs()) {
                        if (missing.contains(tab.kept)) { // someone has deleted it
                            tab.kept = null;
                            keepSoon();
                        }
                    }
                    kept = true;
                    failure.setText("");
                    failure.setTooltip(null);
                    // Huge texts take longer, so they are kept less often.
                    keepLater.setDuration(
                            Duration.seconds(
                                    Math.clamp((System.nanoTime() - start) / 1e9 * 10, 3, 60)));
                });
    }

    /** What is not saved could not be put away. The copies made before are still there. */
    private void notKept(Throwable problem) {
        System.err.println("Cannot keep: " + problem);
        kept = false;
        failure.setText("⚠ " + text("keep.failed"));
        failure.setTooltip(new javafx.scene.control.Tooltip(Work.explain(problem)));
        keepLater.setDuration(Duration.seconds(10));
        keepSoon();
    }

    /** Opens what the last run left. */
    void restore() {
        List<Session.Entry> entries = Session.read(settings.folder);
        for (Session.Entry entry : entries) {
            EditorTab tab = new EditorTab(entry);
            tab.setOnCloseRequest(
                    e -> {
                        e.consume();
                        close(tab);
                    });
            tabs.getTabs().add(tab);
        }
        if (entries.isEmpty()) {
            newText();
        } else {
            int selected = Math.clamp(Session.selected(settings.folder), 0, entries.size() - 1);
            tabs.getSelectionModel().select(selected);
            load((EditorTab) tabs.getTabs().get(selected));
        }
    }

    /** Nothing is asked: what is not saved is there again next time. */
    boolean isQuitting() {
        return quitting;
    }

    void quit() {
        if (quitting) {
            return;
        }
        if (work.isBusy()) {
            ButtonType end = choice("quit.yes", ButtonBar.ButtonData.OK_DONE);
            if (ask(Alert.AlertType.CONFIRMATION, text("quit.busy"), end, ButtonType.CANCEL) != end) {
                return;
            }
            work.cancel();
        }
        quitting = true;
        if (!stage.isMaximized() && !stage.isFullScreen()) {
            settings.set("width", (int) stage.getScene().getWidth());
            settings.set("height", (int) stage.getScene().getHeight());
        }
        settings.save();
        root.setDisable(true);
        say(text("quit.keeping"));
        long start = System.nanoTime();
        whenDone(
                start,
                () -> {
                    loadedTabs().forEach(tab -> tab.document().settle.run());
                    keep();
                    whenDone(start, this::leave);
                });
    }

    /** For trial runs. */
    Runnable exit = Platform::exit;

    private void leave() {
        boolean all = editorTabs().stream().noneMatch(EditorTab::isChanged);
        if (!kept && !all) {
            quitting = false;
            root.setDisable(false);
            say("");
            ButtonType end = choice("quit.anyway", ButtonBar.ButtonData.OK_DONE);
            if (ask(Alert.AlertType.ERROR, text("quit.notKept"), ButtonType.CANCEL, end) != end) {
                return;
            }
        }
        exit.run();
    }

    /**
     * Waits for the keeper, and for what is still being done: only so long, unless a file is being
     * written to that would be damaged.
     */
    private void whenDone(long start, Runnable then) {
        boolean enough = System.nanoTime() - start > 10_000_000_000L;
        if (!keeper.isBusy() && Disk.IN_PLACE.get() == 0 && (!work.isBusy() || enough)) {
            then.run();
            return;
        }
        PauseTransition wait = new PauseTransition(Duration.millis(40));
        wait.setOnFinished(e -> whenDone(start, then));
        wait.play();
    }

    // ---- Changing texts

    /** Works on a text in the background; meanwhile it cannot be changed. */
    <T> void change(EditorTab tab, String what, Change<T> change, Consumer<T> done) {
        change(tab, what, change, done, () -> {});
    }

    /** {@code after} runs at the end in any case, also when the change was not made. */
    <T> void change(
            EditorTab tab, String what, Change<T> change, Consumer<T> done, Runnable after) {
        if (tab.watching != null) {
            say(text("watch.readOnly"));
            return;
        }
        if (!tab.area().isEditable()) {
            say(text("busy"));
            return;
        }
        Snapshot text = tab.document().snapshot();
        long version = tab.document().version();
        tab.area().setEditable(false);
        tab.document().busy = true;
        work.run(
                what, (cancel, progress) -> change.make(text, cancel, progress),
                result -> {
                    tab.area().setEditable(true);
                    if (tab.document().version() == version) {
                        done.accept(result);
                    } else {
                        say(text("changedMeanwhile"), true);
                    }
                },
                () -> {
                    tab.area().setEditable(true);
                    tab.document().busy = false;
                    after.run();
                });
    }

    /** Which lines an operation takes. */
    private enum Lines {
        /** Those selected, or all if nothing is. */
        ANY,
        /** The same, but one line alone cannot be sorted: then all. */
        SEVERAL,
        /** Those selected, or the one with the caret and the next. */
        NEXT_TOO
    }

    private static boolean isAll(EditorTab tab, Lines which) {
        int[] lines = tab.area().selectedLines();
        return which != Lines.NEXT_TOO
                && (tab.area().selected().isEmpty()
                        || which == Lines.SEVERAL && lines[1] - lines[0] < 2);
    }

    private static int[] range(EditorTab tab, Lines which) {
        int[] lines = tab.area().selectedLines();
        Document document = tab.document();
        if (isAll(tab, which)) {
            boolean endsEmpty =
                    document.size() > 1 && document.line(document.size() - 1).isEmpty();
            return new int[] {0, document.size() - (endsEmpty ? 1 : 0)};
        }
        return which == Lines.NEXT_TOO && lines[1] - lines[0] < 2
                ? new int[] {lines[0], Math.min(document.size(), lines[0] + 2)}
                : lines;
    }

    private void lines(LineOps.Operation operation, Lines which) {
        ifCurrent(
                tab -> {
                    int[] range = range(tab, which);
                    boolean all = isAll(tab, which);
                    change(
                            tab, text("busy.lines"),
                            (text, cancel, progress) -> operation.apply(text, range[0], range[1], cancel),
                            after -> put(tab, range[0], range[1], after, all));
                });
    }

    /** Puts {@code after} in place of some lines, selects them and says how many went or came. */
    private void put(EditorTab tab, int from, int to, long[] after, boolean all) {
        Document document = tab.document();
        int line = tab.area().selected().line();
        document.apply(from, to, after);
        int last = Math.clamp(from + (long) after.length - 1, 0, document.size() - 1);
        if (all) {
            tab.area().select(Document.at(Math.min(line, document.size() - 1), 0));
        } else {
            int first = Math.min(from, last);
            tab.area().select(new Hit(first, 0, last, document.line(last).length()));
        }
        int removed = to - from - after.length;
        say(removed > 0
                ? Texts.count("lines.removed", removed)
                : Texts.count("lines.done", after.length));
    }

    private void changeSelection(java.util.function.UnaryOperator<String> change) {
        ifCurrent(tab -> tab.area().changeSelection(change));
    }

    private void comment() {
        ifCurrent(
                tab -> {
                    String start = tab.document().language().comment;
                    if (start == null || !tab.area().isEditable()) {
                        return;
                    }
                    String end = start.equals("<!--") ? " -->" : start.equals("/*") ? " */" : "";
                    tab.area().changeLines(
                            (text, from, to, cancel) -> {
                                boolean off = true;
                                for (int i = from; i < to && off; i++) {
                                    if ((i & 0xFFF) == 0) {
                                        cancel.check();
                                    }
                                    String line = text.line(i).strip();
                                    off = line.isEmpty() || line.startsWith(start);
                                }
                                boolean all = off;
                                return LineOps.each(line -> comment(line, start, end, all))
                                        .apply(text, from, to, cancel);
                            });
                });
    }

    private static String comment(String line, String start, String end, boolean off) {
        if (line.isBlank()) {
            return line;
        }
        int in = line.length() - line.stripLeading().length();
        String text = line.substring(in);
        if (!off) {
            return line.substring(0, in) + start + " " + text + end;
        }
        text = text.substring(start.length());
        text = text.startsWith(" ") ? text.substring(1) : text;
        if (!end.isEmpty() && text.endsWith(end.strip())) {
            text = text.substring(0, text.length() - end.strip().length()).stripTrailing();
        }
        return line.substring(0, in) + text;
    }

    private void duplicate() {
        ifCurrent(
                tab -> {
                    if (!tab.area().isEditable()) {
                        return;
                    }
                    Hit at = tab.area().selected();
                    int[] range = tab.area().selectedLines();
                    long[] lines =
                            Arrays.copyOfRange(tab.document().snapshot().lines(), range[0], range[1]);
                    long[] twice = Arrays.copyOf(lines, lines.length * 2);
                    System.arraycopy(lines, 0, twice, lines.length, lines.length);
                    tab.document().apply(range[0], range[1], twice);
                    tab.area().select(new Hit(
                            at.line() + lines.length, at.column(), at.endLine() + lines.length, at.endColumn()));
                });
    }

    private void deleteLines() {
        ifCurrent(
                tab -> {
                    if (!tab.area().isEditable()) {
                        return;
                    }
                    int[] range = tab.area().selectedLines();
                    tab.document().apply(range[0], range[1], new long[0]);
                    tab.area().select(Document.at(Math.min(range[0], tab.document().size() - 1), 0));
                });
    }

    private void move(int by) {
        ifCurrent(
                tab -> {
                    Document document = tab.document();
                    int[] range = tab.area().selectedLines();
                    int from = by < 0 ? range[0] - 1 : range[0];
                    int to = by < 0 ? range[1] : range[1] + 1;
                    if (!tab.area().isEditable() || from < 0 || to > document.size()) {
                        return;
                    }
                    Hit at = tab.area().selected();
                    long[] lines = Arrays.copyOfRange(document.snapshot().lines(), from, to);
                    if (by < 0) {
                        long first = lines[0];
                        System.arraycopy(lines, 1, lines, 0, lines.length - 1);
                        lines[lines.length - 1] = first;
                    } else {
                        long last = lines[lines.length - 1];
                        System.arraycopy(lines, 0, lines, 1, lines.length - 1);
                        lines[0] = last;
                    }
                    document.apply(from, to, lines);
                    // Below the last line there is none to end at: then the end of that one.
                    boolean below = at.endLine() + by >= document.size();
                    int end = below ? document.size() - 1 : at.endLine() + by;
                    int length = document.line(end).length();
                    tab.area().select(new Hit(
                            at.line() + by, at.column(), end,
                            below ? length : Math.min(at.endColumn(), length)));
                });
    }

    /** Sets JSON or XML anew, all of it or the selected lines. */
    private void format(boolean pretty) {
        ifCurrent(
                tab -> {
                    Document document = tab.document();
                    Hit at = tab.area().selected();
                    boolean all = at.isEmpty();
                    int[] range = all ? new int[] {0, document.size()} : tab.area().selectedLines();
                    if (at.line() == at.endLine() && !all
                            && at.endColumn() - at.column() < document.line(at.line()).length()) {
                        formatPart(tab, at, pretty);
                        return;
                    }
                    Language language = kind(document.language(), first(document, range));
                    if (language == null) {
                        say(text("format.neither"));
                        return;
                    }
                    Language kind = language;
                    String indent = pretty ? settings.indent() : null;
                    formatting = tab;
                    boolean endsEmpty =
                            all && document.size() > 1 && document.line(document.size() - 1).isEmpty();
                    change(
                            tab, text("busy.format"),
                            (text, cancel, progress) ->
                                    format(kind, text, range[0], range[1], indent, cancel),
                            after -> {
                                if (document.language() == Language.PLAIN && all) {
                                    document.setLanguage(kind);
                                }
                                put(tab, range[0], range[1] - (endsEmpty ? 1 : 0), after, all);
                            });
                });
    }

    private static long[] format(
            Language language, Snapshot text, int from, int to, String indent, Cancel cancel) {
        return language == Language.JSON
                ? Json.format(text, from, to, indent, cancel)
                : Xml.format(text, from, to, indent, language == Language.HTML, cancel);
    }

    /** What a text is that begins with {@code first}, or null if neither JSON nor XML. */
    private static Language kind(Language known, char first) {
        return known == Language.JSON || known == Language.XML || known == Language.HTML
                ? known
                : first == '<' ? Language.XML
                        : "{[\"-0123456789tfn".indexOf(first) >= 0 ? Language.JSON : null;
    }

    /** Sets a part of a line anew, such as the JSON in a line of a log. */
    private void formatPart(EditorTab tab, Hit at, boolean pretty) {
        String part = tab.document().text(at).strip();
        // In an HTML file a part with tags is HTML too: as XML, spaces between words would go.
        Language language = part.startsWith("<") && tab.document().language() == Language.HTML
                ? Language.HTML
                : kind(Language.PLAIN, part.isEmpty() ? ' ' : part.charAt(0));
        if (language == null) {
            say(text("format.neither"));
            return;
        }
        formatting = tab;
        String indent = pretty ? settings.indent() : null;
        int before = tab.document().text(at).indexOf(part);
        // Only the JSON or XML itself: what is around it in the line stays as it is.
        Hit inner = new Hit(at.line(), at.column() + before, at.line(), at.column() + before + part.length());
        change(
                tab, text("busy.format"),
                (text, cancel, progress) -> {
                    Snapshot all = Snapshot.of(part);
                    try {
                        return new Snapshot(
                                        all.store(),
                                        format(language, all, 0, all.size(), indent, cancel))
                                .text();
                    } catch (FormatException e) {
                        throw e.within(at.line(), at.column() + before);
                    }
                },
                after -> {
                    tab.document().closeStep();
                    var end = tab.document().replace(inner, after);
                    tab.document().closeStep();
                    tab.area().select(new Hit(inner.line(), inner.column(), end.index(), end.offset()));
                    say(Texts.count("lines.done", end.index() - at.line() + 1L));
                });
    }

    private static char first(Document document, int[] range) {
        for (int i = range[0]; i < range[1]; i++) {
            String line = document.line(i).stripLeading();
            if (!line.isEmpty()) {
                return line.charAt(0);
            }
        }
        return ' ';
    }

    // ---- Searching

    private void goNext(boolean forward) {
        if (tabs.getSelectionModel().getSelectedItem() instanceof CompareTab compare) {
            compare.goNext(forward);
        } else {
            find.next(forward);
        }
    }

    private void goToLine() {
        ifCurrent(
                tab -> {
                    TextInputDialog ask = new TextInputDialog();
                    ask.initOwner(stage);
                    ask.setTitle("NotepadFX");
                    ask.setHeaderText(null);
                    ask.setContentText(text("goTo.ask", Texts.number(tab.document().size())));
                    dress(ask);
                    ask.showAndWait()
                            .ifPresent(
                                    entered -> {
                                        if (goTo(tab, entered)) {
                                            focus(tab);
                                        } else {
                                            say(text("goTo.wrong"), true);
                                        }
                                    });
                });
    }

    /** "12", "1.200", "12:5" or "Line 12, column 5". False if there is no number in it. */
    static boolean goTo(EditorTab tab, String entered) {
        char mark = java.text.DecimalFormatSymbols.getInstance().getGroupingSeparator();
        String marks = "[" + java.util.regex.Pattern.quote(String.valueOf(mark)) + "\u00a0\u202f']";
        var number =
                java.util.regex.Pattern.compile("\\d{1,3}(?:" + marks + "\\d{3})+(?!\\d)|\\d+")
                        .matcher(entered);
        if (!number.find()) {
            return false;
        }
        Document document = tab.document();
        int line = Math.clamp(number(number.group()) - 1, 0, document.size() - 1);
        int column = number.find() ? Math.max(0, number(number.group()) - 1) : 0;
        tab.area().select(Document.at(line, Math.min(column, document.line(line).length())));
        return true;
    }

    private static int number(String words) {
        String digits = words.replaceAll("\\D", "");
        return digits.length() > 9 ? Integer.MAX_VALUE : Integer.parseInt(digits);
    }

    void showResults(Results.Collector found) {
        results.show(found);
        if (!split.getItems().contains(results)) {
            split.getItems().add(results);
            split.setDividerPositions(0.65);
        }
    }

    /** After asking, replaces in open texts, where it can be undone, and in files. */
    void replaceInFiles(FolderSearch search, Results.Collector found, Query.Ready query) {
        ButtonType yes = choice("find.replaceAll", ButtonBar.ButtonData.OK_DONE);
        String words =
                Texts.count("files.matches", found.count())
                        + Texts.count("files.in", found.files())
                        + (search.filesToWrite() > 0
                                ? "\n\n" + Texts.count("files.forGood", search.filesToWrite())
                                : "");
        if (ask(Alert.AlertType.WARNING, words, yes, ButtonType.CANCEL) != yes) {
            return;
        }
        int[] open = {0};
        for (Results.Source source : found.sources) {
            if (source.tab() != null && loadedTabs().contains(source.tab())) {
                change(
                        source.tab(), text("busy.replace"),
                        (text, cancel, progress) -> {
                            var here = new de.schliweb.notepadfx.core.Search(text, query, cancel);
                            return here.replace(
                                    de.schliweb.notepadfx.core.Search.all(text), progress);
                        },
                        done -> {
                            if (done.count() > 0) {
                                open[0]++;
                                source.tab().document().apply(
                                        0, source.tab().document().size(), done.text().lines());
                            }
                        });
            }
        }
        work.run(
                text("busy.replace"), search::replace,
                done -> {
                    String said = Texts.count("files.written", done.files() + (long) open[0]);
                    StringBuilder wrong = new StringBuilder();
                    if (!done.skipped().isEmpty()) {
                        wrong.append("\n\n").append(text("files.skipped")).append(names(done.skipped()));
                    }
                    if (!done.damaged().isEmpty()) {
                        wrong.append("\n\n").append(text("files.damaged")).append(names(done.damaged()));
                    }
                    if (!wrong.isEmpty()) {
                        ask(done.damaged().isEmpty() ? Alert.AlertType.INFORMATION : Alert.AlertType.ERROR,
                                said + wrong, ButtonType.OK);
                    }
                    say(said);
                });
    }

    private static String names(List<Path> files) {
        return "\n" + String.join("\n", files.stream().limit(15).map(Path::toString).toList())
                + (files.size() > 15 ? "\n…" : "");
    }

    // ---- Comparing

    private void compare(CompareTab.Side left, CompareTab.Side right) {
        CompareTab tab = new CompareTab(this, left, right);
        tab.setOnClosed(
                e -> {
                    tab.release();
                    neverEmpty();
                });
        add(tab);
    }

    /** Reading the other text takes a while: one of the two may have been closed meanwhile. */
    private void compareIfOpen(EditorTab tab, EditorTab other) {
        if (tabs.getTabs().contains(tab) && tabs.getTabs().contains(other) && tab.document() != null) {
            compare(side(tab), side(other));
        }
    }

    private static CompareTab.Side side(EditorTab tab) {
        return new CompareTab.Side(tab.document().title(), tab.document(), null);
    }

    private void compareTabs() {
        ifCurrent(
                tab -> {
                    List<EditorTab> others = editorTabs().stream().filter(one -> one != tab).toList();
                    if (others.isEmpty()) {
                        compareFile();
                        return;
                    }
                    if (others.size() == 1) {
                        load(others.getFirst(), other -> compareIfOpen(tab, other));
                        return;
                    }
                    ContextMenu choose = new ContextMenu();
                    MenuItem head = new MenuItem(text("compare.with", tab.document().title()));
                    head.setDisable(true);
                    choose.getItems().addAll(head, line());
                    for (EditorTab one : others) {
                        MenuItem item = new MenuItem(
                                one.document() == null ? one.waiting.title() : one.document().title());
                        item.setMnemonicParsing(false);
                        item.setOnAction(e -> load(one, other -> compareIfOpen(tab, other)));
                        choose.getItems().add(item);
                    }
                    var at = tabs.localToScreen(40, 40);
                    choose.show(stage, at.getX(), at.getY());
                });
    }

    private void compareFile() {
        ifCurrent(
                tab -> {
                    FileChooser chooser = new FileChooser();
                    folderOf(tab, chooser);
                    File chosen = chooser.showOpenDialog(stage);
                    if (chosen != null) {
                        open(chosen.toPath(), other -> {
                            if (other != tab && tabs.getTabs().contains(tab)) {
                                compare(side(tab), side(other));
                            }
                        });
                    }
                });
    }

    /** What has changed since the text was saved. */
    private void compareSaved() {
        ifCurrent(
                tab -> {
                    Document document = tab.document();
                    if (document.file == null) {
                        say(text("compare.noFile"));
                        return;
                    }
                    work.run(
                            text("busy.compare"),
                            (cancel, progress) ->
                                    Disk.read(document.file, document.savedEncoding(), cancel, progress),
                            read -> compare(
                                    new CompareTab.Side(text("compare.saved", document.title()), null, read.text()),
                                    side(tab)));
                });
    }

    /** For trial runs. */
    TabPane tabPane() {
        return tabs;
    }

    void stop() throws IOException {
        stopped = true;
        watchAgain.stop();
        watcher.cancel();
        keeper.finish(5);
        watcher.finish(1);
    }
}
