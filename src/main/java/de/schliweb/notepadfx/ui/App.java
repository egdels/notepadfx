package de.schliweb.notepadfx.ui;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.scene.image.Image;
import javafx.stage.Stage;
import javafx.util.Duration;

/**
 * Starts the app. It runs once for each person: started again, it hands the files over to the one
 * that runs, through a folder, not a network connection.
 */
public final class App extends Application {

    private static FileChannel lockFile;
    private static FileLock lock;
    private static Settings settings;

    private MainWindow window;

    /** Made by JavaFX. */
    public App() {}

    /** Starts the app, or hands {@code files} over to the one that runs already. */
    static void run(String[] files) throws IOException {
        String folder = System.getProperty("notepadfx.folder");
        settings = new Settings(folder == null ? Settings.usualFolder() : Path.of(folder));
        Disk.ownFolder(settings.folder);
        lockFile =
                FileChannel.open(
                        settings.folder.resolve("lock"), StandardOpenOption.CREATE,
                        StandardOpenOption.WRITE);
        lock = lockFile.tryLock();
        if (lock == null) {
            handOver(files);
            return;
        }
        MacOpening.listen(); // before JavaFX starts, as the first files come at once
        launch(App.class, files);
    }

    private static void handOver(String[] files) throws IOException {
        Path folder = Files.createDirectories(settings.folder.resolve("open"));
        List<String> paths = new ArrayList<>();
        for (String file : files) {
            paths.add(Path.of(file).toAbsolutePath().toString());
        }
        Path part = Files.createTempFile(folder, "files", ".part");
        Files.write(part, paths);
        Files.move(part, folder.resolve(System.nanoTime() + ".files"));
    }

    private void takeOver() {
        Path folder = settings.folder.resolve("open");
        if (!Files.isDirectory(folder)) {
            return;
        }
        try (var all = Files.newDirectoryStream(folder, "*.files")) {
            for (Path one : all) {
                List<Path> files = Files.readAllLines(one).stream().map(Path::of).toList();
                Files.delete(one);
                window.open(files);
                window.stage.setIconified(false);
                window.stage.toFront();
            }
        } catch (IOException e) {
            System.err.println("Cannot take over files: " + e);
        }
    }

    @Override
    public void start(Stage stage) {
        for (int size : new int[] {32, 128, 256}) {
            var icon = App.class.getResourceAsStream("icon-" + size + ".png");
            if (icon != null) {
                stage.getIcons().add(new Image(icon));
            }
        }
        window = new MainWindow(stage, settings);
        window.restore();
        MacOpening.to(
                files -> {
                    window.open(files);
                    window.stage.setIconified(false);
                    window.stage.toFront();
                });
        window.open(getParameters().getRaw().stream().map(Path::of).toList());
        stage.show();
        Timeline watch = new Timeline(new KeyFrame(Duration.millis(700), e -> takeOver()));
        watch.setCycleCount(Animation.INDEFINITE);
        watch.play();
    }

    @Override
    public void stop() throws IOException {
        window.stop();
        lock.release();
        lockFile.close();
    }
}
