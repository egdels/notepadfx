package de.schliweb.notepadfx.ui;

import java.util.function.IntSupplier;
import java.util.function.IntUnaryOperator;
import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.scene.text.Text;
import jfx.incubator.scene.control.richtext.SideDecorator;

/** The numbers beside the lines, at the same height as the text also where a line is wrapped. */
final class Numbers implements SideDecorator {

    private final IntSupplier most;
    private final IntUnaryOperator line;

    /**
     * @param most the highest number there is
     * @param line gives the line in a row, or -1 for none
     */
    Numbers(IntSupplier most, IntUnaryOperator line) {
        this.most = most;
        this.line = line;
    }

    @Override
    public double getPrefWidth(double viewWidth) {
        return 0; // as wide as the node to measure
    }

    @Override
    public Node getMeasurementNode(int index) {
        // As wide for a short text as for one of a thousand lines: it should not move while typing.
        return number(Texts.number(Math.max(1000, most.getAsInt())).replaceAll("\\d", "8"));
    }

    @Override
    public Node getNode(int row) {
        int number = line.applyAsInt(row);
        return number < 0 ? number("") : number(Texts.number(number + 1L));
    }

    private static StackPane number(String text) {
        Text shown = new Text(text);
        shown.getStyleClass().add("line-number-text");
        StackPane all = new StackPane(shown);
        all.getStyleClass().add("line-number");
        all.setMinHeight(1);
        all.setPrefHeight(1); // the line says how high it is
        all.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);
        return all;
    }
}
