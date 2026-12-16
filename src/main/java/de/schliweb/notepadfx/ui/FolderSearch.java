package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.Cancel;
import de.schliweb.notepadfx.core.Query;
import de.schliweb.notepadfx.core.Search;
import de.schliweb.notepadfx.core.Snapshot;
import de.schliweb.notepadfx.core.TextFile;
import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Searches and replaces in the files of a folder. Open texts count as they are in the app. */
final class FolderSearch {

    private record Open(EditorTab tab, Snapshot text) {}

    private final Path folder;
    private final List<PathMatcher> wanted = new ArrayList<>();
    private final boolean below;
    private final Query.Ready query;
    private final Map<Path, Open> open = new HashMap<>();

    /** Files with matches that are not open. */
    private final List<Path> found = new ArrayList<>();

    FolderSearch(Path folder, String filter, boolean below, Query.Ready query) {
        this.folder = Disk.real(folder);
        this.below = below;
        this.query = query;
        for (String one : filter.split("[;,\\s]+")) {
            if (one.equals("*") || one.equals("*.*")) {
                wanted.clear(); // every file, whatever else is said
                break;
            }
            if (!one.isEmpty()) {
                try {
                    wanted.add(FileSystems.getDefault().getPathMatcher("glob:" + one));
                } catch (IllegalArgumentException e) {
                    wanted.add(path -> path.toString().contains(one));
                }
            }
        }
    }

    void open(Path file, EditorTab tab, Snapshot text) {
        open.put(Disk.real(file), new Open(tab, text));
    }

    /** Open, but its text is not there yet: it is left out, as its unsaved changes are not known. */
    void notReady(Path file) {
        open.put(Disk.real(file), new Open(null, null));
    }

    /** Links to files, which are not searched: they are said to be left out. */
    private final List<Path> links = new ArrayList<>();

    private List<Path> files(Cancel cancel) throws IOException {
        List<Path> files = new ArrayList<>();
        links.clear();
        Files.walkFileTree(
                folder,
                new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes a) {
                        cancel.check();
                        // Folders like .git hold no texts to work on.
                        boolean hidden = dir.getFileName() != null
                                && dir.getFileName().toString().startsWith(".");
                        return dir.equals(folder) || below && !hidden
                                ? FileVisitResult.CONTINUE
                                : FileVisitResult.SKIP_SUBTREE;
                    }

                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes a) {
                        if ((a.isRegularFile() || a.isSymbolicLink())
                                && (wanted.isEmpty()
                                        || wanted.stream().anyMatch(w -> w.matches(file.getFileName())))) {
                            (a.isSymbolicLink() ? links : files).add(file);
                        }
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult visitFileFailed(Path file, IOException e) {
                        return FileVisitResult.CONTINUE;
                    }
                });
        files.sort(null);
        return files;
    }

    Results.Collector find(Cancel cancel, TextFile.Progress progress) throws IOException {
        Results.Collector all = new Results.Collector();
        found.clear();
        List<Path> files = files(cancel);
        links.sort(null);
        all.skipped.addAll(links);
        for (int i = 0; i < files.size(); i++) {
            cancel.check();
            progress.at((double) i / files.size());
            Path file = files.get(i);
            Open tab = open.get(file); // the folder's true name came first, so this is the true one
            if (tab != null && tab.text == null) {
                all.skipped.add(file);
                continue;
            }
            try {
                Snapshot text;
                if (tab != null) {
                    text = tab.text;
                } else if (Disk.looksBinary(file)) {
                    continue;
                } else {
                    text = Disk.read(file, null, cancel, share -> {}).text();
                }
                Search.Found hits =
                        new Search(text, query, cancel).find(Search.all(text), all.room(), share -> {});
                all.add(
                        folder.relativize(file).toString(), file, tab == null ? null : tab.tab, text,
                        hits, cancel);
                if (hits.count() > 0 && tab == null) {
                    found.add(file);
                }
            } catch (IOException | Snapshot.TooLarge | StackOverflowError | OutOfMemoryError e) {
                all.skipped.add(file); // one difficult file does not end it for the others
            }
        }
        return all;
    }

    /** What became of the files that are not open. */
    record Done(long count, int files, List<Path> skipped, List<Path> damaged) {}

    /** How many files would be written to. */
    int filesToWrite() {
        return found.size();
    }

    /** Replaces in the files found that are not open. Encoding and line ends stay. */
    Done replace(Cancel cancel, TextFile.Progress progress) {
        long count = 0;
        int files = 0;
        List<Path> skipped = new ArrayList<>();
        List<Path> damaged = new ArrayList<>();
        for (int i = 0; i < found.size() && !cancel.isAsked(); i++) {
            progress.at((double) i / found.size());
            Path file = found.get(i);
            try {
                Disk.Stamp stamp = Disk.Stamp.of(file);
                TextFile read = Disk.read(file, null, cancel, share -> {});
                if (read.mixed() || !read.exact() || read.binary()) {
                    skipped.add(file); // writing would change more than the matches
                    continue;
                }
                Search.Replaced done =
                        new Search(read.text(), query, cancel)
                                .replace(Search.all(read.text()), share -> {});
                if (done.count() > 0) {
                    if (stamp == null || !stamp.equals(Disk.Stamp.of(file))) {
                        skipped.add(file);
                        continue;
                    }
                    Disk.write(
                            file, done.text(), read.encoding(), read.eol(), false, cancel,
                            share -> {});
                    count += done.count();
                    files++;
                }
            } catch (Disk.Damaged e) {
                damaged.add(file);
            } catch (IOException | Snapshot.TooLarge | StackOverflowError | OutOfMemoryError e) {
                skipped.add(file);
            } catch (java.util.concurrent.CancellationException e) {
                break; // what is done is done, and is reported
            }
        }
        return new Done(count, files, skipped, damaged);
    }
}
