package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.Encoding;
import de.schliweb.notepadfx.core.Eol;
import de.schliweb.notepadfx.core.Language;
import de.schliweb.notepadfx.core.Search.Hit;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;

/** The open texts, for the next run. Those not saved are kept as files of their own. */
final class Session {

    /**
     * One text.
     *
     * @param kept the name of the copy with what is not saved, or null
     * @param exact whether every byte of the file fitted the encoding
     * @param mixed whether the file's lines end differently
     * @param chosen whether the encoding was chosen, not found
     */
    record Entry(
            Path file, String title, String kept, Encoding encoding, Eol eol, Language language,
            Hit caret, Disk.Stamp stamp, boolean exact, boolean mixed, boolean chosen) {}

    private Session() {}

    static Path keptFile(Path folder, String name) {
        return folder.resolve("unsaved").resolve(name);
    }

    /** Returns the names of copies that should be there and are not. */
    static Set<String> write(Path folder, List<Entry> entries, int selected) throws IOException {
        Properties all = new Properties();
        Set<String> needed = new HashSet<>();
        for (int i = 0; i < entries.size(); i++) {
            Entry entry = entries.get(i);
            String key = i + ".";
            if (entry.file != null) {
                all.setProperty(key + "file", entry.file.toString());
            }
            all.setProperty(key + "title", entry.title);
            if (entry.kept != null) {
                all.setProperty(key + "kept", entry.kept);
                needed.add(entry.kept);
            }
            all.setProperty(key + "encoding", entry.encoding.key());
            all.setProperty(key + "eol", entry.eol.name());
            all.setProperty(key + "language", entry.language.name());
            Hit caret = entry.caret;
            all.setProperty(
                    key + "caret",
                    caret.line() + " " + caret.column() + " " + caret.endLine() + " "
                            + caret.endColumn());
            all.setProperty(key + "exact", String.valueOf(entry.exact));
            all.setProperty(key + "mixed", String.valueOf(entry.mixed));
            all.setProperty(key + "chosen", String.valueOf(entry.chosen));
            if (entry.stamp != null) {
                all.setProperty(
                        key + "stamp", entry.stamp.time().toInstant() + " " + entry.stamp.size());
            }
        }
        all.setProperty("selected", String.valueOf(selected));
        Path unsaved = folder.resolve("unsaved");
        Settings.save(folder.resolve("session.properties"), all, true);
        Disk.sync(folder);
        // Only now are the copies of texts saved or closed since then no longer needed.
        Set<String> missing = new HashSet<>(needed);
        missing.removeIf(name -> Files.exists(unsaved.resolve(name)));
        if (missing.isEmpty() && Files.isDirectory(unsaved)) {
            try (var files = Files.list(unsaved)) {
                for (Path file : files.toList()) {
                    if (!needed.contains(file.getFileName().toString())) {
                        Files.deleteIfExists(file);
                    }
                }
            }
        }
        return missing;
    }

    static int selected(Path folder) {
        Properties all = new Properties();
        Settings.load(folder.resolve("session.properties"), all);
        try {
            return Integer.parseInt(all.getProperty("selected", "0"));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static <T> T or(T otherwise, java.util.function.Supplier<T> read) {
        try {
            return read.get();
        } catch (RuntimeException e) {
            return otherwise;
        }
    }

    private static Hit caret(String words) {
        int[] at = java.util.Arrays.stream(words.split(" ")).mapToInt(Integer::parseInt).toArray();
        return new Hit(at[0], at[1], at[2], at[3]);
    }

    static List<Entry> read(Path folder) {
        Properties all = new Properties();
        Settings.load(folder.resolve("session.properties"), all);
        List<Entry> entries = new ArrayList<>();
        Set<String> known = new HashSet<>();
        for (int i = 0; all.containsKey(i + ".title"); i++) {
            String key = i + ".";
            try {
                String file = all.getProperty(key + "file");
                String kept = all.getProperty(key + "kept");
                if (kept != null && !Files.exists(keptFile(folder, kept))) {
                    kept = null;
                }
                if (file == null && kept == null) {
                    continue;
                }
                String[] stamp = all.getProperty(key + "stamp", "").split(" ");
                // What cannot be read, from another version perhaps, must not cost the text.
                entries.add(
                        new Entry(
                                file == null ? null : Path.of(file),
                                all.getProperty(key + "title"), kept,
                                or(Encoding.UTF8, () -> Encoding.ofKey(all.getProperty(key + "encoding"))),
                                or(Eol.ofSystem(), () -> Eol.valueOf(all.getProperty(key + "eol"))),
                                or(Language.PLAIN, () -> Language.valueOf(all.getProperty(key + "language"))),
                                or(new Hit(0, 0, 0, 0), () -> caret(all.getProperty(key + "caret"))),
                                or(
                                        Disk.Stamp.NONE,
                                        () ->
                                                new Disk.Stamp(
                                                        FileTime.from(java.time.Instant.parse(stamp[0])),
                                                        Long.parseLong(stamp[1]))),
                                !"false".equals(all.getProperty(key + "exact")),
                                "true".equals(all.getProperty(key + "mixed")),
                                "true".equals(all.getProperty(key + "chosen"))));
                known.add(kept);
            } catch (RuntimeException e) {
                System.err.println("Cannot read entry " + i + " of the session: " + e);
            }
        }
        // Copies the list does not know, after a crash in between: nothing written is lost.
        Path unsaved = folder.resolve("unsaved");
        if (Files.isDirectory(unsaved)) {
            try (var files = Files.list(unsaved)) {
                for (Path file : files.sorted().toList()) {
                    String name = file.getFileName().toString();
                    if (!known.contains(name) && name.endsWith(".txt")) {
                        entries.add(
                                new Entry(
                                        null, Texts.text("restored"), name, Encoding.UTF8,
                                        Eol.ofSystem(), Language.PLAIN, new Hit(0, 0, 0, 0),
                                        Disk.Stamp.NONE, true, false, false));
                    }
                }
            } catch (IOException e) {
                System.err.println("Cannot look for unsaved texts: " + e);
            }
        }
        return entries;
    }
}
