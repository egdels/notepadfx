package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.Lines;
import jfx.incubator.scene.control.richtext.TextPos;
import jfx.incubator.scene.control.richtext.model.BasicTextModel;
import jfx.incubator.scene.control.richtext.model.StyleAttributeMap;

/** Gives JavaFX's text area our {@link Lines}. Notes what it removes, for undo. */
final class Buffer implements BasicTextModel.Content {

    /** Beyond so many lines what is removed is noted by reference, not as text. */
    static final int MANY = 1000;

    final Lines lines;

    private String removed = "";
    private long[] removedLines;

    Buffer(Lines lines) {
        this.lines = lines;
    }

    /** What went since the last call: a text, or null if {@link #takeRemovedLines} has it. */
    String takeRemoved() {
        String taken = removedLines == null ? removed : null;
        removed = "";
        return taken;
    }

    long[] takeRemovedLines() {
        long[] taken = removedLines;
        removedLines = null;
        return taken;
    }

    @Override
    public int size() {
        return lines.size();
    }

    @Override
    public String getText(int index) {
        // When a text gets shorter, the text area moves its selection first and then what it shows, and
        // draws in between.
        return index < lines.size() ? lines.line(index) : "";
    }

    @Override
    public int insertTextSegment(int index, int offset, String text, StyleAttributeMap attrs) {
        String line = lines.line(index);
        lines.set(index, line.substring(0, offset) + text + line.substring(offset));
        return text.length();
    }

    @Override
    public void insertLineBreak(int index, int offset) {
        String line = lines.line(index);
        lines.insert(index + 1, line.substring(offset));
        if (offset < line.length()) {
            lines.set(index, line.substring(0, offset));
        }
    }

    @Override
    public void removeRange(TextPos start, TextPos end) {
        int first = start.index();
        int last = end.index();
        if (last - first > MANY) {
            removedLines = lines.references(first, last + 1);
        } else {
            removed = text(first, start.offset(), last, end.offset());
        }
        String rest = lines.line(last).substring(end.offset());
        lines.set(first, lines.line(first).substring(0, start.offset()) + rest);
        if (last > first) {
            lines.remove(first + 1, last + 1);
        }
    }

    String text(int line, int column, int endLine, int endColumn) {
        if (line == endLine) {
            return lines.line(line).substring(column, endColumn);
        }
        StringBuilder out = new StringBuilder(lines.line(line).substring(column));
        for (int i = line + 1; i < endLine; i++) {
            out.append('\n').append(lines.line(i));
        }
        return out.append('\n').append(lines.line(endLine), 0, endColumn).toString();
    }

    @Override
    public boolean isWritable() {
        return true;
    }
}
