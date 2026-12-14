package de.schliweb.notepadfx.ui;

import static de.schliweb.notepadfx.ui.Texts.text;

import de.schliweb.notepadfx.core.Language;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;

/** Lets the person choose the files that open here on a double click. */
final class FileTypesDialog extends Dialog<Set<Language>> {

    final CheckBox all = new CheckBox(text("fileTypes.all"));
    final List<CheckBox> boxes = new ArrayList<>();

    FileTypesDialog(Set<Language> chosen) {
        GridPane grid = new GridPane(24, 6);
        for (Language one : Language.values()) {
            CheckBox box = new CheckBox(one.label);
            box.setSelected(chosen.contains(one));
            box.setUserData(one);
            box.setOnAction(e -> showAll());
            boxes.add(box);
            Label endings = new Label(one.opened().stream().map(e -> "." + e).collect(Collectors.joining(" ")));
            endings.setOpacity(0.7);
            grid.addRow(grid.getRowCount(), box, endings);
        }
        all.setOnAction(e -> {
            all.setIndeterminate(false);
            boxes.forEach(box -> box.setSelected(all.isSelected()));
        });
        showAll();
        Label note = new Label(text("fileTypes.note"));
        note.setOpacity(0.7);
        getDialogPane().setContent(new VBox(12, new Label(text("fileTypes.head")), all, grid, note));
        setTitle("NotepadFX");
        ButtonType set = new ButtonType(text("fileTypes.set"), ButtonBar.ButtonData.OK_DONE);
        getDialogPane().getButtonTypes().setAll(set, ButtonType.CANCEL);
        setResultConverter(button -> button == set ? chosen() : null);
    }

    private void showAll() {
        long on = boxes.stream().filter(CheckBox::isSelected).count();
        all.setSelected(on == boxes.size());
        all.setIndeterminate(on > 0 && on < boxes.size());
    }

    Set<Language> chosen() {
        Set<Language> chosen = EnumSet.noneOf(Language.class);
        boxes.stream().filter(CheckBox::isSelected).forEach(box -> chosen.add((Language) box.getUserData()));
        return chosen;
    }
}
