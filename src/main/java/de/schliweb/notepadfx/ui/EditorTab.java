package de.schliweb.notepadfx.ui;

import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.Tab;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

/** A tab with a text. One taken over from the last run is read when it is first looked at. */
final class EditorTab extends Tab {

    private Document document;
    private EditorArea area;

    /** What the last run left, until it is read. */
    Session.Entry waiting;

    /** What waits for it to be read, or null if it is not being read. */
    java.util.List<java.util.function.Consumer<EditorTab>> loading;

    /** The state the copy for the next run was made of. */
    long keptVersion = -1;

    /** The name of that copy, or null. */
    String kept;

    /** While the file is watched, as {@code tail -f} does; else null. */
    Watching watching;

    /**
     * Where the file's last line starts, which is read again; negative before the first look. How
     * long the file was and which one it was, to notice it being emptied or put in place of another.
     */
    static final class Watching {
        long next = -1;
        long size;
        Object key;
        boolean reading;
        boolean gone;
    }

    EditorTab(Document document, EditorArea area) {
        show(document, area);
    }

    EditorTab(Session.Entry waiting) {
        this.waiting = waiting;
        kept = waiting.kept();
        setContent(new StackPane(new ProgressIndicator()));
        title(waiting.title(), kept != null, waiting.file() == null ? null : waiting.file().toString());
    }

    void show(Document document, EditorArea area) {
        this.document = document;
        this.area = area;
        waiting = null;
        setContent(area);
    }

    private void title(String name, boolean changed, String tip) {
        setText((changed ? "● " : "") + name);
        if (watching == null) {
            setGraphic(null);
        } else if (getGraphic() == null) {
            Region eye = new Region();
            eye.getStyleClass().add("watching");
            setGraphic(eye);
        }
        if (getTooltip() == null || !java.util.Objects.equals(getTooltip().getText(), tip)) {
            setTooltip(tip == null ? null : new Tooltip(tip));
        }
    }

    void refreshTitle() {
        if (document != null) {
            title(document.title(), !document.isSaved(),
                    document.file == null ? null : document.file.toString());
        }
    }

    /** Null until it is read. */
    Document document() {
        return document;
    }

    EditorArea area() {
        return area;
    }

    boolean isChanged() {
        return document == null ? kept != null : !document.isSaved();
    }

    java.nio.file.Path file() {
        return document == null ? waiting.file() : document.file;
    }
}
