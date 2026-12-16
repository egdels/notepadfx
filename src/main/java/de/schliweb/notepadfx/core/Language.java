package de.schliweb.notepadfx.core;

import de.schliweb.notepadfx.core.CodeLexer.Quote;
import de.schliweb.notepadfx.core.Lexer.Kind;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The kinds of text that are coloured. */
public enum Language {
    PLAIN("Text", null, "txt log csv"),
    CSS("CSS", "/*", "css scss less"),
    HTML("HTML", "<!--", "html htm xhtml vue"),
    INI("INI", ";", "ini cfg conf toml editorconfig desktop"),
    JAVA("Java", "//", "java kt kts gradle groovy"),
    JAVASCRIPT("JavaScript", "//", "js mjs cjs ts jsx tsx"),
    JSON("JSON", "//", "json jsonc jsonl geojson webmanifest"),
    MARKDOWN("Markdown", null, "md markdown"),
    PROPERTIES("Properties", "#", "properties"),
    PYTHON("Python", "#", "py pyw"),
    SHELL("Shell", "#", "sh bash zsh command env"),
    SQL("SQL", "--", "sql"),
    XML("XML", "<!--", "xml xsd xsl xslt svg fxml pom plist rss wsdl kml gpx iml"),
    YAML("YAML", "#", "yml yaml");

    /** Files that a double click starts. The build reads this line and those above as well. */
    private static final Set<String> STARTED = Set.of("command", "desktop");

    public final String label;

    /** What a comment starts with, or null. */
    public final String comment;

    private final List<String> endings;
    public final Lexer lexer;

    Language(String label, String comment, String endings) {
        this.label = label;
        this.comment = comment;
        this.endings = List.of(endings.split(" "));
        this.lexer = lexer(name());
    }

    /** By the file's name or, if that says nothing, its first line. */
    public static Language of(String fileName, String firstLine) {
        String name = fileName.toLowerCase(Locale.ROOT);
        String ending = name.substring(name.lastIndexOf('.') + 1);
        for (Language one : values()) {
            if (name.contains(".") && one.endings.contains(ending)) {
                return one;
            }
        }
        String start = firstLine.stripLeading().toLowerCase(Locale.ROOT);
        if (start.startsWith("#!")) {
            return start.contains("python") ? PYTHON : start.contains("node") ? JAVASCRIPT : SHELL;
        }
        if (start.startsWith("<!doctype html") || start.startsWith("<html")) {
            return HTML;
        }
        return start.startsWith("<?xml") ? XML : PLAIN;
    }

    /**
     * The endings of files that a double click may open here. Not those that are started by it: they
     * could no longer be.
     */
    public List<String> opened() {
        return endings.stream().filter(one -> !STARTED.contains(one)).toList();
    }

    private static Set<String> words(String words) {
        return Set.of(words.split(" "));
    }

    private static Lexer lexer(String name) {
        CodeLexer code = new CodeLexer();
        Quote single = Quote.one("'");
        Quote normal = Quote.one("\"");
        switch (name) {
            case "JAVA" -> {
                code.keywords = words("abstract assert boolean break byte case catch char class const"
                        + " continue default do double else enum exports extends false final finally"
                        + " float for goto if implements import instanceof int interface long module"
                        + " native new non-sealed null open opens package permits private protected"
                        + " provides public record requires return sealed short static strictfp super"
                        + " switch synchronized this throw throws to transient transitive true try"
                        + " uses var void volatile when while with yield fun val object override"
                        + " companion def in is as lateinit suspend");
                code.lineComments = new String[] {"//"};
                code.open = "/*";
                code.close = "*/";
                code.quotes = List.of(Quote.many("\"\"\""), normal, single);
                code.meta = "@";
                code.capitalTypes = true;
            }
            case "JAVASCRIPT" -> {
                code.keywords = words("abstract any as async await boolean break case catch class const"
                        + " continue debugger declare default delete do else enum export extends false"
                        + " finally for from function get if implements import in infer instanceof"
                        + " interface is keyof let namespace never new null number of private"
                        + " protected public readonly return set static string super switch this throw"
                        + " true try type typeof undefined unknown var void while with yield");
                code.lineComments = new String[] {"//"};
                code.open = "/*";
                code.close = "*/";
                code.quotes = List.of(normal, single, Quote.many("`"));
                code.expressions = true;
                code.word = "$";
                code.meta = "@";
                code.capitalTypes = true;
            }
            case "JSON" -> {
                code.keywords = words("true false null");
                code.lineComments = new String[] {"//"};
                code.open = "/*";
                code.close = "*/";
                code.quotes = List.of(normal);
                code.names = true;
            }
            case "PYTHON" -> {
                code.keywords = words("False None True and as assert async await break case class"
                        + " continue def del elif else except finally for from global if import in is"
                        + " lambda match nonlocal not or pass raise return self try while with yield");
                code.lineComments = new String[] {"#"};
                code.quotes = List.of(Quote.many("\"\"\""), Quote.many("'''"), normal, single);
                code.meta = "@";
                code.capitalTypes = true;
            }
            case "SQL" -> {
                code.anyCase = true;
                code.keywords = words("add all alter and any as asc auto_increment begin between bigint"
                        + " blob boolean by cascade case cast char check coalesce collate column commit"
                        + " constraint count create cross current_date current_timestamp cursor database"
                        + " date datetime decimal declare default delete desc distinct double drop else"
                        + " end except exec exists explain false fetch float for foreign from full"
                        + " function grant group having if in index inner insert int integer intersect"
                        + " interval into is join key lateral left like limit max merge min not null"
                        + " numeric offset on or order outer over partition primary procedure real"
                        + " recursive references rename replace returning returns revoke right rollback"
                        + " row rows select set smallint sum table temporary text then time timestamp"
                        + " to transaction trigger true truncate union unique update using values"
                        + " varchar view when where window with avg");
                code.lineComments = new String[] {"--"};
                code.open = "/*";
                code.close = "*/";
                code.quotes = List.of(
                        new Quote("'", "'", true, false, true), new Quote("\"", "\"", false, false),
                        new Quote("`", "`", false, false));
            }
            case "SHELL" -> {
                code.keywords = words("if then elif else fi case esac for select while until do done in"
                        + " function time return exit break continue export local readonly declare"
                        + " unset shift set source alias eval exec trap echo printf read cd test true"
                        + " false");
                code.lineComments = new String[] {"#"};
                code.commentAfterSpace = true;
                code.shell = true;
                code.quotes = List.of(Quote.many("\""), new Quote("'", "'", true, false));
                code.meta = "$";
                code.word = "-";
            }
            case "CSS" -> {
                return new Css();
            }
            case "XML", "HTML" -> {
                return new Markup(name.equals("HTML"));
            }
            case "PROPERTIES" -> {
                return (line, state, sink) -> {
                    String start = line.stripLeading();
                    int from = line.length() - start.length();
                    if (state == 0 && (start.startsWith("#") || start.startsWith("!"))) {
                        sink.part(from, line.length(), Kind.COMMENT);
                        return 0;
                    }
                    int at = from;
                    if (state == 0) {
                        while (at < line.length() && "=: \t".indexOf(line.charAt(at)) < 0) {
                            at += line.charAt(at) == '\\' ? 2 : 1;
                        }
                        at = Math.min(at, line.length());
                        if (at > from) {
                            sink.part(from, at, Kind.NAME);
                        }
                    }
                    int slashes = 0;
                    while (slashes < line.length()
                            && line.charAt(line.length() - 1 - slashes) == '\\') {
                        slashes++;
                    }
                    return slashes % 2;
                };
            }
            case "INI" -> {
                return rules(
                        "(?<COMMENT>^\\s*[;#].*|(?<=\\s)#.*)|(?<HEADING>^\\s*\\[.*\\])" // repeats are possessive, or long values take for ever
                                + "|(?<NAME>^\\s*[^=:\\s][^=:]*+(?=[=:]))|(?<STRING>\"[^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+(?:\"|$)|'[^']*+')"
                                + "|(?<KEYWORD>\\b(?:true|false|yes|no|on|off)\\b)"
                                + "|(?<NUMBER>(?<![\\w.])-?\\d[\\d._]*(?![\\w.]))");
            }
            case "YAML" -> {
                // A name is at the start of a line, or within { } after a comma, and not endlessly long.
                // What comes before it is part of the match, not of the name: looking back from every
                // place of a long line would take a microsecond for each character.
                Lexer yaml = rules(
                        "(?<COMMENT>(?:^|(?<=\\s))#.*)|(?<META>^(?:---|\\.\\.\\.).*|[&*][\\w-]+|!!?\\w+)"
                                + "|(?:^(?:[ ?-]{0,80}\\s)?|[{,]\\s{0,20}+)"
                                + "(?<NAME>\"[^\"]{0,300}+\"|'[^']{0,300}+'|[^\\s#\"':{}\\[\\],&*!-][^#:]{0,300}?)"
                                + "(?=\\s{0,20}:(?:\\s|$))"
                                + "|(?<STRING>\"[^\"\\\\]*+(?:\\\\.[^\"\\\\]*+)*+(?:\"|$)|'[^']*+(?:''[^']*+)*+')"
                                + "|(?<KEYWORD>(?<=[\\s:,\\[])(?:true|false|null|yes|no|on|off|~)(?=\\s{0,20}(?:[,\\]}#]|$)))"
                                + "|(?<NUMBER>(?<=[\\s:,\\[])-?\\d[\\d._]*+(?=\\s{0,20}(?:[,\\]}#]|$)))");
                // After | or > the lines indented further are text. The state: 0, or 1 and the
                // indent of the line with the |.
                return (line, state, sink) -> {
                    int indent = 0;
                    while (indent < line.length() && line.charAt(indent) == ' ') {
                        indent++;
                    }
                    if (state > 0 && (indent == line.length() || indent > state - 1)) {
                        if (indent < line.length()) {
                            sink.part(indent, line.length(), Kind.STRING);
                        }
                        return state;
                    }
                    yaml.line(line, 0, sink);
                    return BLOCK.matcher(line).find() ? 1 + Math.min(indent, 120) : 0;
                };
            }
            case "MARKDOWN" -> {
                Lexer text = rules(
                        "(?<HEADING>^#{1,6}\\s.*)|(?<COMMENT>^\\s*>.*)|(?<STRING>(?<!`)(?<ticks>`{1,9}+)(?!`).{1,2000}?(?<!`)\\k<ticks>(?!`))"
                                + "|(?<KEYWORD>\\*\\*[^*]{1,2000}+\\*\\*|__[^_]{1,2000}+__)|(?<META>^\\s*(?:[-*+]|\\d+\\.)(?=\\s))"
                                + "|(?<NAME>!?\\[[^\\[\\]]{0,1000}+\\]\\([^)]{0,2000}+\\))|(?<TYPE>(?<!\\w)[*_][^*_\\s][^*_]{0,2000}+[*_](?!\\w))");
                // The state: 0, or how many marks the open block has, plus 60 for those of ~~~.
                return (line, state, sink) -> {
                    String start = line.stripLeading();
                    char mark = start.isEmpty() ? ' ' : start.charAt(0);
                    int marks = 0;
                    while (marks < start.length() && start.charAt(marks) == mark && marks < 59) {
                        marks++;
                    }
                    boolean fence = marks >= 3 && (mark == '`' || mark == '~');
                    int now = fence ? marks + (mark == '~' ? 60 : 0) : 0;
                    boolean fenced = state > 0 && state < AFTER_TEXT;
                    boolean end = fence && fenced && now / 60 == state / 60 && now >= state
                            && start.substring(marks).isBlank();
                    boolean begin = fence && !fenced
                            && (mark == '~' || start.indexOf('`', marks) < 0);
                    if (fenced || begin) {
                        if (!line.isEmpty()) {
                            sink.part(0, line.length(), Kind.STRING);
                        }
                        return end ? 0 : begin ? now : state;
                    }
                    if (start.isEmpty()) {
                        return state == IN_LIST ? IN_LIST : 0;
                    }
                    // Indented by four, after an empty line or more such code, is code; in a list
                    // it is what the item says further.
                    boolean indented = line.startsWith("    ") || line.startsWith("\t");
                    if (indented && (state == 0 || state == CODE)) {
                        sink.part(0, line.length(), Kind.STRING);
                        return CODE;
                    }
                    text.line(line, 0, sink);
                    return mark == '#' ? 0
                            : ITEM.matcher(start).lookingAt() || indented && state == IN_LIST ? IN_LIST
                            : AFTER_TEXT;
                };
            }
            default -> {
                return null;
            }
        }
        return code;
    }

    /** Markdown, besides 0 and fences: after a line of text, within indented code, within a list. */
    private static final int AFTER_TEXT = 120;
    private static final int CODE = 121;
    private static final int IN_LIST = 122;
    private static final Pattern ITEM = Pattern.compile("(?:[-*+]|\\d{1,9}[.)])\\s");

    /** A YAML line after which comes a block of text: key: |, - >-, and the like. */
    private static final Pattern BLOCK =
            Pattern.compile("(?:^|[:\\-]\\s)\\s*+[|>][-+]?\\d?\\s*+(?:#.*)?$");

    /**
     * A lexer for lines that stand for themselves: the groups are named like the kinds, and what they
     * take is marked.
     */
    private static Lexer rules(String regex) {
        Pattern pattern = Pattern.compile(regex);
        List<Kind> kinds =
                java.util.Arrays.stream(Kind.values())
                        .filter(kind -> pattern.namedGroups().containsKey(kind.name()))
                        .toList();
        return (line, state, sink) -> {
            Matcher match = pattern.matcher(line);
            while (match.find()) {
                for (Kind kind : kinds) {
                    int start = match.start(kind.name());
                    if (start >= 0 && match.end(kind.name()) > start) {
                        sink.part(start, match.end(kind.name()), kind);
                        break;
                    }
                }
            }
            return 0;
        };
    }

    /**
     * XML and HTML. States: 0 text, 1 comment, 2 within a tag, 3 " and 4 ' in a tag, 5 CDATA. In HTML
     * also 6 to 8 as 2 to 4 in a script's tag and 9 to 11 in that of a style; from 12 on the script's
     * own states and from {@link #STYLE} on those of the style.
     */
    private record Markup(boolean html) implements Lexer {
        private static final int SCRIPT = 12;
        private static final int STYLE = 24;

        @Override
        public int line(String line, int state, Sink sink) {
            int at = 0;
            int length = line.length();
            int tag = 0; // how much is added to the states 2 to 4: for which element it is
            if (state >= 6 && state < SCRIPT) {
                tag = state / 3 * 3 - 2;
                state -= tag;
            }
            if (state >= SCRIPT && line.isEmpty()) {
                return within(line, state, sink);
            }
            while (at < length) {
                int from = at;
                if (state >= SCRIPT) {
                    int end = end(line, at, state < STYLE ? "</script" : "</style");
                    String inside = line.substring(at, end < 0 ? length : end);
                    int shift = at;
                    int next = within(
                            inside, state, (a, b, kind) -> sink.part(a + shift, b + shift, kind));
                    if (end < 0) {
                        return next;
                    }
                    at = end;
                    state = 0;
                    continue;
                }
                switch (state) {
                    case 1, 5 -> {
                        String close = state == 1 ? "-->" : "]]>";
                        int end = line.indexOf(close, at);
                        at = end < 0 ? length : end + 3;
                        sink.part(from, at, state == 1 ? Kind.COMMENT : Kind.STRING);
                        state = end < 0 ? state : 0;
                    }
                    case 3, 4 -> {
                        int end = line.indexOf(state == 3 ? '"' : '\'', at);
                        at = end < 0 ? length : end + 1;
                        sink.part(from, at, Kind.STRING);
                        state = end < 0 ? state : 2;
                    }
                    case 2 -> {
                        char c = line.charAt(at);
                        if (c == '>') {
                            at++;
                            sink.part(from, at, Kind.TAG);
                            boolean empty = at > 1 && line.charAt(at - 2) == '/';
                            state = empty || tag == 0 ? 0 : tag == 4 ? SCRIPT : STYLE;
                            tag = 0;
                        } else if (c == '"' || c == '\'') {
                            int end = line.indexOf(c, at + 1);
                            at = end < 0 ? length : end + 1;
                            sink.part(from, at, Kind.STRING);
                            state = end >= 0 ? 2 : c == '"' ? 3 : 4;
                        } else if (c == '/' || c == '?') {
                            at++;
                            sink.part(from, at, Kind.TAG);
                        } else if (Character.isWhitespace(c) || c == '=') {
                            at++;
                        } else {
                            while (at < length && " \t=>/\"'?".indexOf(line.charAt(at)) < 0) {
                                at++;
                            }
                            sink.part(from, at, Kind.NAME);
                        }
                    }
                    default -> {
                        int open = line.indexOf('<', at);
                        while (open >= 0 && !isTag(line, open)) {
                            open = line.indexOf('<', open + 1);
                        }
                        int entity = line.indexOf('&', at);
                        if (entity >= 0 && (open < 0 || entity < open)) {
                            int end = line.indexOf(';', entity);
                            boolean right = end > 0 && end - entity < 12;
                            at = right ? end + 1 : entity + 1;
                            if (right) {
                                sink.part(entity, at, Kind.META);
                            }
                        } else if (open < 0) {
                            at = length;
                        } else if (line.startsWith("<!--", open)) {
                            at = open + 4;
                            sink.part(open, at, Kind.COMMENT);
                            state = 1;
                        } else if (line.startsWith("<![CDATA[", open)) {
                            at = open + 9;
                            sink.part(open, at, Kind.META);
                            state = 5;
                        } else {
                            at = open + 1;
                            while (at < length && "/?!".indexOf(line.charAt(at)) >= 0) {
                                at++;
                            }
                            while (at < length && " \t>/".indexOf(line.charAt(at)) < 0) {
                                at++;
                            }
                            if (at - open > 1) {
                                sink.part(open, at, Kind.TAG);
                                state = 2;
                                String name = line.substring(open + 1, at);
                                tag = !html ? 0 : name.equalsIgnoreCase("script") ? 4
                                        : name.equalsIgnoreCase("style") ? 7 : 0;
                            }
                        }
                    }
                }
            }
            return state >= 2 && state <= 4 ? state + tag : state;
        }

        /** In a text a &lt; may also stand for itself: then no name follows. */
        private static boolean isTag(String line, int at) {
            return at + 1 < line.length()
                    && (Character.isLetter(line.charAt(at + 1))
                            || "/!?_:".indexOf(line.charAt(at + 1)) >= 0);
        }

        private static int end(String line, int from, String end) {
            for (int i = line.indexOf('<', from); i >= 0; i = line.indexOf('<', i + 1)) {
                if (line.regionMatches(true, i, end, 0, end.length())) {
                    return i;
                }
            }
            return -1;
        }

        private static int within(String line, int state, Sink sink) {
            boolean script = state < STYLE;
            int first = script ? SCRIPT : STYLE;
            return first + (script ? JAVASCRIPT : CSS).lexer.line(line, state - first, sink);
        }
    }

    /** CSS. The state: twice as many braces as are open; odd ones are within a comment there. */
    private record Css() implements Lexer {
        /** More braces than that within each other are not told apart: the state must stay small. */
        private static final int MOST = 45;

        /** Whether a selector goes on here: a brace comes before the value's or the block's end. */
        private static boolean opens(String line, int at) {
            for (; at < line.length(); at++) {
                char c = line.charAt(at);
                if (c == '{') {
                    return true;
                }
                if (c == ';' || c == '}') {
                    return false;
                }
            }
            return false;
        }

        private static final Pattern PART =
                Pattern.compile(
                        // url(//host/x) is no comment: the address is taken as a whole.
                        "(?<url>(?<![\\w-])url\\(\\s*+[^)\"'\\s]++\\s*+\\))"
                                + "|(?<open>/\\*)|(?<line>(?<![:\\w])//.*)|(?<string>\"[^\"]*\"|'[^']*')"
                                + "|(?<in>\\{)|(?<out>\\})|(?<meta>@[\\w-]+|--[\\w-]+|\\$[\\w-]+)"
                                + "|(?<color>#[0-9a-fA-F]{3,8}\\b)"
                                + "|(?<number>(?<![\\w-])-?\\.?\\d[\\d.]*(?:%|[a-z]+)?)"
                                + "|(?<name>[a-zA-Z-]+(?=\\s*:))|(?<selector>[.#]?[a-zA-Z][\\w-]*)");

        @Override
        public int line(String line, int state, Sink sink) {
            int at = 0;
            int depth = state / 2;
            if (state % 2 == 1) {
                int end = line.indexOf("*/");
                at = end < 0 ? line.length() : end + 2;
                if (at > 0) {
                    sink.part(0, at, Kind.COMMENT);
                }
                if (end < 0) {
                    return state;
                }
            }
            Matcher match = PART.matcher(line);
            while (at <= line.length() && match.find(at)) {
                at = match.end();
                Kind kind = null;
                boolean selects = depth == 0;
                if (match.group("open") != null) {
                    int end = line.indexOf("*/", at);
                    at = end < 0 ? line.length() : end + 2;
                    sink.part(match.start(), at, Kind.COMMENT);
                    if (end < 0) {
                        return depth * 2 + 1;
                    }
                } else if (match.group("in") != null) {
                    depth = Math.min(depth + 1, MOST);
                } else if (match.group("out") != null) {
                    depth = Math.max(0, depth - 1);
                } else if (match.group("line") != null) {
                    kind = Kind.COMMENT;
                } else if (match.group("string") != null || match.group("url") != null) {
                    kind = Kind.STRING;
                } else if (match.group("meta") != null) {
                    kind = Kind.META;
                } else if (match.group("color") != null) {
                    kind = selects || opens(line, at) ? Kind.TAG : Kind.NUMBER;
                } else if (match.group("number") != null) {
                    kind = Kind.NUMBER;
                } else if (match.group("name") != null && !selects && !opens(line, at)) {
                    kind = Kind.NAME;
                } else if (selects || opens(line, at)) {
                    kind = Kind.TAG;
                }
                if (kind != null) {
                    sink.part(match.start(), at, kind);
                }
            }
            return depth * 2;
        }
    }
}
