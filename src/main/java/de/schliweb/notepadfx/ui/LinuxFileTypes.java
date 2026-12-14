package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.Language;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Asks and tells the desktop through xdg-mime, which all of them have. */
final class LinuxFileTypes extends FileTypes {

    static final String ENTRY = "notepadfx-NotepadFX.desktop";

    private final Path entry;
    private final List<Path> lists;
    private final Path apps;
    private Map<String, Set<String>> types;

    LinuxFileTypes(String app) {
        this(Path.of(app).resolveSibling("../lib/" + ENTRY), List.of(
                Path.of("/usr/share/mime/globs2"), Path.of("/usr/local/share/mime/globs2"),
                Path.of(System.getProperty("user.home"), ".local/share/mime/globs2")),
                Path.of("/usr/share/applications/mimeinfo.cache"));
    }

    LinuxFileTypes(Path entry, List<Path> lists, Path apps) {
        this.entry = entry;
        this.lists = lists;
        this.apps = apps;
    }

    /** Only a package that was installed has told the desktop about the app. */
    @Override
    boolean isKnown() {
        return Files.exists(entry) && Files.exists(lists.getFirst());
    }

    @Override
    String self() {
        return ENTRY;
    }

    /** From the desktop's list of all apps, with lines such as {@code text/css=one.desktop;two.desktop;}. */
    @Override
    String other(String type) throws IOException {
        if (!Files.exists(apps)) {
            return null;
        }
        List<String> lines = Files.readAllLines(apps, StandardCharsets.UTF_8);
        for (String one : List.of(type, "text/plain")) {
            for (String line : lines) {
                if (line.startsWith(one + "=")) {
                    for (String app : line.substring(one.length() + 1).split(";")) {
                        if (!app.isBlank() && !app.equals(ENTRY)) {
                            return app;
                        }
                    }
                }
            }
        }
        return null;
    }

    @Override
    Set<String> types(Language language) throws IOException {
        if (types == null) {
            types = read();
        }
        Set<String> found = new TreeSet<>();
        for (String ending : language.opened()) {
            found.addAll(types.getOrDefault(ending, Set.of()));
        }
        if (language == Language.PLAIN) {
            found.add("text/plain"); // also for endings the desktop does not know
        }
        return found;
    }

    /** From lines such as {@code 50:text/css:*.css}; the first number says which of several wins. */
    private Map<String, Set<String>> read() throws IOException {
        Map<String, Set<String>> found = new HashMap<>();
        Map<String, Integer> weights = new HashMap<>();
        for (Path list : lists) {
            if (!Files.exists(list)) {
                continue;
            }
            for (String line : Files.readAllLines(list, StandardCharsets.UTF_8)) {
                String[] parts = line.split(":");
                if (line.startsWith("#") || parts.length < 3 || !parts[2].startsWith("*.")
                        || parts[1].startsWith("video/")) { // .ts is also a kind of film
                    continue;
                }
                String ending = parts[2].substring(2);
                int weight = Integer.parseInt(parts[0]);
                int best = weights.getOrDefault(ending, -1);
                if (weight > best) {
                    weights.put(ending, weight);
                    found.put(ending, new TreeSet<>());
                }
                if (weight >= best) {
                    found.get(ending).add(parts[1]);
                }
            }
        }
        return found;
    }

    @Override
    String app(String type) throws IOException {
        String said = run("xdg-mime", "query", "default", type);
        return said.isEmpty() ? null : said;
    }

    @Override
    void setApp(String type, String app) throws IOException {
        run("xdg-mime", "default", app, type);
    }

    private static String run(String... command) throws IOException {
        Process process =
                new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        try (var out = process.getInputStream()) {
            return new String(out.readAllBytes(), StandardCharsets.UTF_8).strip();
        }
    }
}
