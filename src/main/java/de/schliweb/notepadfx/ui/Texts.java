package de.schliweb.notepadfx.ui;

import java.text.NumberFormat;
import java.util.Comparator;
import java.util.ResourceBundle;

/** The app's texts in the language of the system: German, otherwise English. */
final class Texts {
    private static final ResourceBundle ALL =
            ResourceBundle.getBundle("de.schliweb.notepadfx.ui.texts");

    private Texts() {}

    static String text(String key, Object... values) {
        String text = ALL.getString(key);
        return values.length == 0 ? text : text.formatted(values);
    }

    /** "1 match" or "1,204 matches": the key with .one or .many. */
    static String count(String key, long count) {
        return text(key + (count == 1 ? ".one" : ".many"), number(count));
    }

    static String number(long number) {
        return NumberFormat.getIntegerInstance().format(number);
    }

    /** What is wrong with an expression. Java only says it in English. */
    static String regex(String said) {
        return ALL.keySet().stream()
                .filter(key -> key.startsWith("regex.") && said.startsWith(key.substring(6)))
                .max(Comparator.comparingInt(String::length))
                .map(ALL::getString)
                .orElse(said);
    }
}
