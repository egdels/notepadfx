package de.schliweb.notepadfx.ui;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import de.schliweb.notepadfx.core.Encoding;
import de.schliweb.notepadfx.core.Eol;
import de.schliweb.notepadfx.core.Language;
import de.schliweb.notepadfx.core.Query.Mode;
import de.schliweb.notepadfx.core.Search.Hit;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.input.InputMethodEvent;
import javafx.scene.input.InputMethodTextRun;
import javafx.scene.input.KeyCode;
import org.junit.Test;

/** Walks through the app: one thing after another, as a person would. */
public class AppTrial extends Trial {

    @Test
    public void typingAndUndo() {
        type("  int a = 1;\nnoch ein Wort");
        assertEquals("  int a = 1;\n  noch ein Wort", text());
        menu("undo");
        assertEquals("  int a = 1;\n  noch ein ", text());
        menu("undo");
        assertEquals("  int a = 1;\n  noch ", text());
        menu("redo");
        assertEquals("  int a = 1;\n  noch ein ", text());
        run(() -> press(area(), KeyCode.BACK_SPACE));
        assertEquals("  int a = 1;\n  noch ein", text());
        while (get(() -> window.current().document().canUndo())) {
            menu("undo");
        }
        assertEquals("", text());
        assertTrue(get(() -> window.current().document().isSaved()));
    }

    /** A dead key such as ^ comes as an input method's event, not as a key. */
    @Test
    public void deadKeys() {
        type("a");
        EditorArea area = area();
        run(() -> area.getOnInputMethodTextChanged().handle(new InputMethodEvent(
                InputMethodEvent.INPUT_METHOD_TEXT_CHANGED,
                List.of(new InputMethodTextRun("^", javafx.scene.input.InputMethodHighlight.UNSELECTED_RAW)), "", 1)));
        assertEquals("a^", get(() -> document().line(0))); // text() would end it
        run(() -> area.getOnInputMethodTextChanged().handle(new InputMethodEvent(
                InputMethodEvent.INPUT_METHOD_TEXT_CHANGED, List.of(), "ê", 0)));
        assertEquals("aê", text());
        menu("undo");
        assertEquals("", text());
    }

    @Test
    public void searchingAndReplacing() {
        set("name=Anna\nname=Bert\nalter=7\nName=Carla\n");
        find(Mode.REGEX, "name=(\\w+)", "\\U$1");
        until("counted", () -> window.stage.getScene().getRoot().lookupAll(".label").stream()
                .anyMatch(l -> "1 von 3".equals(((Label) l).getText())));
        picture("01-suchen");
        assertEquals(new Hit(0, 0, 0, 9), get(() -> area().selected()));
        click("find.replaceOne");
        assertEquals("ANNA\nname=Bert\nalter=7\nName=Carla\n", text());
        assertEquals(new Hit(1, 0, 1, 9), get(() -> area().selected()));
        picture("02-ersetzen");
        click("find.replaceAll");
        assertEquals("ANNA\nBERT\nalter=7\nCARLA\n", text());
        assertEquals("2 Stellen ersetzt", message());
        menu("undo");
        assertEquals("ANNA\nname=Bert\nalter=7\nName=Carla\n", text());
        find(Mode.REGEX, "a(b", "");
        until("error", () -> window.stage.getScene().getRoot().lookup(".note.error") != null);
        picture("03-fehler");
        assertTrue(get(() -> ((Label) window.stage.getScene().getRoot().lookup(".note")).getText()
                .contains("Gruppe wird nicht geschlossen")));
        find(Mode.ESCAPED, "\\n", ", ");
        click("find.replaceAll");
        assertEquals("ANNA, name=Bert, alter=7, Name=Carla, ", text());
        menu("undo");
        find(Mode.PLAIN, "a", "");
        click("find.list");
        picture("04-liste");
    }

    @Test
    public void searchingInAFolder() throws Exception {
        Path sub = Files.createDirectories(temporary.getRoot().toPath().resolve("texte/unter"));
        Files.write(sub.resolve("a.txt"), "Grüße\r\nalt\r\n".getBytes("windows-1252"));
        Files.write(sub.getParent().resolve("b.txt"), "alt alt".getBytes());
        Files.write(sub.getParent().resolve("c.bin"), new byte[] {'a', 'l', 't', 0, 0, 1, 2});
        open(sub.getParent().resolve("b.txt"));
        run(() -> {
            window.find().open(FindPanel.Scope.FOLDER, false);
            window.find().find.setText("alt");
        });
        click("find.list");
        picture("05-ordner");
        var query = new de.schliweb.notepadfx.core.Query(Mode.PLAIN, "alt", "neu", true, false, false).ready();
        var search = new FolderSearch(sub.getParent(), "*.txt", true, query);
        var cancel = new de.schliweb.notepadfx.core.Cancel();
        assertEquals(3, search.find(cancel, share -> {}).count());
        assertEquals(3, search.replace(cancel, share -> {}).count());
        assertArrayEquals("Grüße\r\nneu\r\n".getBytes("windows-1252"), Files.readAllBytes(sub.resolve("a.txt")));
        // A * among the patterns takes every file; a link is not searched, and that is said.
        Path folder = Files.createDirectories(temporary.getRoot().toPath().resolve("gemischt"));
        Files.writeString(folder.resolve("A.java"), "alt");
        Files.writeString(folder.resolve("b.md"), "alt");
        boolean links = true;
        try {
            Files.createSymbolicLink(folder.resolve("l.md"), folder.resolve("b.md"));
        } catch (UnsupportedOperationException | java.io.IOException e) {
            links = false; // Windows without the right to make links
        }
        var results = new FolderSearch(folder, "*.java;*", true, query).find(cancel, share -> {});
        assertEquals(2, results.count());
        assertEquals(links ? 1 : 0, results.skipped.size());
        // An open text not read yet may have unsaved changes: its file is left alone.
        var waiting = new FolderSearch(folder, "*.java", true, query);
        waiting.notReady(folder.resolve("A.java"));
        assertEquals(0, waiting.find(cancel, share -> {}).count());
        assertEquals(0, waiting.replace(cancel, share -> {}).count());
        assertEquals("alt", Files.readString(folder.resolve("A.java")));
    }

    @Test
    public void lineOperations() {
        set("c\na\nb\na\n");
        menu("sort");
        assertEquals("a\na\nb\nc\n", text());
        menu("unique");
        assertEquals("a\nb\nc\n", text());
        menu("duplicate");
        assertEquals("a\na\nb\nc\n", text());
        menu("delete");
        menu("down");
        assertEquals("a\nc\nb\n", text());
        run(() -> area().select(new Hit(0, 0, 1, 1)));
        menu("join");
        assertEquals("a c\nb\n", text());
        menu("undo");
        menu("undo");
        menu("undo");
        menu("undo");
        menu("undo");
        menu("undo");
        assertEquals("c\na\nb\na\n", text());
        run(() -> area().selectAll());
        menu("delete");
        assertEquals("", text());
        menu("undo");
        assertEquals("c\na\nb\na\n", text());
        run(() -> {
            area().select(new Hit(0, 0, 2, 0));
            press(area(), KeyCode.TAB);
        });
        assertEquals("    c\n    a\nb\na\n", text());
    }

    @Test
    public void formatting() {
        set("{\"a\":[1,{\"b\":\"ü\"}],\"c\":true}");
        menu("pretty");
        assertEquals("{\n    \"a\": [\n        1,\n        {\n            \"b\": \"ü\"\n        }\n    ],\n"
                + "    \"c\": true\n}", text());
        assertEquals(Language.JSON, document().language());
        picture("06-json");
        menu("minify");
        assertEquals("{\"a\":[1,{\"b\":\"ü\"}],\"c\":true}", text());
        set("{\"a\": falsch}");
        menu("pretty");
        assertEquals("Zeile 1, Spalte 7: „falsch“ gehört in Anführungszeichen. Nichts geändert.", message());
        menu("new");
        set("<a><b x=\"1\">t</b><c/></a>\n");
        menu("pretty");
        assertEquals("<a>\n    <b x=\"1\">t</b>\n    <c/>\n</a>\n", text());
    }

    @Test
    public void comparing() throws Exception {
        Path old = file("alt.java", "class A {\n    int a = 1;\n    int b = 2;\n\n    void x() {}\n}\n".getBytes());
        Path now = file("neu.java", "class A {\n    int a = 10;\n    int b = 2;\n    int c = 3;\n\n}\n".getBytes());
        open(old);
        open(now);
        menu("compareTabs");
        run(() -> {});
        picture("07-vergleich");
        CompareTab compare = (CompareTab) get(() -> window.tabPane().getSelectionModel().getSelectedItem());
        assertNotNull(compare);
        click("compare.toRight"); // from the new text on the left to the old one on the right
        click("compare.toRight");
        click("compare.toRight");
        picture("08-gleich");
        run(() -> window.tabPane().getSelectionModel().select(1 - 1));
        idle();
        assertEquals(Files.readString(now), text());
        menu("compareSaved");
        picture("09-gespeichert");
        // All of it fits, so it starts with the first line.
        Tab compared = get(() -> window.tabPane().getSelectionModel().getSelectedItem());
        assertEquals(2L, (long) get(() -> compared.getContent().lookupAll(".line-number-text").stream()
                .filter(n -> ((javafx.scene.text.Text) n).getText().equals("1")
                        && n.localToScene(0, 0).getY() >= compared.getContent().lookup(".code-area")
                                .localToScene(0, 0).getY()).count()));
    }

    @Test
    public void encodingsAndSaving() throws Exception {
        Path file = file("umlaute.txt", "Grüße\r\naus Köln\r\n".getBytes("windows-1252"));
        open(file);
        assertEquals("Windows-1252", document().encoding.label());
        assertEquals(Eol.CRLF, document().eol);
        picture("10-encoding");
        type("x");
        menu("save");
        assertArrayEquals("xGrüße\r\naus Köln\r\n".getBytes("windows-1252"), Files.readAllBytes(file));
        assertTrue(get(() -> document().isSaved()));
        run(() -> document().setFormat(Encoding.UTF16LE, Eol.LF));
        assertFalse(get(() -> document().isSaved()));
        menu("save");
        assertArrayEquals("﻿xGrüße\naus Köln\n".getBytes(StandardCharsets.UTF_16LE), Files.readAllBytes(file));
        try (var files = Files.list(file.getParent())) {
            assertTrue(files.noneMatch(f -> f.toString().endsWith(".part")));
        }
        assertEquals("ISO-8859-15", new Encoding(Charset.forName("ISO-8859-15"), false).label());
    }

    /** What is not saved is there again after a restart, without any question. */
    @Test
    public void restarting() throws Exception {
        Path file = file("datei.txt", "eins\nzwei".getBytes());
        type("\uFEFFnur ein Gedanke"); // a mark at the start is part of the text here
        open(file);
        run(() -> area().select(Document.at(1, 4)));
        type(" und drei");
        assertEquals("eins\nzwei und drei", text());
        run(() -> window.stage.getScene().getWindow());
        run(() -> {
            try {
                var keep = MainWindow.class.getDeclaredMethod("keep");
                keep.setAccessible(true);
                keep.invoke(window);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        until("kept", () -> Files.exists(folder.resolve("session.properties")));
        restart();
        assertEquals("eins\nzwei und drei", text());
        assertFalse(get(() -> document().isSaved()));
        assertEquals("eins\nzwei", Files.readString(file));
        run(() -> window.tabPane().getSelectionModel().select(0));
        idle();
        assertEquals("\uFEFFnur ein Gedanke", text());
        assertNull(document().file);
        picture("11-neustart");
    }

    @Test
    public void colours() throws Exception {
        open(file("Beispiel.java", """
                /* Ein Kommentar
                   über zwei Zeilen */
                @Deprecated
                public final class Beispiel {
                    private static final int MOST = 0x1F; // Ende
                    String text = "Hallo \\"Welt\\"" + 'c';
                }
                """.getBytes(StandardCharsets.UTF_8)));
        picture("12-java");
        choose("menu.looks.dark");
        run(() -> {});
        picture("13-dunkel");
        // The comment is opened: everything below changes its colour.
        run(() -> document().replace(new Hit(1, 20, 1, 22), ""));
        run(() -> {});
        picture("14-offen");
    }

    /** A list's match in a file that is not open yet is in sight, and the caret after a restart. */
    @Test
    public void scrollingToThePlace() throws Exception {
        Path folder = Files.createDirectories(temporary.getRoot().toPath().resolve("viele"));
        Files.writeString(folder.resolve("lang.txt"), "Zeile\n".repeat(700) + "hier\n" + "Zeile\n".repeat(700));
        run(() -> {
            window.find().open(FindPanel.Scope.FOLDER, false);
            window.find().find.setText("hier");
            ((javafx.scene.control.TextField) window.find().lookupAll(".text-field").toArray()[2])
                    .setText(folder.toString());
        });
        click("find.list");
        run(() -> {
            var list = (javafx.scene.control.ListView<?>) window.stage.getScene().getRoot().lookup(".list-view");
            list.getSelectionModel().select(1);
            list.getOnMouseClicked().handle(null);
        });
        idle();
        draw();
        run(() -> {});
        picture("16-stelle");
        assertEquals(new Hit(700, 0, 700, 4), get(() -> area().selected()));
        assertTrue(inSight("701"));
        run(() -> {
            try {
                var keep = MainWindow.class.getDeclaredMethod("keep");
                keep.setAccessible(true);
                keep.invoke(window);
            } catch (ReflectiveOperationException e) {
                throw new AssertionError(e);
            }
        });
        until("kept", () -> Files.exists(this.folder.resolve("session.properties")));
        restart();
        run(() -> {});
        draw();
        assertTrue(inSight("701"));
    }

    /** A text that gets much shorter or longer while its end is in sight. */
    @Test
    public void shrinkingAndGrowing() {
        set("a\n".repeat(5000) + "[" + "1,".repeat(3000) + "2]");
        for (int at : new int[] {5000, 2500, 0}) {
            run(() -> area().select(Document.at(at, 0)));
            draw();
            menu("unique");
            run(() -> {});
            draw();
            assertEquals(2, (int) get(() -> document().size()));
            assertTrue(inSight("1"));
            menu("undo");
            run(() -> {});
            draw();
            assertEquals(5001, (int) get(() -> document().size()));
        }
        set("[" + "1,".repeat(3000) + "2]");
        menu("pretty");
        run(() -> area().select(Document.at(2900, 0)));
        draw();
        assertTrue(inSight("2.901"));
        menu("minify");
        run(() -> {});
        draw();
        assertEquals(1, (int) get(() -> document().size()));
        menu("undo");
        run(() -> {});
        draw();
        assertEquals(3003, (int) get(() -> document().size()));
    }

    /** The same rows stay side by side while one side is scrolled. */
    @Test
    public void scrollingTogether() throws Exception {
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < 100_000; i++) {
            lines.append("Zeile ").append(i).append('\n');
        }
        open(file("a.txt", lines.toString().getBytes()));
        open(file("b.txt", lines.toString().replace("Zeile 5\n", "").replace("Zeile 70000\n", "neu\nneu\n").getBytes()));
        menu("compareTabs");
        draw();
        List<Node> sides = get(() -> List.copyOf(window.stage.getScene().getRoot().lookupAll(".compare .code-area")));
        assertEquals(2, sides.size());
        for (double value : new double[] {0.3, 0.70001, 0.0, 1.0, 0.123456}) {
            run(() -> {
                Event.fireEvent(sides.get(0), new javafx.scene.input.ScrollEvent(javafx.scene.input.ScrollEvent.SCROLL,
                        0, 0, 0, 0, false, false, false, false, false, false, 0, 0, 0, 0,
                        javafx.scene.input.ScrollEvent.HorizontalTextScrollUnits.NONE, 0,
                        javafx.scene.input.ScrollEvent.VerticalTextScrollUnits.NONE, 0, 0, null));
                sides.get(0).lookupAll(".scroll-bar").stream().map(javafx.scene.control.ScrollBar.class::cast)
                        .filter(b -> b.getOrientation() == javafx.geometry.Orientation.VERTICAL)
                        .forEach(b -> b.setValue(value));
            });
            run(() -> {});
            draw();
            // The lines stand at the same height. A line cut off at the top may be made on one side
            // only, so it is left out: from where both have lines on.
            List<Double> left = rowsAt(sides.get(0));
            List<Double> right = rowsAt(sides.get(1));
            double from = Math.max(left.getFirst(), right.getFirst());
            List<Double> a = left.stream().filter(y -> y >= from).limit(10).toList();
            List<Double> b = right.stream().filter(y -> y >= from).limit(10).toList();
            assertEquals(value + ": " + left + " " + right, a, b);
        }
        picture("15-gemeinsam");
    }

    /** Where the line numbers of a side stand, from the top. */
    private static List<Double> rowsAt(Node side) {
        return get(() -> side.lookupAll(".line-number").stream()
                .map(n -> n.localToScene(0, 0).getY()).sorted().toList());
    }

    /** Every message Java has for a faulty expression has a German one. */
    @Test
    public void messagesForExpressions() {
        for (String wrong : new String[] {"a(b", "a)", "*a", "[a", "[z-a]", "a{2", "a{3,2}", "{", "(?<1>a)",
                "(?<a>b)(?<a>c)", "\\k<x>", "\\p{Quatsch}", "(?<=a*)b", "a\\", "\\y", "\\x1", "(?Z)", "(?<a"}) {
            try {
                java.util.regex.Pattern.compile(wrong);
            } catch (java.util.regex.PatternSyntaxException e) {
                assertFalse(wrong + ": " + e.getDescription(),
                        Texts.regex(e.getDescription()).equals(e.getDescription()));
            }
        }
    }

    /** Only with -Pjson=<file>: a huge JSON text in a single line. */
    @Test
    public void hugeLine() throws Exception {
        org.junit.Assume.assumeNotNull(System.getProperty("json"));
        timed("öffnen", () -> open(Path.of(System.getProperty("json"))));
        picture("22-lange-zeile");
        timed("Buchstabe", () -> type(" "));
        timed("rückgängig", () -> menu("undo"));
        timed("formatieren", () -> menu("pretty"));
        picture("23-formatiert");
        System.out.println("ZEIT " + message());
        timed("rückgängig", () -> menu("undo"));
        timed("wiederholen", () -> menu("redo"));
        timed("zur Mitte", () -> run(() -> area().select(Document.at(document().size() / 2, 0))));
        timed("verkleinern", () -> menu("minify"));
    }

    /** Only with -Phuge=<file>: how a huge file feels. */
    @Test
    public void hugeFile() throws Exception {
        org.junit.Assume.assumeNotNull(System.getProperty("huge"));
        Path file = Path.of(System.getProperty("huge"));
        timed("öffnen", () -> open(file));
        int size = get(() -> window.current().document().size());
        System.out.println("ZEIT Zeilen " + size);
        timed("ans Ende", () -> run(() -> area().select(Document.at(size - 1, 0))));
        timed("zur Mitte", () -> run(() -> area().select(Document.at(size / 2, 0))));
        timed("1. Buchstabe", () -> type("a"));
        timed("2. Buchstabe", () -> type("b"));
        timed("20 Buchstaben", () -> type("cccccccccccccccccccc"));
        timed("neue Zeile", () -> type("\n"));
        timed("rückgängig", () -> menu("undo"));
        find(Mode.REGEX, "(\\d+) ms user=(\\w+)", "\\U$2\\E: $1 ms");
        long start = System.nanoTime();
        until("counted", () -> window.stage.getScene().getRoot().lookupAll(".label").stream()
                .anyMatch(l -> ((Label) l).getText() != null && ((Label) l).getText().matches(".*\\d Treffer")));
        System.out.println("ZEIT zählen " + (System.nanoTime() - start) / 1_000_000);
        timed("weiter", () -> click("find.next"));
        timed("alle ersetzen", () -> click("find.replaceAll"));
        System.out.println("ZEIT " + message());
        timed("rückgängig", () -> menu("undo"));
        timed("wiederholen", () -> menu("redo"));
        timed("rückgängig", () -> menu("undo"));
        run(() -> area().select(Document.at(100, 0)));
        menu("delete");
        timed("mit Platte vergleichen", () -> menu("compareSaved"));
        picture("20-gross-vergleich");
        assertEquals(100, (int) get(() -> ((CompareTab) window.tabPane().getSelectionModel().getSelectedItem()).row()));
        timed("nächster Unterschied", () -> click("compare.next"));
        timed("zurück zum Text", () -> run(() -> window.tabPane().getSelectionModel().select(0)));
        timed("Sortieren", () -> menu("sort"));
        timed("rückgängig", () -> menu("undo"));
        run(() -> area().selectAll());
        timed("alles löschen", () -> menu("delete"));
        timed("rückgängig", () -> menu("undo"));
        picture("21-gross");
        Runtime.getRuntime().gc();
        System.out.println("ZEIT Speicher " + (Runtime.getRuntime().totalMemory()
                - Runtime.getRuntime().freeMemory()) / 1_000_000 + " MB");
    }

    @Test
    public void dialogsLookAsTheWindowDoes() {
        run(() -> {
            var alert = new javafx.scene.control.Alert(javafx.scene.control.Alert.AlertType.INFORMATION);
            window.dress(alert);
            var pane = alert.getDialogPane();
            assertTrue(pane.getStyleClass().contains("window"));
            assertEquals(window.stage.getScene().getStylesheets(), pane.getStylesheets());
            boolean dark = window.stage.getScene().getRoot().getPseudoClassStates().stream()
                    .anyMatch(one -> one.getPseudoClassName().equals("dark"));
            assertEquals(dark, pane.getPseudoClassStates().stream()
                    .anyMatch(one -> one.getPseudoClassName().equals("dark")));
        });
    }
}
