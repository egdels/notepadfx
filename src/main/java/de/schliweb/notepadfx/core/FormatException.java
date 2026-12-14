package de.schliweb.notepadfx.core;

/** A text that cannot be formatted, and where it goes wrong. */
public final class FormatException extends RuntimeException {
    private static final long serialVersionUID = 1;

    /** What is wrong. */
    public enum Reason {
        UNEXPECTED,
        END,
        STRING,
        NUMBER,
        WORD,
        NOT_CLOSED,
        WRONG_END,
        EMPTY
    }

    public final Reason reason;
    public final int line;
    public final int column;
    /** The character, word or element it is about. */
    public final String what;

    FormatException(Reason reason, int line, int column, String what) {
        super(reason + " " + what + " at " + (line + 1) + ":" + (column + 1));
        this.reason = reason;
        this.line = line;
        this.column = column;
        this.what = what;
    }

    /** The same for a text that is part of another and begins there at a line and column. */
    public FormatException within(int firstLine, int firstColumn) {
        return new FormatException(
                reason, firstLine + line, line == 0 ? firstColumn + column : column, what);
    }
}
