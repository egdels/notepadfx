package de.schliweb.notepadfx.core;

/**
 * Finds the parts of a line to be coloured. It goes line by line; what reaches into the next line,
 * such as a comment, is in the state handed on, a small number, 0 at the start of a text.
 */
public interface Lexer {

    /** What a part of a text is. */
    enum Kind {
        KEYWORD,
        TYPE,
        STRING,
        NUMBER,
        COMMENT,
        /** A name that something belongs to: an attribute, a property, a JSON name. */
        NAME,
        TAG,
        /** An annotation, a directive, a variable: what stands out from the code. */
        META,
        HEADING
    }

    /** Takes the parts, in their order and not overlapping. */
    interface Sink {
        void part(int from, int to, Kind kind);
    }

    /** Returns the state after {@code line}, from 0 to 127. */
    int line(String line, int state, Sink sink);
}
