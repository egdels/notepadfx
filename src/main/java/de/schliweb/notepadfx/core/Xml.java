package de.schliweb.notepadfx.core;

import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.Deque;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Sets XML or HTML anew, with or without line breaks. Only white space between tags changes. Where
 * an element holds text as well, where xml:space says so, and within comments, CDATA and attributes,
 * everything stays as it is. In HTML that also goes for pre, textarea, scripts and styles, and for
 * elements that hold words side by side, as a space between them is seen there. Nothing is looked up
 * or loaded.
 */
public final class Xml {

    private enum Kind {
        OPEN,
        CLOSE,
        EMPTY,
        TEXT,
        /** CDATA, which is text as well. */
        DATA,
        /** A comment, a processing instruction or the document type. */
        OTHER
    }

    private record Token(Kind kind, int from, int to, String name) {}

    private final String text;
    private final int firstLine;
    private final String indent;
    private final Cancel cancel;
    private final Store.Writer writer;
    private final boolean html;
    private final StringBuilder out = new StringBuilder();
    private int at;

    /** For each element in the order they open: whether what is inside stays as it is. */
    private final BitSet keep = new BitSet();

    private int number;

    private static final Pattern SPACE =
            Pattern.compile("\\sxml:space\\s*=\\s*[\"']preserve[\"']");

    private static final Set<String> VOID =
            Set.of("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta",
                    "param", "source", "track", "wbr");

    /** What is in them is no markup, or every space of it counts. */
    private static final Set<String> RAW = Set.of("script", "style", "textarea", "title");

    /** Within text, so the spaces around them count; the old ones too, still found in pages. */
    private static final Set<String> INLINE =
            Set.of("a", "abbr", "acronym", "audio", "b", "bdi", "bdo", "big", "blink", "br", "button",
                    "canvas", "cite", "code", "data", "del", "dfn", "em", "embed", "font", "i", "iframe",
                    "img", "input", "ins", "kbd", "label", "map", "mark", "math", "meter", "nobr",
                    "object", "output", "picture", "progress", "q", "rb", "rp", "rt", "rtc", "ruby",
                    "s", "samp", "select", "slot", "small", "span", "strike", "strong", "sub", "sup",
                    "svg", "textarea", "time", "tt", "u", "var", "video", "wbr");

    /** Elements whose end may be left out in HTML, and what ends them then. */
    private static final Map<String, Set<String>> ENDS =
            Map.ofEntries(
                    Map.entry("li", Set.of("li")),
                    Map.entry("dt", Set.of("dt", "dd")),
                    Map.entry("dd", Set.of("dt", "dd")),
                    Map.entry("option", Set.of("option", "optgroup")),
                    Map.entry("optgroup", Set.of("optgroup")),
                    Map.entry("tr", Set.of("tr", "tbody", "tfoot")),
                    Map.entry("td", Set.of("td", "th", "tr", "tbody", "tfoot")),
                    Map.entry("th", Set.of("td", "th", "tr", "tbody", "tfoot")),
                    Map.entry("thead", Set.of("tbody", "tfoot")),
                    Map.entry("tbody", Set.of("tbody", "tfoot")),
                    Map.entry("tfoot", Set.of()),
                    Map.entry("head", Set.of("body")),
                    Map.entry("body", Set.of()),
                    Map.entry("html", Set.of()),
                    Map.entry("p", Set.of("address", "article", "aside", "blockquote", "details",
                            "div", "dl", "fieldset", "figcaption", "figure", "footer", "form", "h1",
                            "h2", "h3", "h4", "h5", "h6", "header", "hr", "main", "menu", "nav", "ol",
                            "p", "pre", "section", "table", "ul")));

    private Xml(
            String text, int firstLine, String indent, boolean html, Cancel cancel,
            Store.Writer writer) {
        this.text = text;
        this.firstLine = firstLine;
        this.indent = indent;
        this.html = html;
        this.cancel = cancel;
        this.writer = writer;
    }

    /** Without {@code indent}, everything goes on one line as far as it may. */
    public static long[] format(
            Snapshot text, int from, int to, String indent, boolean html, Cancel cancel) {
        Store.Writer writer = text.store().new Writer();
        new Xml(text.text(from, to), from, indent, html, cancel, writer).run();
        return writer.finish();
    }

    /** What waits for an element's end. */
    private static final class Level {
        final Token open;
        /** Keep everything inside as it is. */
        final boolean keep;
        boolean children;

        Level(Token open, boolean keep) {
            this.open = open;
            this.keep = keep;
        }
    }

    private void run() {
        boolean keepAll = look();
        Deque<Level> levels = new ArrayDeque<>();
        boolean elements = false;
        Token token = next();
        int count = 0;
        while (token != null) {
            LineOps.check(count++, cancel);
            for (int i = closes(levels.stream().map(one -> one.open.name), token); i > 0; i--) {
                levels.pop();
            }
            Level level = levels.peek();
            boolean keep = level == null ? keepAll : level.keep;
            int start = token.from;
            switch (token.kind) {
                case OPEN -> {
                    elements = true;
                    if (!keep) {
                        newLine(levels.size());
                    }
                    if (level != null) {
                        level.children = true;
                    }
                    out.append(text, token.from, token.to);
                    boolean own = keeps();
                    levels.push(new Level(token, keep || own));
                }
                case CLOSE -> {
                    if (level == null || !level.open.name.equals(token.name)) {
                        throw wrong(
                                level == null
                                        ? FormatException.Reason.UNEXPECTED
                                        : FormatException.Reason.WRONG_END,
                                start, "</" + token.name + ">");
                    }
                    levels.pop();
                    if (level.children && !level.keep) {
                        newLine(levels.size());
                    }
                    out.append(text, token.from, token.to);
                }
                case TEXT, DATA -> {
                    if (!html && level == null && (token.kind == Kind.DATA || !isBlank(token))) {
                        int first = token.from;
                        while (isSpace(text.charAt(first))) {
                            first++;
                        }
                        throw wrong(
                                FormatException.Reason.UNEXPECTED, first,
                                text.substring(first, text.offsetByCodePoints(first, 1)));
                    }
                    if (keep) {
                        out.append(text, token.from, token.to);
                    }
                }
                default -> {
                    elements |= token.kind == Kind.EMPTY;
                    if (!keep) {
                        newLine(levels.size());
                    }
                    if (level != null) {
                        level.children = true;
                    }
                    out.append(text, token.from, token.to);
                }
            }
            token = next();
        }
        while (html && !levels.isEmpty() && ENDS.containsKey(levels.peek().open.name)) {
            levels.pop();
        }
        if (!levels.isEmpty()) {
            Token open = levels.peek().open;
            throw wrong(FormatException.Reason.NOT_CLOSED, open.from, "<" + open.name + ">");
        }
        if (!elements) {
            throw wrong(FormatException.Reason.EMPTY, 0, "");
        }
        Snapshot.split(out.toString(), writer);
    }

    /** How many of the {@code open} elements, the innermost first, HTML takes as ended by this tag. */
    private int closes(java.util.stream.Stream<String> open, Token token) {
        if (!html || token.kind != Kind.OPEN && token.kind != Kind.CLOSE && token.kind != Kind.EMPTY) {
            return 0;
        }
        int count = 0;
        for (var names = open.iterator(); names.hasNext(); ) {
            String name = names.next();
            Set<String> ends = ENDS.get(name);
            if (token.kind == Kind.CLOSE) {
                if (name.equals(token.name)) {
                    return count;
                }
                if (ends == null) {
                    return 0;
                }
            } else if (ends == null || !ends.contains(token.name)) {
                return count;
            }
            count++;
        }
        return token.kind == Kind.CLOSE ? 0 : count;
    }

    private void newLine(int depth) {
        if (indent == null) {
            return;
        }
        if (!out.isEmpty()) {
            if (out.length() > 1 << 20) { // whole lines need not wait
                Snapshot.split(out.toString(), writer);
                out.setLength(0);
            } else {
                out.append('\n');
            }
        }
        out.repeat(indent, depth);
    }

    /** What XML takes as white space. All else, such as a space of a certain width, is text. */
    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    private boolean isBlank(Token token) {
        for (int i = token.from; i < token.to; i++) {
            if (!isSpace(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Whether what is inside the element just opened stays as it is. */
    private boolean keeps() {
        return keep.get(number++);
    }

    /**
     * Looks through everything once and notes for each element whether what is inside stays as it
     * is: if xml:space asks for it, if it has text of its own, or if it has nothing but text. Returns
     * the same for what is outside of all elements, which only HTML may have.
     */
    private boolean look() {
        record Open(int number, String name, boolean[] children) {}
        Deque<Open> open = new ArrayDeque<>();
        boolean keepAll = false;
        int opened = 0;
        int count = 0;
        for (Token token = next(); token != null; token = next()) {
            LineOps.check(count++, cancel);
            for (int i = closes(open.stream().map(Open::name), token); i > 0; i--) {
                Open ended = open.pop();
                if (!ended.children[0]) {
                    keep.set(ended.number);
                }
            }
            Open parent = open.peek();
            boolean inline =
                    html && (token.kind == Kind.OPEN || token.kind == Kind.EMPTY)
                            && (INLINE.contains(token.name) || token.name.contains("-"));
            if (inline && parent == null) {
                keepAll = true;
            } else if (inline) {
                keep.set(parent.number);
            }
            switch (token.kind) {
                case OPEN -> {
                    if (parent != null) {
                        parent.children[0] = true;
                    }
                    if (SPACE.matcher(text).region(token.from, token.to).find()
                            || html && token.name.equals("pre")) {
                        keep.set(opened);
                    }
                    open.push(new Open(opened++, token.name, new boolean[1]));
                }
                case CLOSE -> {
                    if (parent != null) {
                        open.pop();
                        if (!parent.children[0]) {
                            keep.set(parent.number);
                        }
                    }
                }
                case TEXT, DATA -> {
                    if (token.kind == Kind.DATA || !isBlank(token)) {
                        if (parent != null) {
                            keep.set(parent.number);
                        } else {
                            keepAll = html;
                        }
                    }
                }
                default -> {
                    if (parent != null) {
                        parent.children[0] = true;
                    }
                }
            }
        }
        at = 0;
        raw = null;
        return keepAll;
    }

    /** The element just opened, if what is in it is no markup. */
    private String raw;

    private Token next() {
        if (at >= text.length()) {
            return null;
        }
        int from = at;
        if (raw != null) {
            String end = "</" + raw;
            raw = null;
            while (at < text.length() && !text.regionMatches(true, at, end, 0, end.length())) {
                at++;
            }
            if (at > from) {
                return new Token(Kind.TEXT, from, at, null);
            }
        }
        if (!isTag(at)) {
            do {
                at++;
            } while (at < text.length() && !isTag(at));
            return new Token(Kind.TEXT, from, at, null);
        }
        if (text.startsWith("<!--", at)) {
            return until("-->", Kind.OTHER, 4);
        }
        if (text.startsWith("<![CDATA[", at)) {
            return until("]]>", Kind.DATA, 9);
        }
        if (text.startsWith("<?", at)) {
            return until("?>", Kind.OTHER, 2);
        }
        if (text.startsWith("<!", at)) {
            return documentType();
        }
        boolean close = text.startsWith("</", at);
        int i = at + (close ? 2 : 1);
        int name = i;
        while (i < text.length() && isName(text.charAt(i))) {
            i++;
        }
        if (i == name) {
            throw wrong(FormatException.Reason.UNEXPECTED, from, "<");
        }
        String written = text.substring(name, i);
        String named = html ? written.toLowerCase(Locale.ROOT) : written;
        char quote = 0;
        char last = 0; // the last character outside quotes that is no space
        for (; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                quote = c == quote ? 0 : quote;
            } else if ((c == '"' || c == '\'') && last == '=') {
                quote = c; // only a value starts with one: in title=it's it is a letter
            } else if (c == '<') {
                break;
            } else if (c == '>') {
                at = i + 1;
                boolean empty = text.charAt(i - 1) == '/' || html && VOID.contains(named);
                if (html && !close && !empty && RAW.contains(named)) {
                    raw = named;
                }
                Kind kind =
                        close && !(html && VOID.contains(named))
                                ? Kind.CLOSE
                                : empty ? Kind.EMPTY : Kind.OPEN;
                return new Token(kind, from, at, named);
            }
            if (quote == 0 && !Character.isWhitespace(c)) {
                last = c;
            }
        }
        throw wrong(FormatException.Reason.NOT_CLOSED, from, "<" + (close ? "/" : "") + written);
    }

    /** Whether a tag or the like starts here. In HTML a &lt; may also stand for itself. */
    private boolean isTag(int index) {
        return text.charAt(index) == '<'
                && (!html
                        || index + 1 < text.length()
                                && (Character.isLetter(text.charAt(index + 1))
                                        || "/!?".indexOf(text.charAt(index + 1)) >= 0));
    }

    private static boolean isName(char c) {
        return !isSpace(c) && "<>/=\"'!?&".indexOf(c) < 0;
    }

    private Token until(String end, Kind kind, int skip) {
        int from = at;
        int found = text.indexOf(end, at + skip);
        if (found < 0) {
            throw wrong(
                    FormatException.Reason.NOT_CLOSED, from, text.substring(from, from + skip));
        }
        at = found + end.length();
        return new Token(kind, from, at, null);
    }

    /** {@code <!DOCTYPE ...>}, which may hold declarations in brackets. */
    private Token documentType() {
        int from = at;
        int depth = 0;
        char quote = 0;
        for (int i = at; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                quote = c == quote ? 0 : quote;
            } else if (text.startsWith("<!--", i)) {
                int end = text.indexOf("-->", i + 4);
                if (end < 0) {
                    break;
                }
                i = end + 2;
            } else if (text.startsWith("<?", i)) {
                int end = text.indexOf("?>", i + 2);
                if (end < 0) {
                    break;
                }
                i = end + 1;
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '<') {
                depth++;
            } else if (c == '>' && --depth == 0) {
                at = i + 1;
                return new Token(Kind.OTHER, from, at, null);
            }
        }
        throw wrong(FormatException.Reason.NOT_CLOSED, from, "<!");
    }

    private FormatException wrong(FormatException.Reason reason, int offset, String what) {
        int line = 0;
        int start = 0;
        for (int end; (end = text.indexOf('\n', start)) >= 0 && end < offset; start = end + 1) {
            line++;
        }
        return new FormatException(reason, firstLine + line, offset - start, what);
    }
}
