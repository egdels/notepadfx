package de.schliweb.notepadfx.ui;

import static de.schliweb.notepadfx.ui.Texts.text;

import de.schliweb.notepadfx.core.Cancel;
import de.schliweb.notepadfx.core.Search;
import de.schliweb.notepadfx.core.Search.Hit;
import de.schliweb.notepadfx.core.Snapshot;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javafx.collections.FXCollections;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.OverrunStyle;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;

/** The list of matches. */
final class Results extends BorderPane {

    /** More rows than anyone reads; the number of all is still right. */
    static final int MOST = 10_000;

    /** A text with matches. {@code tab} if it is open, else {@code file}. */
    record Source(String name, Path file, EditorTab tab, long count) {}

    /** A match, with some of its line around it. */
    record Row(Source source, Hit hit, String before, String match, String after) {}

    /** Gathers matches in the background. */
    static final class Collector {
        final List<Object> rows = new ArrayList<>();

        /** All texts with matches, also those beyond the rows. */
        final List<Source> sources = new ArrayList<>();

        private long count;
        private int files;
        private int hits;
        final List<Path> skipped = new ArrayList<>();

        int room() {
            return MOST - hits;
        }

        long count() {
            return count;
        }

        int files() {
            return files;
        }

        void add(
                String name, Path file, EditorTab tab, Snapshot text, Search.Found found,
                Cancel cancel) {
            if (found.count() == 0) {
                return;
            }
            Source source = new Source(name, file, tab, found.count());
            sources.add(source);
            files++;
            count += found.count();
            if (found.hits().isEmpty()) {
                return;
            }
            rows.add(source);
            int shown = -1;
            String line = "";
            for (Hit hit : found.hits()) {
                cancel.check();
                hits++;
                if (hit.line() != shown) { // a long line with many matches is read once
                    shown = hit.line();
                    line = text.line(shown);
                }
                int end = hit.endLine() == hit.line() ? hit.endColumn() : line.length();
                int from = Math.max(0, hit.column() - 60);
                String before = line.substring(from, hit.column());
                rows.add(
                        new Row(
                                source, hit, from > 0 ? "…" + before : before.stripLeading(),
                                line.substring(hit.column(), Math.min(end, hit.column() + 200)),
                                line.substring(end, Math.min(line.length(), end + 200))));
            }
        }
    }

    private final ListView<Object> list = new ListView<>();
    private final Label title = new Label();

    Results(java.util.function.Consumer<Row> open, Runnable close) {
        getStyleClass().add("results");
        Button hide = new Button("✕");
        hide.setAccessibleText(text("results.close"));
        hide.setOnAction(e -> close.run());
        BorderPane head = new BorderPane();
        head.setLeft(title);
        head.setRight(hide);
        head.getStyleClass().add("results-head");
        setTop(head);
        setCenter(list);
        list.setFixedCellSize(24);
        list.setCellFactory(view -> new Cell());
        list.setOnMouseClicked(
                e -> {
                    if (list.getSelectionModel().getSelectedItem() instanceof Row row) {
                        open.accept(row);
                    }
                });
        list.setOnKeyPressed(
                e -> {
                    if (e.getCode() == KeyCode.ENTER
                            && list.getSelectionModel().getSelectedItem() instanceof Row row) {
                        open.accept(row);
                    } else if (e.getCode() == KeyCode.ESCAPE) {
                        close.run();
                    }
                });
    }

    void show(Collector found) {
        list.setItems(FXCollections.observableList(found.rows));
        list.scrollTo(0);
        String words =
                found.count == 0
                        ? text("find.none")
                        : Texts.count("find.count", found.count)
                                + (found.files > 1 ? text("results.files", Texts.number(found.files)) : "")
                                + (found.count > found.hits
                                        ? text("results.first", Texts.number(found.hits))
                                        : "");
        title.setText(
                words + (found.skipped.isEmpty()
                        ? "" : Texts.count("results.skipped", found.skipped.size())));
    }

    private static final class Cell extends ListCell<Object> {
        @Override
        protected void updateItem(Object item, boolean empty) {
            super.updateItem(item, empty);
            setText(null);
            getStyleClass().remove("source");
            if (empty || item == null) {
                setGraphic(null);
            } else if (item instanceof Source source) {
                getStyleClass().add("source");
                setGraphic(null);
                setText(source.name + "  (" + Texts.number(source.count) + ")");
            } else if (item instanceof Row row) {
                Label number = part(Texts.number(row.hit.line() + 1L), "line-number");
                Label match = part(row.match.isEmpty() ? "|" : row.match, "match");
                match.setMinWidth(USE_PREF_SIZE);
                Label before = part(row.before, "around");
                before.setTextOverrun(OverrunStyle.LEADING_ELLIPSIS);
                setGraphic(new HBox(number, before, match, part(row.after, "around")));
            }
        }

        private static Label part(String text, String style) {
            Label label = new Label(text.replace('\t', ' '));
            label.getStyleClass().addAll("code", style);
            return label;
        }
    }
}
