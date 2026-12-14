package de.schliweb.notepadfx.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * What is put in place of a match. For a regular expression: $1 or \1 for a group, ${name}, $0 or
 * $&amp; for all of the match, \n, \t, \x41, \x{20AC}. After a backslash, U and L change what
 * follows to capital and small letters until \E, u and l only the next character.
 */
public final class Replacement {

    private sealed interface Part {}

    private record Text(String text) implements Part {}

    private record Group(int number) implements Part {}

    private record Case(char how) implements Part {}

    private final List<Part> parts;

    private Replacement(List<Part> parts) {
        this.parts = parts;
    }

    static Replacement literal(String text) {
        return new Replacement(List.of(new Text(text)));
    }

    static Replacement parse(String source, Pattern pattern) {
        int groups = pattern.matcher("").groupCount();
        List<Part> parts = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if ((c != '\\' && c != '$') || i + 1 == source.length()) {
                text.append(c);
                continue;
            }
            char next = source.charAt(i + 1);
            if (next >= '0' && next <= '9') {
                int number = next - '0';
                int end = i + 2;
                // $12 is group 12 if there is one, else group 1 and a 2
                while (end < source.length()
                        && Character.digit(source.charAt(end), 10) >= 0
                        && number * 10 + Character.digit(source.charAt(end), 10) <= groups
                        && number > 0) {
                    number = number * 10 + Character.digit(source.charAt(end++), 10);
                }
                if (number > groups) {
                    throw new PatternSyntaxException("No group " + number, source, i);
                }
                add(parts, text, new Group(number));
                i = end - 1;
            } else if (c == '$') {
                if (next == '&') {
                    add(parts, text, new Group(0));
                    i++;
                } else if (next == '$') {
                    text.append('$');
                    i++;
                } else if (next == '{' && source.indexOf('}', i) > 0) {
                    int end = source.indexOf('}', i);
                    String name = source.substring(i + 2, end);
                    Integer number =
                            name.matches("\\d{1,4}")
                                    ? Integer.valueOf(name)
                                    : pattern.namedGroups().get(name);
                    if (number == null || number > groups) {
                        throw new PatternSyntaxException("No group " + name, source, i);
                    }
                    add(parts, text, new Group(number));
                    i = end;
                } else {
                    text.append(c);
                }
            } else {
                i++;
                switch (next) {
                    case 'n' -> text.append('\n');
                    case 'r' -> {
                        text.append('\n');
                        if (source.startsWith("\\n", i + 1)) {
                            i += 2;
                        }
                    }
                    case 't' -> text.append('\t');
                    case 'U', 'L', 'E', 'u', 'l' -> add(parts, text, new Case(next));
                    case 'x' -> {
                        int end = source.startsWith("{", i + 1) ? source.indexOf('}', i) : -1;
                        int start = end > 0 ? i + 2 : i + 1;
                        int digits = end > 0 ? end - start : 2;
                        int code = digits < 1 || digits > 6 ? -1 : Query.hex(source, start, digits);
                        if (!Character.isValidCodePoint(code)) {
                            throw new PatternSyntaxException("\\x41 or \\x{20AC}", source, i);
                        }
                        text.appendCodePoint(code == '\r' ? '\n' : code);
                        i = end > 0 ? end : i + 2;
                    }
                    default -> text.append(next);
                }
            }
        }
        add(parts, text, null);
        return new Replacement(parts);
    }

    private static void add(List<Part> parts, StringBuilder text, Part next) {
        if (!text.isEmpty()) {
            parts.add(new Text(text.toString()));
            text.setLength(0);
        }
        if (next != null) {
            parts.add(next);
        }
    }

    /** Appends what comes in place of {@code match}. */
    void appendTo(StringBuilder out, Matcher match) {
        char all = 'E';
        char one = 'E';
        for (Part part : parts) {
            String text;
            switch (part) {
                case Case change -> {
                    if (change.how == 'u' || change.how == 'l') {
                        one = change.how;
                    } else {
                        all = change.how;
                        one = all == 'E' ? 'E' : one; // a capital and the rest small
                    }
                    continue;
                }
                case Text t -> text = t.text;
                case Group g -> text = match.group(g.number);
            }
            if (text == null || text.isEmpty()) {
                continue; // a group that took no part
            }
            if (all != 'E') {
                text = all == 'U' ? text.toUpperCase(Locale.ROOT) : text.toLowerCase(Locale.ROOT);
            }
            if (one != 'E') {
                int first = text.offsetByCodePoints(0, 1);
                String start = text.substring(0, first);
                text = (one == 'u'
                                ? start.toUpperCase(Locale.ROOT)
                                : start.toLowerCase(Locale.ROOT))
                        + text.substring(first);
                one = 'E';
            }
            out.append(text);
        }
    }
}
