package de.schliweb.notepadfx.core;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** For programming languages, which have much in common: words, texts, numbers, comments. */
final class CodeLexer implements Lexer {

    /**
     * How texts in quotes look.
     *
     * @param lines whether one may go over several lines
     * @param escape whether a backslash takes the next character with it
     * @param perhaps whether it does so only if the text ends on this line then
     */
    record Quote(String open, String close, boolean lines, boolean escape, boolean perhaps) {
        Quote(String open, String close, boolean lines, boolean escape) {
            this(open, close, lines, escape, false);
        }

        static Quote one(String mark) {
            return new Quote(mark, mark, false, true);
        }

        static Quote many(String mark) {
            return new Quote(mark, mark, true, true);
        }
    }

    Set<String> keywords = Set.of();
    boolean anyCase;
    String[] lineComments = {};
    String open;
    String close;
    List<Quote> quotes = List.of();

    /** Characters that start a word of their own kind, such as @ for annotations. */
    String meta = "";

    /** Characters that belong to a word besides letters, digits and the low line. */
    String word = "";

    boolean capitalTypes;

    /** Whether a text before a colon is a name. */
    boolean names;

    /** Whether # starts a comment only after white space, as in a shell. */
    boolean commentAfterSpace;

    /** Whether / may start an expression, as in JavaScript. */
    boolean expressions;

    /** Whether a backslash also counts outside of quotes, and << starts a text of its own. */
    boolean shell;

    @Override
    public int line(String line, int state, Sink sink) {
        int at = 0;
        int length = line.length();
        if (state >= HERE) {
            if (length > 0) {
                sink.part(0, length, Kind.STRING);
            }
            String end = line.strip();
            return END.matcher(end).matches() && here(end) == state ? 0 : state;
        }
        int after = 0; // the state after this line if nothing else goes over its end
        int[] reckoned = {0, 0}; // up to where (( and )) were counted, and how many are open
        if (state == 1) {
            int end = line.indexOf(close);
            at = end < 0 ? length : end + close.length();
            if (at > 0) {
                sink.part(0, at, Kind.COMMENT);
            }
            if (end < 0) {
                return 1;
            }
        } else if (state > 1) {
            Quote quote = quotes.get(state - 2);
            int end = end(line, 0, quote);
            at = end < 0 ? length : end;
            if (at > 0) {
                sink.part(0, at, Kind.STRING);
            }
            if (end < 0) {
                return state;
            }
        }
        while (at < length) {
            char c = line.charAt(at);
            int from = at;
            if (c == ' ' || c == '\t') {
                at++;
                continue;
            }
            if (open != null && line.startsWith(open, at)) {
                int end = line.indexOf(close, at + open.length());
                at = end < 0 ? length : end + close.length();
                sink.part(from, at, Kind.COMMENT);
                if (end < 0) {
                    return 1;
                }
                continue;
            }
            if (isComment(line, at)) {
                sink.part(from, length, Kind.COMMENT);
                return after;
            }
            if (shell && c == '<') {
                var here = HERE_STARTS.matcher(line).region(at, length);
                if (!reckoning(line, at, reckoned) && here.lookingAt()) {
                    after = here(here.group(1));
                    at = here.end();
                    sink.part(from, at, Kind.META);
                } else {
                    at += line.startsWith("<<<", at) ? 3 : 1;
                }
                continue;
            }
            if (shell && c == '\\') {
                at = Math.min(length, at + 2);
                continue;
            }
            if (expressions && c == '/' && mayStart(line, at)) {
                int end = expression(line, at);
                if (end > 0) {
                    at = end;
                    sink.part(from, at, Kind.STRING);
                    continue;
                }
            }
            Quote quote = null;
            int number = 0;
            for (; number < quotes.size(); number++) {
                if (line.startsWith(quotes.get(number).open, at)) {
                    quote = quotes.get(number);
                    break;
                }
            }
            if (quote != null) {
                int end = end(line, at + quote.open.length(), quote);
                at = end < 0 ? length : end;
                sink.part(from, at, names && isName(line, at) ? Kind.NAME : Kind.STRING);
                if (end < 0 && quote.lines) {
                    return number + 2;
                }
                continue;
            }
            if (c >= '0' && c <= '9' || c == '.' && at + 1 < length && isDigit(line.charAt(at + 1))) {
                at++;
                while (at < length
                        && (Character.isLetterOrDigit(line.charAt(at))
                                || line.charAt(at) == '_'
                                || line.charAt(at) == '.'
                                || (line.charAt(at) == '-' || line.charAt(at) == '+')
                                        && (line.charAt(at - 1) | 32) == 'e'
                                        && !line.startsWith("0x", from))) {
                    at++;
                }
                sink.part(from, at, Kind.NUMBER);
                continue;
            }
            if (isWord(c) || meta.indexOf(c) >= 0) {
                at++;
                if (meta.indexOf(c) >= 0 && at < length && line.charAt(at) == '{') {
                    int end = line.indexOf('}', at);
                    at = end < 0 ? length : end + 1;
                }
                while (at < length && isWord(line.charAt(at))) {
                    at++;
                }
                if (meta.indexOf(c) >= 0) {
                    if (at - from > 1) {
                        sink.part(from, at, Kind.META);
                    }
                    continue;
                }
                String word = line.substring(from, at);
                if (keywords.contains(anyCase ? word.toLowerCase(java.util.Locale.ROOT) : word)
                        && !(member(line, from) && !AFTER_DOT.contains(word))) {
                    sink.part(from, at, Kind.KEYWORD);
                } else if (capitalTypes && Character.isUpperCase(c)) {
                    sink.part(from, at, Kind.TYPE);
                }
                continue;
            }
            at++;
        }
        return after;
    }

    /** Words that are still the language's own after a dot, as in Foo.class or Outer.this. */
    private static final Set<String> AFTER_DOT = Set.of("class", "this", "super", "new");

    /** Whether the word at {@code from} follows a dot, as map.get does: then it is a name. */
    private static boolean member(String line, int from) {
        int at = from - 1;
        while (at >= 0 && (line.charAt(at) == ' ' || line.charAt(at) == '\t')) {
            at--;
        }
        return at >= 0 && line.charAt(at) == '.' && !(at >= 2 && line.startsWith("...", at - 2));
    }

    /** From this state on it is a text after << in a shell, with a number made of its last line. */
    private static final int HERE = 60;

    private static final Pattern HERE_STARTS =
            Pattern.compile("<<-?\\s{0,20}[\"'\\\\]?([A-Za-z_]\\w{0,60})[\"']?");
    private static final Pattern END = Pattern.compile("[A-Za-z_]\\w{0,60}");

    /**
     * The number of an end word. There are only 68 numbers for all words, so two words may share one:
     * a word in capitals and one in small letters, as EOF and pass, never do.
     */
    private static int here(String word) {
        boolean capitals = word.equals(word.toUpperCase(java.util.Locale.ROOT));
        return HERE + (capitals ? 0 : 34) + Math.floorMod(word.hashCode(), 34);
    }

    /**
     * Whether {@code at} is within (( )), where << shifts a number and starts no text. Counts on from
     * where it stopped the last time, kept in {@code reckoned}: from the start each time, a long line
     * of < would take time with the square of its length.
     */
    private static boolean reckoning(String line, int at, int[] reckoned) {
        int i = reckoned[0];
        int open = reckoned[1];
        for (; i + 1 < at; i++) {
            if (line.charAt(i) == '(' && line.charAt(i + 1) == '(') {
                open++;
                i++;
            } else if (line.charAt(i) == ')' && line.charAt(i + 1) == ')') {
                open = Math.max(0, open - 1);
                i++;
            }
        }
        reckoned[0] = i;
        reckoned[1] = open;
        return open > 0;
    }

    /** Whether what follows a text may follow one, so that it has ended there. */
    private static boolean isOver(String line, int at) {
        while (at < line.length() && line.charAt(at) == ' ') {
            at++;
        }
        return at == line.length() || ",;)=<>|+-".indexOf(line.charAt(at)) >= 0;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private boolean isWord(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || word.indexOf(c) >= 0;
    }

    private boolean isComment(String line, int at) {
        for (String mark : lineComments) {
            if (line.startsWith(mark, at)
                    && (!commentAfterSpace || at == 0 || " \t;(".indexOf(line.charAt(at - 1)) >= 0)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isName(String line, int at) {
        while (at < line.length() && (line.charAt(at) == ' ' || line.charAt(at) == '\t')) {
            at++;
        }
        return at < line.length() && line.charAt(at) == ':';
    }

    /** Whether an expression may stand at {@code at}, where a / after a value would divide. */
    private boolean mayStart(String line, int at) {
        int i = at - 1;
        while (i >= 0 && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i--;
        }
        if (i < 0 || "(,=:[!&|?{};+-*%~^>".indexOf(line.charAt(i)) >= 0) {
            return true;
        }
        int end = i + 1;
        while (i >= 0 && isWord(line.charAt(i))) {
            i--;
        }
        return Set.of("return", "typeof", "case", "in", "of", "delete", "void", "throw", "new")
                .contains(line.substring(i + 1, end));
    }

    /** Where the expression that starts at {@code at} ends, or -1. */
    private static int expression(String line, int at) {
        boolean set = false;
        for (int i = at + 1; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '[') {
                set = true;
            } else if (c == ']') {
                set = false;
            } else if (c == '/' && !set) {
                i++;
                while (i < line.length() && Character.isLetter(line.charAt(i))) {
                    i++;
                }
                return i;
            }
        }
        return -1;
    }

    private static int end(String line, int at, Quote quote) {
        if (quote.perhaps) {
            // In some databases a backslash counts, in others not: what closes the text is right.
            int plain = end(line, at, new Quote(quote.open, quote.close, quote.lines, false));
            if (plain < 2 || line.charAt(plain - 2) != '\\' || isOver(line, plain)) {
                return plain;
            }
            int escaped = end(line, at, new Quote(quote.open, quote.close, quote.lines, true));
            return escaped < 0 ? plain : escaped;
        }
        while (at < line.length()) {
            if (quote.escape && line.charAt(at) == '\\') {
                at += 2;
            } else if (line.startsWith(quote.close, at)) {
                return at + quote.close.length();
            } else {
                at++;
            }
        }
        return -1;
    }
}
