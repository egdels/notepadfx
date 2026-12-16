package de.schliweb.notepadfx.core;

import java.util.Locale;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * What to search for and, when replacing, what to put there.
 *
 * @param dotAll whether a dot in a regular expression matches a line end too
 */
public record Query(
        Mode mode, String find, String replacement, boolean matchCase, boolean wholeWord,
        boolean dotAll) {

    public enum Mode {
        /** Every character stands for itself. */
        PLAIN,
        /** With \n, \t, \\ and characters by their number. */
        ESCAPED,
        REGEX
    }

    /** {@code find} made ready; {@code spans} if a match may go over the end of a line. */
    public record Ready(Pattern pattern, boolean spans, boolean regex, Replacement replacement) {}

    /** Throws {@link PatternSyntaxException} if the search or the replacement makes no sense. */
    public Ready ready() {
        int flags = Pattern.MULTILINE | Pattern.UNIX_LINES;
        if (!matchCase) {
            flags |= Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        }
        String source;
        boolean spans;
        if (mode == Mode.REGEX) {
            // Letters are those of all languages, as whole words have them too.
            flags |= Pattern.UNICODE_CHARACTER_CLASS;
            int all = flags | (dotAll ? Pattern.DOTALL : 0);
            // As it was typed first, so that a mistake is reported where it is.
            Pattern.compile(find, all);
            source = translate(find);
            Pattern.compile(source, all);
            spans = maySpan(source, dotAll);
            flags = all;
        } else {
            String text = mode == Mode.ESCAPED ? unescape(find) : find;
            spans = text.indexOf('\n') >= 0;
            source = text;
            if (!wholeWord) {
                flags |= Pattern.LITERAL;
            } else {
                source = Pattern.quote(text);
            }
        }
        Pattern pattern = wholeWord ? wholeWord(source, flags) : Pattern.compile(source, flags);
        Replacement by =
                replacement == null
                        ? null
                        : mode == Mode.REGEX
                                ? Replacement.parse(replacement, pattern)
                                : Replacement.literal(
                                        mode == Mode.ESCAPED ? unescape(replacement) : replacement);
        return new Ready(pattern, spans, mode == Mode.REGEX, by);
    }

    private static Pattern wholeWord(String source, int flags) {
        String word = "[\\p{L}\\p{M}\\p{N}_]";
        PatternSyntaxException wrong = null;
        // A comment or an open \Q would take what comes after it with it, so it is ended first.
        for (String end : new String[] {"", "\n", "\\E"}) {
            try {
                return Pattern.compile(
                        "(?<!" + word + ")(?:" + source + end + ")(?!" + word + ")", flags);
            } catch (PatternSyntaxException e) {
                wrong = wrong == null ? e : wrong;
            }
        }
        throw wrong;
    }

    /**
     * Lines end with \n inside the app whatever the file has, so \r\n and \r?\n, as they are written
     * in other editors, mean the same. [[:alpha:]] as in other editors becomes Java's \p{Alpha}.
     */
    static String translate(String regex) {
        StringBuilder out = new StringBuilder();
        int depth = 0; // within [...] every character stands for itself
        for (int i = 0; i < regex.length(); i++) {
            char c = regex.charAt(i);
            if (c == '\\' && i + 1 < regex.length()) {
                if (depth == 0 && regex.startsWith("\\r\\n", i)) {
                    out.append("\\n");
                    i += 3;
                    if (regex.startsWith("?", i + 1)) { // \r\n? is one line end either way
                        i++;
                        if (regex.startsWith("?", i + 1) || regex.startsWith("+", i + 1)) {
                            i++;
                        }
                    } else if (regex.startsWith("*", i + 1)) {
                        out.append('+');
                        i++;
                    }
                    continue;
                }
                if (depth == 0 && regex.startsWith("\\r?\\n", i)) {
                    out.append("\\n");
                    i += 4;
                    continue;
                }
                char next = regex.charAt(i + 1);
                out.append(c).append(next);
                i++;
                if (next == 'Q') { // everything up to \E stands for itself
                    int end = regex.indexOf("\\E", i);
                    end = end < 0 ? regex.length() : end;
                    out.append(regex, i + 1, end);
                    i = end - 1;
                }
            } else if (c == '[') {
                int end = regex.startsWith("[:", i) ? regex.indexOf(":]", i + 2) : -1;
                String name = end < 0 ? "" : regex.substring(i + 2, end);
                if (name.matches("alpha|digit|alnum|upper|lower|punct|space|blank|cntrl|graph|print"
                        + "|xdigit")) {
                    String java = name.equals("xdigit")
                            ? "XDigit"
                            : name.substring(0, 1).toUpperCase(Locale.ROOT) + name.substring(1);
                    out.append("\\p{").append(java).append('}');
                    i = end + 1;
                    continue;
                }
                out.append(c);
                depth++;
                if (regex.startsWith("^", i + 1)) {
                    out.append('^');
                    i++;
                }
                if (regex.startsWith("]", i + 1)) { // at the start it does not end anything
                    out.append(']');
                    i++;
                }
            } else {
                depth = c == ']' && depth > 0 ? depth - 1 : depth;
                out.append(c);
            }
        }
        return out.toString();
    }

    /**
     * Whether {@code regex} might match a line end. When in doubt yes: the search is right either
     * way, but if every match lies within one line it can do many parts of the text at once.
     */
    static boolean maySpan(String regex, boolean dotAll) {
        for (int i = 0; i < regex.length(); i++) {
            char c = regex.charAt(i);
            if (c == '\n' || (c == '.' && dotAll) || regex.startsWith("[^", i)
                    || c < '\n' && regex.startsWith("-", i + 1)) {
                return true;
            }
            if (c == '(' && regex.startsWith("(?", i)) {
                for (int j = i + 2; j < regex.length(); j++) {
                    char flag = regex.charAt(j);
                    if (flag == 's' || flag == 'm' || flag == 'x') {
                        return true; // (?s), and (?-m) or (?x) to be safe
                    }
                    if (!Character.isLetter(flag) && flag != '-') {
                        break;
                    }
                }
            }
            if (c == '\\' && i + 1 < regex.length()) {
                char next = regex.charAt(++i);
                if (next == 'p' && regex.startsWith("{", i + 1)) {
                    int end = regex.indexOf('}', i);
                    String name = end < 0 ? "" : regex.substring(i + 2, end);
                    if (!name.matches("L[ulmtoCD]?|N[dlo]?|M[nce]?|Alpha|Alnum|Digit|Upper|Lower|Punct|XDigit|Blank"
                            + "|Graph")) {
                        return true;
                    }
                } else if (next == 't') {
                    if (regex.startsWith("-", i + 1)) {
                        return true; // [\t-~] has the line feed inside
                    }
                } else if ("dwhSbB".indexOf(next) < 0 && Character.isLetterOrDigit(next)
                        && !(next >= '1' && next <= '9')) {
                    return true; // \n \R \s \v \W \D \x \A \z \Q and the rest
                }
            }
        }
        return false;
    }

    /** Resolves \n, \r, \t, \0, \\, x with two and u with four digits. The rest stays. */
    static String unescape(String text) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c != '\\' || i + 1 == text.length()) {
                out.append(c);
                continue;
            }
            char next = text.charAt(++i);
            switch (next) {
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case '0' -> out.append('\0');
                case '\\' -> out.append('\\');
                case 'x', 'u' -> {
                    int digits = next == 'x' ? 2 : 4;
                    int code = hex(text, i + 1, digits);
                    if (code < 0) {
                        out.append(c).append(next);
                    } else {
                        out.append((char) code);
                        i += digits;
                    }
                }
                default -> out.append(c).append(next);
            }
        }
        return lineEnds(out.toString());
    }

    /** A text has only \n between its lines: \r\n, however written, is one line end, and so is \r. */
    static String lineEnds(String text) {
        return text.indexOf('\r') < 0 ? text : text.replace("\r\n", "\n").replace('\r', '\n');
    }

    static int hex(String text, int start, int digits) {
        if (start + digits > text.length()) {
            return -1;
        }
        int value = 0;
        for (int i = start; i < start + digits; i++) {
            int digit = Character.digit(text.charAt(i), 16);
            if (digit < 0) {
                return -1;
            }
            value = value * 16 + digit;
        }
        return value;
    }
}
