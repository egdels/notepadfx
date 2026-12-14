/** A text editor. */
module de.schliweb.notepadfx {
    requires javafx.controls;
    requires jfx.incubator.input;
    requires jfx.incubator.richtext;

    exports de.schliweb.notepadfx.ui to
            javafx.graphics;

    opens de.schliweb.notepadfx.ui to
            javafx.graphics;
}
