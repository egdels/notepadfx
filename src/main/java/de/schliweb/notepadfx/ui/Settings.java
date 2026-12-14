package de.schliweb.notepadfx.ui;

import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/** What the app remembers, in a folder of its own. */
final class Settings {

    final Path folder;
    private final Properties values = new Properties();

    Settings(Path folder) {
        this.folder = folder;
        load(folder.resolve("settings.properties"), values);
    }

    /** Where programs keep such things on this system. */
    static Path usualFolder() {
        String os = System.getProperty("os.name").toLowerCase(java.util.Locale.ROOT);
        Path home = Path.of(System.getProperty("user.home"));
        if (os.contains("mac")) {
            return home.resolve("Library/Application Support/NotepadFX");
        }
        String set = System.getenv(os.contains("win") ? "APPDATA" : "XDG_STATE_HOME");
        if (os.contains("win")) {
            return (set == null ? home : Path.of(set)).resolve("NotepadFX");
        }
        return (set == null || set.isEmpty() ? home.resolve(".local/state") : Path.of(set))
                .resolve("notepadfx");
    }

    static void load(Path file, Properties into) {
        try (var in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            into.load(in);
        } catch (IOException | IllegalArgumentException e) {
            // The first start, or damaged: then the usual values.
        }
    }

    static void save(Path file, Properties values, boolean sure) throws IOException {
        Disk.ownFolder(file.getParent());
        Disk.put(
                file, sure,
                out -> {
                    Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
                    values.store(writer, null);
                    writer.flush();
                });
    }

    void save() {
        try {
            save(folder.resolve("settings.properties"), values, false);
        } catch (IOException e) {
            System.err.println("Cannot save the settings: " + e);
        }
    }

    String get(String key, String otherwise) {
        return values.getProperty(key, otherwise);
    }

    void set(String key, Object value) {
        values.setProperty(key, String.valueOf(value));
    }

    boolean is(String key, boolean otherwise) {
        return Boolean.parseBoolean(get(key, String.valueOf(otherwise)));
    }

    int number(String key, int otherwise, int least, int most) {
        try {
            return Math.clamp(Integer.parseInt(get(key, "")), least, most);
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    List<String> list(String key) {
        List<String> out = new ArrayList<>();
        for (int i = 0; values.containsKey(key + "." + i); i++) {
            out.add(values.getProperty(key + "." + i));
        }
        return out;
    }

    /** Puts {@code value} first in a list of at most {@code most}. */
    void remember(String key, String value, int most) {
        List<String> all = list(key);
        all.remove(value);
        all.addFirst(value);
        for (int i = 0; i < Math.min(most, all.size()); i++) {
            values.setProperty(key + "." + i, all.get(i));
        }
    }

    int tabWidth() {
        return number("tabWidth", 4, 1, 16);
    }

    boolean spaces() {
        return is("spaces", true);
    }

    /** One step in. */
    String indent() {
        return spaces() ? " ".repeat(tabWidth()) : "\t";
    }
}
