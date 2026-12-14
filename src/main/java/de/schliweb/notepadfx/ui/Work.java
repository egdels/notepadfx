package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.Cancel;
import de.schliweb.notepadfx.core.Snapshot;
import de.schliweb.notepadfx.core.TextFile;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import javafx.application.Platform;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.ReadOnlyStringProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleDoubleProperty;

/** Does one thing after another in the background. Results come back on JavaFX's thread. */
final class Work {

    /** Something that takes time. */
    interface Job<T> {
        T run(Cancel cancel, TextFile.Progress progress) throws Exception;
    }

    private final ExecutorService thread;
    private final Consumer<Throwable> failed;
    private final ReadOnlyStringWrapper label = new ReadOnlyStringWrapper();
    private final DoubleProperty share = new SimpleDoubleProperty();

    /** What is running and what waits for it. */
    private final java.util.Set<Cancel> running = new java.util.HashSet<>();

    private int open;

    Work(String name, Consumer<Throwable> failed) {
        this.failed = failed;
        thread =
                Executors.newSingleThreadExecutor(
                        run -> {
                            // With room for expressions that call themselves deeply.
                            Thread made = new Thread(null, run, name, 64 << 20);
                            made.setDaemon(true);
                            return made;
                        });
    }

    /** What is being done, or null. */
    ReadOnlyStringProperty labelProperty() {
        return label.getReadOnlyProperty();
    }

    DoubleProperty shareProperty() {
        return share;
    }

    boolean isBusy() {
        return open > 0;
    }

    void cancel() {
        running.forEach(Cancel::cancel);
    }

    /** Stops what is running and does {@code job} instead. */
    <T> void instead(Job<T> job, Consumer<T> done) {
        cancel();
        run(null, job, done, null);
    }

    <T> void run(String what, Job<T> job, Consumer<T> done) {
        run(what, job, done, null);
    }

    /** {@code always} is called at the end whether it worked or not. */
    <T> void run(String what, Job<T> job, Consumer<T> done, Runnable always) {
        Cancel cancel = new Cancel();
        running.add(cancel);
        open++;
        share.set(0);
        label.set(what);
        long[] shown = {0};
        TextFile.Progress progress =
                at -> {
                    long now = System.nanoTime();
                    synchronized (shown) {
                        if (now - shown[0] < 50_000_000) {
                            return;
                        }
                        shown[0] = now;
                    }
                    Platform.runLater(() -> share.set(at));
                };
        thread.execute(
                () -> {
                    T result = null;
                    Throwable problem = null;
                    try {
                        cancel.check();
                        result = job.run(cancel, progress);
                    } catch (Exception | StackOverflowError | OutOfMemoryError e) {
                        problem = e;
                    }
                    T got = result;
                    Throwable wrong = problem;
                    Platform.runLater(
                            () -> {
                                running.remove(cancel);
                                if (--open == 0) {
                                    label.set(null);
                                }
                                try {
                                    if (wrong == null) {
                                        if (what != null || !cancel.isAsked()) {
                                            done.accept(got);
                                        }
                                    } else if (what != null || !(wrong instanceof CancellationException)) {
                                        failed.accept(wrong);
                                    }
                                } finally {
                                    if (always != null) {
                                        always.run();
                                    }
                                }
                            });
                });
    }

    /** Waits for what is still to be done, at most {@code seconds}. */
    void finish(int seconds) {
        thread.shutdown();
        try {
            if (!thread.awaitTermination(seconds, java.util.concurrent.TimeUnit.SECONDS)) {
                thread.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** A sentence for the person, or null if they stopped it themselves. */
    static String explain(Throwable problem) {
        return switch (problem) {
            case CancellationException e -> null;
            case Snapshot.TooLarge e -> Texts.text("error.tooLarge");
            case OutOfMemoryError e -> Texts.text("error.memory");
            case StackOverflowError e -> Texts.text("error.deep");
            case java.nio.file.NoSuchFileException e -> Texts.text("error.missing", e.getFile());
            case java.nio.file.AccessDeniedException e -> Texts.text("error.denied", e.getFile());
            case Disk.Damaged e -> Texts.text("error.damaged", e.file);
            case java.io.IOException e -> Texts.text("error.file", String.valueOf(e.getMessage()));
            default -> Texts.text("error.unknown", problem.toString());
        };
    }
}
