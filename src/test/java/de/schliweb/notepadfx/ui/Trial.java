package de.schliweb.notepadfx.ui;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import de.schliweb.notepadfx.core.Query.Mode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuBar;
import javafx.scene.control.MenuItem;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.stage.Stage;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;

/** A window that is never shown, and the hands to use it: no one's work is disturbed. */
abstract class Trial {

    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    static volatile Throwable unexpected;
    MainWindow window;
    Path folder;

    @BeforeClass
    public static void start() throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        try {
            Platform.startup(ready::countDown);
            Platform.setImplicitExit(false);
        } catch (IllegalStateException e) {
            ready.countDown(); // it runs since the tests before
        }
        assertTrue(ready.await(30, TimeUnit.SECONDS));
        run(() -> Thread.currentThread().setUncaughtExceptionHandler((thread, e) -> unexpected = e));
    }

    static <T> T get(Supplier<T> what) {
        if (Platform.isFxApplicationThread()) {
            return what.get();
        }
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> problem = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        Platform.runLater(
                () -> {
                    try {
                        result.set(what.get());
                    } catch (Throwable e) {
                        problem.set(e);
                    }
                    done.countDown();
                });
        try {
            assertTrue("JavaFX hangs", done.await(60, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
        if (problem.get() != null) {
            throw new AssertionError(problem.get());
        }
        return result.get();
    }

    static void run(Runnable what) {
        get(() -> {
            what.run();
            return null;
        });
    }

    void until(String what, BooleanSupplier reached) {
        for (int i = 0; i < 600; i++) {
            if (get(reached::getAsBoolean)) {
                return;
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
        picture("stuck");
        throw new AssertionError("Did not happen: " + what + "; " + message());
    }

    void idle() {
        run(() -> {});
        until("idle", () -> !window.work.isBusy());
        run(() -> {});
    }

    @Before
    public void open() throws Exception {
        folder = temporary.newFolder("app").toPath();
        restart();
    }

    @org.junit.After
    public void nothingUnexpected() {
        Throwable e = unexpected;
        unexpected = null;
        if (e != null) {
            throw new AssertionError(e);
        }
    }

    void restart() {
        restart(false);
    }

    /** With {@code answering} what is asked while starting is answered as {@link #answer}(null) does. */
    void restart(boolean answering) {
        asked.clear();
        window = get(() -> {
            Stage stage = new Stage();
            stage.setX(0); // without a place the selection cannot be drawn
            stage.setY(0);
            MainWindow made = new MainWindow(stage, new Settings(folder));
            made.answers = answering ? answers(null) : (words, buttons) -> {
                throw new AssertionError("Not expected: " + words);
            };
            made.restore();
            return made;
        });
        idle();
        draw();
    }

    WritableImage draw() {
        return get(() -> window.stage.getScene().snapshot(null));
    }

    void picture(String name) {
        picture(name, draw());
    }

    static void picture(String name, WritableImage image) {
        String to = System.getProperty("trial");
        if (to == null) {
            return;
        }
        int w = (int) image.getWidth();
        int h = (int) image.getHeight();
        int[] pixels = new int[w * h];
        image.getPixelReader().getPixels(0, 0, w, h, PixelFormat.getIntArgbInstance(), pixels, 0, w);
        var out = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
        out.setRGB(0, 0, w, h, pixels, 0, w);
        try {
            Files.createDirectories(Path.of(to));
            javax.imageio.ImageIO.write(out, "png", Path.of(to, name + ".png").toFile());
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    Document document() {
        return get(() -> window.current().document());
    }

    EditorArea area() {
        return get(() -> window.current().area());
    }

    String text() {
        return get(() -> window.current().document().snapshot().text());
    }

    String message() {
        return get(() -> ((Label) window.stage.getScene().getRoot().lookup(".status").lookup(".message")).getText());
    }

    void type(String text) {
        EditorArea area = area();
        run(() -> {
            area.requestFocus();
            for (char c : text.toCharArray()) {
                if (c == '\n') {
                    press(area, KeyCode.ENTER);
                } else {
                    Event.fireEvent(area, new KeyEvent(KeyEvent.KEY_TYPED, String.valueOf(c), "",
                            KeyCode.UNDEFINED, false, false, false, false));
                }
            }
        });
    }

    static void press(Node node, KeyCode code) {
        Event.fireEvent(node, new KeyEvent(KeyEvent.KEY_PRESSED, "", code.getName(), code,
                false, false, false, false));
    }

    void menu(String key) {
        String wanted = Texts.text("menu." + key);
        MenuItem item = get(() -> {
            MenuBar bar = (MenuBar) ((javafx.scene.layout.BorderPane) window.stage.getScene().getRoot()).getTop();
            for (Menu menu : bar.getMenus()) {
                for (MenuItem one : menu.getItems()) {
                    if (wanted.equals(one.getText())) {
                        return one;
                    }
                }
            }
            return null;
        });
        assertNotNull(key, item);
        run(item::fire);
        idle();
    }

    /** Chooses an entry of a menu within a menu. */
    void choose(String key) {
        run(() -> {
            MenuBar bar = (MenuBar) ((javafx.scene.layout.BorderPane) window.stage.getScene().getRoot()).getTop();
            bar.getMenus().stream().flatMap(m -> m.getItems().stream())
                    .filter(Menu.class::isInstance).flatMap(m -> ((Menu) m).getItems().stream())
                    .filter(i -> Texts.text(key).equals(i.getText())).findFirst().orElseThrow().fire();
        });
        run(() -> {});
    }

    void click(String key) {
        String wanted = Texts.text(key);
        draw();
        run(() -> {
            for (Node node : window.stage.getScene().getRoot().lookupAll(".button")) {
                if (node instanceof ButtonBase button && wanted.equals(button.getText()) && shown(node)) {
                    assertFalse(key + " is disabled", button.isDisabled());
                    button.fire();
                    return;
                }
            }
            throw new AssertionError("No button " + wanted);
        });
        idle();
    }

    static boolean shown(Node node) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (!n.isVisible()) {
                return false;
            }
        }
        return true;
    }

    void set(String text) {
        run(() -> {
            Document d = window.current().document();
            d.apply(0, d.size(), lines(d, text));
            window.current().area().select(Document.at(0, 0));
        });
    }

    static long[] lines(Document d, String text) {
        var writer = d.store().new Writer();
        for (String line : text.split("\n", -1)) {
            writer.line(line);
        }
        return writer.finish();
    }

    Path file(String name, byte[] content) throws Exception {
        return Files.write(temporary.getRoot().toPath().toRealPath().resolve(name), content);
    }

    /**
     * How long something may take that takes {@code seconds} on an ordinary computer. Shared build
     * computers are slower by turns, and without a graphics card drawing takes three times as long.
     */
    static double limit(double seconds) {
        boolean shared = System.getenv("CI") != null;
        boolean soft = "sw".equals(System.getProperty("prism.order"));
        return seconds * (shared ? 4 : 1) * (soft ? 3 : 1);
    }

    /** A second name for a file or folder. Windows allows that only with extra rights. */
    static Path symlink(Path link, Path target) throws java.io.IOException {
        try {
            return Files.createSymbolicLink(link, target);
        } catch (java.nio.file.FileSystemException e) {
            org.junit.Assume.assumeNoException(e);
            throw e;
        }
    }

    /** Rights for owner, group and others, which Windows does not have. */
    static void assumePosix() {
        org.junit.Assume.assumeTrue(
                java.nio.file.FileSystems.getDefault().supportedFileAttributeViews().contains("posix"));
    }

    void open(Path file) {
        run(() -> window.open(List.of(file)));
        idle();
        draw();
    }

    void find(Mode mode, String what, String by) {
        run(() -> {
            window.find().open(FindPanel.Scope.TEXT, false);
            window.find().setMode(mode);
            window.find().find.setText(what);
            window.find().replace.setText(by);
        });
        draw();
    }

    boolean inSight(String number) {
        return get(() -> area().lookupAll(".line-number-text").stream()
                .anyMatch(n -> ((javafx.scene.text.Text) n).getText().equals(number)));
    }

    /** How high the row at the top stands. */
    static double firstNumberAt(Node side) {
        return get(() -> side.lookupAll(".line-number").stream()
                .mapToDouble(n -> n.localToScene(0, 0).getY()).min().orElseThrow());
    }

    void timed(String what, Runnable action) {
        long start = System.nanoTime();
        action.run();
        idle();
        long middle = System.nanoTime();
        draw();
        System.out.printf("ZEIT %-28s %6d ms, Bild %4d ms%n", what, (middle - start) / 1_000_000,
                (System.nanoTime() - middle) / 1_000_000);
    }

    /** What was asked since the last call of {@link #answer}. */
    final List<String> asked = java.util.Collections.synchronizedList(new java.util.ArrayList<>());

    /** From now on the button with this text is pressed in every question. */
    void answer(String key) {
        asked.clear();
        window.answers = answers(key);
    }

    private java.util.function.BiFunction<String, ButtonType[], ButtonType> answers(String key) {
        return (words, buttons) -> {
            asked.add(words);
            for (var button : buttons) {
                if (key == null ? button.getButtonData().isCancelButton() || buttons.length == 1
                        : Texts.text(key).equals(button.getText())) {
                    return button;
                }
            }
            throw new AssertionError("No button " + key + ": " + words);
        };
    }

    /** Keeps what is not saved, and waits until that is done. */
    void keep() {
        call("keep");
        until("kept", () -> !((Work) field(window, "keeper")).isBusy());
    }

    static Object field(Object of, String name) {
        try {
            var one = of.getClass().getDeclaredField(name);
            one.setAccessible(true);
            return one.get(of);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    void tab(int index) {
        run(() -> window.tabPane().getSelectionModel().select(index));
        idle();
    }

    int tabs() {
        return get(() -> window.tabPane().getTabs().size());
    }

    void select(int line, int column, int endLine, int endColumn) {
        run(() -> area().select(new de.schliweb.notepadfx.core.Search.Hit(line, column, endLine, endColumn)));
    }

    /** Nothing is to be done any more before something else goes on in the background. */
    java.util.concurrent.CountDownLatch hold() {
        CountDownLatch go = new CountDownLatch(1);
        run(() -> window.work.run("x", (cancel, progress) -> {
            go.await();
            return null;
        }, done -> {}));
        return go;
    }

    /** Calls what only the window itself calls otherwise. */
    void call(String method, Object... values) {
        run(() -> {
            for (var one : MainWindow.class.getDeclaredMethods()) {
                if (one.getName().equals(method) && one.getParameterCount() == values.length) {
                    try {
                        one.setAccessible(true);
                        one.invoke(window, values);
                        return;
                    } catch (ReflectiveOperationException e) {
                        throw new AssertionError(e);
                    }
                }
            }
            throw new AssertionError("No method " + method);
        });
    }
}
