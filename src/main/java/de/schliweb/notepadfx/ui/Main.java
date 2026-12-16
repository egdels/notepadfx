package de.schliweb.notepadfx.ui;

import java.io.IOException;

/**
 * Where the app begins. Not in {@link App}: for a class of that kind Java starts JavaFX at once, and
 * a second start, which only hands over its files, would never end.
 */
public final class Main {

    private Main() {}

    public static void main(String[] files) throws IOException {
        App.run(WindowsFiles.arguments(files));
    }
}
