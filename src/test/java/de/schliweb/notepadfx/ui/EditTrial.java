package de.schliweb.notepadfx.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import de.schliweb.notepadfx.core.Language;
import de.schliweb.notepadfx.core.Search.Hit;
import java.util.List;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.InputMethodTextRun;
import javafx.scene.input.KeyCode;
import org.junit.Test;

/** Changing lines, setting texts anew, and typing. */
public class EditTrial extends Trial {

    private Hit selected() {
        return get(() -> area().selected());
    }

    private void compose(String text, String done) {
        run(() -> area().getOnInputMethodTextChanged().handle(new InputMethodEvent(
                InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                text.isEmpty() ? List.of() : List.of(new InputMethodTextRun(
                        text, javafx.scene.input.InputMethodHighlight.UNSELECTED_RAW)),
                done, text.length())));
    }

    @Test
    public void otherThingsEndAComposition() {
        type("one two");
        compose("^", "");
        menu("undo");
        assertEquals("one ", text());
        compose("", "ê");
        assertEquals("one ê", text());
        compose("^", "");
        menu("duplicate");
        assertEquals("one ê\none ê", text());
        compose("", "â");
        menu("undo");
        menu("undo");
        assertEquals("one ê", text());
    }

    @Test
    public void keepingDoesNotDisturbAComposition() {
        type("a");
        compose("^", "");
        call("keep");
        run(() -> window.find().later());
        assertEquals("a^", get(() -> document().line(0)));
        compose("", "ê");
        assertEquals("aê", text());
    }

    @Test
    public void oneSelectedLineIsASelection() {
        set("  a\n  {\"x\":1}\n  c  ");
        select(1, 0, 1, 9);
        menu("trim");
        assertEquals("  a\n{\"x\":1}\n  c  ", text());
        select(1, 0, 2, 0);
        menu("pretty");
        assertEquals("  a\n{\n    \"x\": 1\n}\n  c  ", text());
        menu("undo");
        set("b\nc\na");
        select(0, 0, 1, 0);
        menu("sort"); // one line cannot be sorted
        assertEquals("a\nb\nc", text());
    }

    @Test
    public void partOfALine() {
        set("12:01 INFO {\"x\":[1,2]} ende");
        select(0, 11, 0, 22);
        menu("pretty");
        assertEquals("12:01 INFO {\n    \"x\": [\n        1,\n        2\n    ]\n} ende", text());
        menu("undo");
        assertEquals("12:01 INFO {\"x\":[1,2]} ende", text());
        set("ab {\"x\":falsch}");
        select(0, 3, 0, 15);
        menu("pretty");
        assertEquals(new Hit(0, 8, 0, 9), selected());
        // Spaces selected around it stay, as everything else in the line.
        set("12:01 INFO {\"x\":1} ende");
        select(0, 10, 0, 20);
        menu("minify");
        assertEquals("12:01 INFO {\"x\":1} ende", text());
        // In an HTML file a part with tags is HTML: the space between the words stays.
        run(() -> document().setLanguage(Language.HTML));
        set("<p>x <div><span>a</span> <span>b</span></div> <br></p>");
        select(0, 5, 0, 46);
        menu("minify");
        assertEquals("<p>x <div><span>a</span> <span>b</span></div> <br></p>", text());
        set("x <p>a<br>b</p>");
        select(0, 2, 0, 15);
        menu("pretty");
        assertTrue(text(), text().startsWith("x <p>a<br>b</p>"));
    }

    @Test
    public void mistakeIsShown() {
        set("{\n\"a\": 1,\n\"b\": falsch\n}" + "\n".repeat(300));
        run(() -> area().select(Document.at(200, 0)));
        menu("pretty");
        assertEquals(new Hit(2, 5, 2, 6), selected());
        assertTrue(message().startsWith("Zeile 3, Spalte 6"));
        assertTrue(get(() -> ((Label) window.stage.getScene().getRoot().lookup(".message"))
                .getStyleClass().contains("error")));
        picture("50-fehler");
        menu("new");
        assertFalse(get(() -> ((Label) window.stage.getScene().getRoot().lookup(".message"))
                .getStyleClass().contains("error")));
    }

    @Test
    public void goingToAPlace() {
        set(("0123456789\n").repeat(2000));
        for (Object[] one : new Object[][] {
            {"12", 11, 0}, {"12:5", 11, 4}, {"Zeile 12, Spalte 5: falsch", 11, 4}, {"1.200", 1199, 0},
            {"99999999999", 2000, 0}, {"0", 0, 0}, {"12:500", 11, 10}
        }) {
            assertTrue(get(() -> MainWindow.goTo(window.current(), (String) one[0])));
            int line = (int) one[1];
            int column = (int) one[2];
            assertEquals((String) one[0], new Hit(line, column, line, column), selected());
        }
        assertFalse(get(() -> MainWindow.goTo(window.current(), "oben")));
    }

    @Test
    public void movingToTheEndAndBack() {
        set("A\nB\nC");
        select(0, 0, 2, 0);
        menu("down");
        assertEquals("C\nA\nB", text());
        menu("up");
        assertEquals("A\nB\nC", text());
        set("A\nB");
        select(0, 0, 1, 0);
        menu("down");
        menu("up");
        assertEquals("A\nB", text());
    }

    @Test
    public void manyLinesInTheBackground() {
        set("ab\n".repeat(200_000));
        run(() -> document().setLanguage(Language.JAVA));
        run(() -> area().selectAll());
        long start = System.nanoTime();
        run(() -> press(area(), KeyCode.TAB));
        double blocked = (System.nanoTime() - start) / 1e9;
        assertTrue("" + blocked, blocked < limit(0.3));
        assertTrue(get(() -> window.work.isBusy()));
        idle();
        assertEquals("    ab", get(() -> document().line(150_000)));
        run(() -> area().selectAll());
        menu("comment");
        assertEquals("//ab", get(() -> document().line(150_000)).replace(" ", ""));
        run(() -> area().selectAll());
        menu("comment");
        run(() -> area().selectAll());
        menu("upper");
        assertEquals("    AB", get(() -> document().line(150_000)));
        for (int i = 0; i < 4; i++) {
            menu("undo");
        }
        assertEquals("ab", get(() -> document().line(150_000)));
    }

    @Test
    public void upperCaseOfAPart() {
        set("straße x\nzwei drei");
        select(0, 3, 1, 4);
        menu("upper");
        assertEquals("strASSE X\nZWEI drei", text());
        assertEquals(new Hit(0, 3, 1, 4), selected());
    }

    @Test
    public void pastingIntoAVeryLongLine() {
        set("x".repeat(20_000_000));
        long start = System.nanoTime();
        run(() -> area().replaceSelection("kurz\n".repeat(1000)));
        double seconds = (System.nanoTime() - start) / 1e9;
        assertTrue("" + seconds, seconds < limit(0.7));
        assertEquals(1001, (int) get(() -> document().size()));
        menu("undo");
        assertEquals(1, (int) get(() -> document().size()));
    }

    @Test
    public void copiesOfALongLineAreNotKept() {
        set("y".repeat(4_000_000));
        for (int i = 0; i < 60; i++) {
            type("a");
            run(() -> document().snapshot());
        }
        long size = get(() -> document().store().size());
        assertTrue("" + size, size < 100_000_000);
        while (get(() -> document().canUndo())) {
            menu("undo");
            if (document().line(0).isEmpty()) {
                break;
            }
        }
    }

    @Test
    public void readToThoseWhoCannotSee() throws Exception {
        open(file("stimme.txt", "a\r\nb\r\n".getBytes()));
        type("x");
        draw();
        run(() -> {
            assertEquals("● stimme.txt", window.tabPane().getSelectionModel().getSelectedItem().getText());
            int named = 0;
            for (Node one : window.stage.getScene().getRoot().lookupAll(".menu-button")) {
                if (one instanceof MenuButton button && button.getAccessibleText() != null) {
                    named++;
                }
            }
            assertEquals(3, named);
        });
    }

    @Test
    public void htmlPage() throws Exception {
        open(file("seite.html", """
                <!DOCTYPE html>
                <html><head><meta charset="utf-8"><title>T</title></head>
                <body><p><b>Hallo</b> <i>Welt</i><br>x</p><pre><span>a:</span>
                <span>    b</span></pre></body></html>
                """.getBytes()));
        menu("pretty");
        picture("51-html");
        assertTrue(text(), text().contains("<b>Hallo</b> <i>Welt</i>"));
        assertTrue(text(), text().contains("<span>a:</span>\n<span>    b</span></pre>"));
        menu("minify");
        assertTrue(text(), text().contains("<b>Hallo</b> <i>Welt</i>"));
    }

    /** A mouse event in the text, at a place within the area. */
    private void mouse(
            javafx.event.EventType<javafx.scene.input.MouseEvent> type, double x, int clicks,
            boolean still) {
        run(() -> {
            EditorArea area = area();
            Node text = area.lookupAll("*").stream()
                    .filter(javafx.scene.text.TextFlow.class::isInstance).findFirst().orElseThrow();
            javafx.geometry.Point2D scene = area.localToScene(x, 12);
            var window = area.getScene().getWindow();
            double screenX = window.getX() + area.getScene().getX() + scene.getX();
            double screenY = window.getY() + area.getScene().getY() + scene.getY();
            javafx.event.Event.fireEvent(text, new javafx.scene.input.MouseEvent(
                    type, x, 12, screenX, screenY, javafx.scene.input.MouseButton.PRIMARY, clicks,
                    false, false, false, false, type == javafx.scene.input.MouseEvent.MOUSE_PRESSED,
                    false, false, false, false, still, null));
        });
    }

    @Test
    public void draggingAfterAClickSelectsNeitherWordNorLine() {
        set("Der Hund bellt laut im Garten.");
        draw();
        var pressed = javafx.scene.input.MouseEvent.MOUSE_PRESSED;
        var released = javafx.scene.input.MouseEvent.MOUSE_RELEASED;
        var clicked = javafx.scene.input.MouseEvent.MOUSE_CLICKED;
        for (int clicks = 2; clicks <= 3; clicks++) {
            mouse(pressed, 120, clicks, true);
            Hit before = selected();
            mouse(released, 200, clicks, false);
            mouse(clicked, 200, clicks, false);
            assertEquals(before, selected());
        }
        // Without moving it is a double click still.
        mouse(pressed, 120, 2, true);
        mouse(released, 120, 2, true);
        mouse(clicked, 120, 2, true);
        assertEquals(new Hit(0, 4, 0, 8), selected());
    }
}
