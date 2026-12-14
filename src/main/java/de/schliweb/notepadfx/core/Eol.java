package de.schliweb.notepadfx.core;

/** How the lines of a file end. */
public enum Eol {
    LF("\n"),
    CRLF("\r\n"),
    CR("\r");

    public final String text;

    Eol(String text) {
        this.text = text;
    }

    public static Eol ofSystem() {
        return System.lineSeparator().equals("\r\n") ? CRLF : LF;
    }
}
