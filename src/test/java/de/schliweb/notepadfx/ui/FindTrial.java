package de.schliweb.notepadfx.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import de.schliweb.notepadfx.core.Query.Mode;
import de.schliweb.notepadfx.core.Search.Hit;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.junit.Test;

/** Searching and replacing in exactly what was meant. */
public class FindTrial extends Trial {

    private void scope(FindPanel.Scope scope) {
        run(() -> {
            for (var one : ((javafx.scene.control.ToggleGroup) field(window.find(), "scopes")).getToggles()) {
                if (one.getUserData() == scope) {
                    one.setSelected(true);
                }
            }
        });
    }

    private void counted(String words) {
        Label count = (Label) field(window.find(), "count");
        until("counted " + words + " but " + get(count::getText), () -> words.equals(count.getText()));
    }

    private void open(FindPanel.Scope scope, String what, String by) {
        run(() -> {
            window.find().open(scope, true);
            window.find().setMode(Mode.PLAIN);
            window.find().find.setText(what);
            window.find().replace.setText(by);
        });
    }

    private void folder(Path folder) {
        run(() -> ((TextField) field(window.find(), "folder")).setText(folder.toString()));
    }

    private static final String FIVE = "foo\nfoo\nfoo\nfoo\nfoo";

    @Test
    public void selectionStaysTheSameWhileSearching() {
        set(FIVE);
        select(1, 0, 2, 3);
        open(FindPanel.Scope.TEXT, "foo", "bar");
        assertEquals(FindPanel.Scope.SELECTION, get(() -> window.find().scope()));
        counted("2 Treffer");
        picture("31-auswahl");
        for (int i = 0; i < 3; i++) {
            click("find.next");
        }
        assertEquals(new Hit(1, 0, 1, 3), get(() -> area().selected())); // around, within the two
        click("find.replaceAll");
        assertEquals("foo\nbar\nbar\nfoo\nfoo", text());
    }

    @Test
    public void oneByOneOnlyInTheSelection() {
        set(FIVE);
        select(1, 0, 2, 3);
        open(FindPanel.Scope.TEXT, "foo", "bar");
        for (int i = 0; i < 5; i++) {
            click("find.replaceOne");
        }
        assertEquals("foo\nbar\nbar\nfoo\nfoo", text());
    }

    @Test
    public void selectionAfterReplacing() {
        set("aa aa aa");
        select(0, 0, 0, 5);
        open(FindPanel.Scope.SELECTION, "aa", "b");
        click("find.replaceAll");
        assertEquals("b b aa", text());
        run(() -> window.find().find.setText("a"));
        click("find.replaceAll");
        assertEquals("b b aa", text());
        run(() -> window.find().find.setText("b"));
        click("find.replaceAll");
        assertEquals("b b aa", text());
    }

    @Test
    public void selectionMovesWithChanges() {
        set(FIVE);
        select(1, 0, 2, 3);
        open(FindPanel.Scope.TEXT, "foo", "bar");
        run(() -> document().replace(new Hit(0, 0, 0, 0), "neu\nfoo\n"));
        assertEquals(new Hit(3, 0, 4, 3), document().scope);
        run(() -> document().replace(new Hit(3, 0, 3, 0), "foo "));
        counted("3 Treffer");
        run(() -> window.find().close());
        assertNull(document().scope);
    }

    @Test
    public void allOpenMeansAll() throws Exception {
        for (String name : List.of("a", "b", "c")) {
            open(file(name + ".txt", "foo".getBytes()));
        }
        keep();
        restart();
        assertTrue(get(() -> window.loadedTabs().size()) < 3);
        open(FindPanel.Scope.OPEN, "foo", "bar");
        click("find.list");
        assertTrue(title(), title().contains("3 Treffer"));
        click("find.replaceAll");
        for (int i = 0; i < 3; i++) {
            tab(i);
            assertEquals("bar", text());
        }
    }

    private String title() {
        return get(() -> ((Label) field(field(window, "results"), "title")).getText());
    }

    @Test
    public void openFilesBeyondTheList() throws Exception {
        Path folder = temporary.newFolder("viele").toPath().toRealPath();
        Files.writeString(folder.resolve("a.txt"), "foo\n".repeat(10_000));
        Path last = Files.writeString(folder.resolve("z.txt"), "foo");
        open(last);
        open(FindPanel.Scope.FOLDER, "foo", "x");
        folder(folder);
        answer("find.replaceAll");
        click("find.replaceAll");
        assertEquals(1, asked.size());
        assertTrue(Files.readString(folder.resolve("a.txt")).startsWith("x\nx\n"));
        assertEquals("foo", Files.readString(last));
        run(() -> window.tabPane().getSelectionModel().select(window.tabPane().getTabs().size() - 1));
        assertEquals("x", text());
        assertFalse(get(() -> document().isSaved()));
    }

    @Test
    public void openFilesByAnotherName() throws Exception {
        Path folder = temporary.newFolder("Dir").toPath().toRealPath();
        Path file = Files.writeString(folder.resolve("a.txt"), "foo");
        Path link = symlink(folder.resolveSibling("link"), folder);
        open(file);
        type("foo ");
        open(FindPanel.Scope.FOLDER, "foo", "x");
        folder(link);
        click("find.list");
        assertTrue(title(), title().contains("2 Treffer"));
        answer("find.replaceAll");
        click("find.replaceAll");
        assertEquals("x x", text());
        assertEquals("foo", Files.readString(file));
    }

    @Test
    public void difficultFilesDoNotEndTheSearch() throws Exception {
        Path folder = temporary.newFolder("schwer").toPath();
        Files.writeString(folder.resolve("a.txt"), "ab");
        Files.writeString(folder.resolve("b.txt"), "ab".repeat(1_000_000));
        Files.writeString(folder.resolve("c.txt"), "ab");
        Files.write(folder.resolve("film.mp4"), new byte[] {'a', 'b', 0, 0});
        open(FindPanel.Scope.FOLDER, "(a|b)+", "");
        run(() -> window.find().setMode(Mode.REGEX));
        folder(folder);
        click("find.list");
        assertTrue(title(), title().contains(Texts.count("results.skipped", 1).strip()));
        assertTrue(title(), title().contains("2 Treffer"));
    }

    @Test
    public void enterSearchesTheFolder() throws Exception {
        Path folder = temporary.newFolder("ordner").toPath();
        Files.writeString(folder.resolve("x.txt"), "needle");
        open(FindPanel.Scope.FOLDER, "needle", "");
        folder(folder);
        run(() -> press(window.find().find, KeyCode.ENTER));
        idle();
        assertTrue(title(), title().contains("1 Treffer"));
        counted("");
        assertTrue(get(() -> ((Node) field(window.find(), "next")).isDisabled()));
    }

    @Test
    public void listingALongLine() {
        set("12,".repeat(3_000_000));
        open(FindPanel.Scope.TEXT, "12", "");
        long start = System.nanoTime();
        click("find.list");
        assertTrue((System.nanoTime() - start) / 1e9 < limit(5));
        assertTrue(title(), title().contains("3.000.000 Treffer") || title().contains("3,000,000"));
    }

    private String taken(Mode mode, String text) {
        set(text);
        run(() -> {
            window.find().close();
            window.find().setMode(mode);
            area().select(new Hit(0, 0, 0, document().line(0).length()));
            window.find().open(FindPanel.Scope.TEXT, false);
        });
        return get(() -> window.find().find.getText());
    }

    @Test
    public void selectedTextIsFound() {
        assertEquals("a\\ty", taken(Mode.PLAIN, "a\ty"));
        assertEquals(Mode.ESCAPED, get(() -> window.find().mode()));
        counted("1 von 1");
        assertEquals("C:\\\\neu\\\\test", taken(Mode.ESCAPED, "C:\\neu\\test"));
        counted("1 von 1");
        assertEquals("a\\.b\\(c\\)\\$", taken(Mode.REGEX, "a.b(c)$"));
        counted("1 von 1");
        // An expression that finds just this stays.
        run(() -> window.find().find.setText("\\w+"));
        assertEquals("\\w+", taken(Mode.REGEX, "Wort"));
    }

    @Test
    public void pastedTabsAndLineEnds() {
        open(FindPanel.Scope.TEXT, "a", "b\\c");
        run(() -> {
            window.find().find.selectAll();
            assertFalse(window.find().put(window.find().find, "harmlos"));
            assertTrue(window.find().put(window.find().find, "x\ty\r\nz\\n\n"));
        });
        assertEquals("x\\ty\\nz\\\\n", get(() -> window.find().find.getText()));
        assertEquals("b\\\\c", get(() -> window.find().replace.getText()));
    }

    @Test
    public void runawayExpression() {
        set(("a".repeat(300) + "!\n").repeat(200));
        find(Mode.REGEX, "foo", "");
        counted(Texts.text("find.none"));
        run(() -> window.find().find.setText("(a+)+\\1x"));
        counted(Texts.text("busy.find"));
        long start = System.nanoTime();
        draw();
        double seconds = (System.nanoTime() - start) / 1e9;
        assertTrue("" + seconds, seconds < limit(0.7));
        picture("32-dauert");
        click("stop");
        counted(Texts.text("stopped"));
    }

    @Test
    public void marksOverLineEnds() {
        set("a b\n".repeat(30_000));
        find(Mode.REGEX, "a\\sb", "");
        counted(Texts.text("find.number", Texts.number(1), Texts.number(30_000)));
        var marks = (List<?>) field(document().painter, "marks");
        assertEquals(30_000, marks.size());
    }

    @Test
    public void emptyMatchesAreReachedAndCounted() {
        set("xab");
        find(Mode.REGEX, "x*", "");
        counted(Texts.text("find.number", 1, 4)); // the first is selected right away
        for (int i = 2; i <= 5; i++) {
            click("find.next");
            counted(Texts.text("find.number", (i - 1) % 4 + 1, 4));
        }
    }

    @Test
    public void replaceOneDoesNotMeetAnotherChange() {
        set("foo\nb\na");
        find(Mode.PLAIN, "foo", "bar");
        click("find.next");
        var go = hold();
        run(() -> {
            try {
                var one = FindPanel.class.getDeclaredMethod("replaceOne");
                one.setAccessible(true);
                one.invoke(window.find());
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        run(() -> window.tabPane().requestFocus());
        call("lines", de.schliweb.notepadfx.core.LineOps.SORT, several());
        go.countDown();
        idle();
        assertEquals("a\nb\nfoo", text());
    }

    private static Object several() {
        for (Class<?> one : MainWindow.class.getDeclaredClasses()) {
            if (one.isEnum()) {
                return one.getEnumConstants()[1];
            }
        }
        throw new AssertionError();
    }

    @Test
    public void narrowWindow() {
        run(() -> {
            window.stage.setWidth(800);
            window.stage.setHeight(500);
        });
        find(Mode.REGEX, "a(b)", "x");
        var root = get(() -> (javafx.scene.layout.Region) window.stage.getScene().getRoot());
        run(() -> {
            root.resize(800, 500);
            root.applyCss();
            root.layout();
            for (Node one : window.find().lookupAll(".check-box")) {
                var box = (javafx.scene.control.CheckBox) one;
                if (shown(box)) {
                    var shown = (javafx.scene.text.Text) box.lookup(".text");
                    assertEquals(box.getText(), shown.getText());
                }
            }
        });
        picture("33-schmal");
    }

    @Test
    public void escapeFromTheText() {
        set(FIVE);
        open(FindPanel.Scope.TEXT, "foo", "bar");
        click("find.list");
        run(() -> {
            area().requestFocus();
            press(area(), KeyCode.ESCAPE);
        });
        assertFalse(get(() -> window.find().isVisible()));
        run(() -> press(area(), KeyCode.ESCAPE));
        assertNull(get(() -> window.stage.getScene().getRoot().lookup(".results")));
    }

    @Test
    public void keys() {
        set("int a;");
        run(() -> {
            document().setLanguage(de.schliweb.notepadfx.core.Language.JAVA);
            boolean mac = System.getProperty("os.name").startsWith("Mac");
            area().requestFocus();
            area().fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "/", "7", KeyCode.DIGIT7, true, !mac, false, mac));
        });
        idle();
        assertEquals("//int a;", text().replace(" int", "int"));
        double before = get(() -> window.font().getSize());
        run(() -> {
            boolean mac = System.getProperty("os.name").startsWith("Mac");
            area().fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "=", "=", KeyCode.EQUALS, false, !mac, false, mac));
        });
        assertTrue(get(() -> window.font().getSize()) > before);
    }

    @Test
    public void newTabGetsTheKeyboard() {
        open(FindPanel.Scope.TEXT, "foo", "bar");
        menu("new");
        run(() -> {});
        assertEquals(area(), get(() -> window.stage.getScene().getFocusOwner()));
        menu("previousTab");
        run(() -> {});
        assertEquals(area(), get(() -> window.stage.getScene().getFocusOwner()));
        assertNotNull(text());
    }

    @Test
    public void typingSelectsTheFirstMatchFromTheCaretOn() {
        set("eins\nzwei\ndrei\nvier");
        select(1, 2, 1, 2);
        find(Mode.REGEX, "^(.*)$", "");
        counted(Texts.text("find.number", 3, 4)); // the match after the caret, not the line it is in
        assertEquals(new Hit(2, 0, 2, 4), get(() -> area().selected()));
        assertEquals(new Hit(2, 0, 2, 4), get(() -> document().painter.current()));
        // Typing on keeps the match where it is, if it still is one.
        run(() -> window.find().find.setText("^(d.*)$"));
        counted(Texts.text("find.number", 1, 1));
        assertEquals(new Hit(2, 0, 2, 4), get(() -> area().selected()));
        // Moving away leaves no frame behind.
        select(0, 1, 0, 1);
        assertNull(get(() -> document().painter.current()));
    }

    @Test
    public void searchingInTheSelectionKeepsIt() {
        set(FIVE);
        select(1, 0, 2, 3);
        open(FindPanel.Scope.TEXT, "foo", "");
        counted("2 Treffer");
        assertEquals(new Hit(1, 0, 2, 3), get(() -> area().selected()));
    }

    @Test
    public void openingDoesNotWaitForARunawayExpression() {
        set("a".repeat(40) + "\nABC");
        run(() -> {
            window.find().open(FindPanel.Scope.TEXT, false);
            window.find().setMode(Mode.REGEX);
            window.find().find.setText("(a+)+\\1x");
            window.find().close();
        });
        select(0, 0, 0, 40);
        long start = System.nanoTime();
        run(() -> window.find().open(FindPanel.Scope.TEXT, false));
        double seconds = (System.nanoTime() - start) / 1e9;
        assertTrue(seconds + " s", seconds < limit(1));
        // Not known to be a match, so the selection is what is searched for now.
        assertEquals("a".repeat(40), get(() -> window.find().find.getText()));
        // A match as the search sees it, here without regard to case, stays in the field.
        run(() -> {
            window.find().find.setText("abc");
            window.find().close();
        });
        select(1, 0, 1, 3);
        run(() -> window.find().open(FindPanel.Scope.TEXT, false));
        assertEquals("abc", get(() -> window.find().find.getText()));
        run(() -> window.find().close());
    }

    @Test
    public void aCaretInsideAMatchGoesOnToTheNextOneThatIsCounted() {
        set("12345 678");
        select(0, 2, 0, 2);
        find(Mode.REGEX, "\\d+", "N");
        counted(Texts.text("find.number", 2, 2));
        assertEquals(new Hit(0, 6, 0, 9), get(() -> area().selected()));
        click("find.replaceOne");
        assertEquals("12345 N", text());
        // F3 from a caret inside a match too.
        set("aaaa b aa");
        run(() -> window.find().find.setText("aa"));
        select(0, 1, 0, 1);
        click("find.next");
        assertEquals(new Hit(0, 2, 0, 4), get(() -> area().selected()));
    }

    @Test
    public void openingAgainOnAMatchOfSeveralLinesKeepsTheScope() {
        set("x a\nb y a\nb");
        find(Mode.ESCAPED, "a\\nb", "");
        counted(Texts.text("find.number", 1, 2));
        run(() -> window.find().open(FindPanel.Scope.TEXT, false));
        assertEquals(FindPanel.Scope.TEXT, get(() -> window.find().scope()));
        counted(Texts.text("find.number", 1, 2));
    }

    @Test
    public void f3AfterClosingInTheSelectionGoesThroughTheText() {
        set(FIVE);
        select(1, 0, 2, 3);
        open(FindPanel.Scope.TEXT, "foo", "");
        counted("2 Treffer");
        run(() -> window.find().close());
        select(3, 1, 3, 1);
        run(() -> window.find().next(true));
        until("found", () -> area().selected().equals(new Hit(4, 0, 4, 3)));
    }

    @Test
    public void editKeysOnTheFindPanelLeaveTheTextAlone() {
        type("hallo");
        open(FindPanel.Scope.TEXT, "abc", "");
        run(() -> ((Node) field(window.find(), "matchCase")).requestFocus());
        assertTrue(get(() -> window.stage.getScene().getFocusOwner() == field(window.find(), "matchCase")));
        menu("undo");
        menu("paste");
        menu("cut");
        assertEquals("hallo", text());
        assertEquals("abc", get(() -> window.find().find.getText()));
    }

    @Test
    public void theFrameOfTheCurrentMatchStaysWithTheSearch() {
        set("foo foo");
        open(FindPanel.Scope.TEXT, "foo", "");
        counted(Texts.text("find.number", 1, 2));
        Document first = document();
        assertNotNull(get(() -> first.painter.current()));
        menu("new");
        assertNull(get(() -> first.painter.current()));
    }
}
