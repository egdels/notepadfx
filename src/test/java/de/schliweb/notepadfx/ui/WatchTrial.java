package de.schliweb.notepadfx.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import org.junit.Test;

/** A file being written by others, followed as tail -f does. */
public class WatchTrial extends Trial {

    /** What is left of a test must not go on looking at files. */
    @org.junit.After
    public void stopWatching() {
        run(() -> window.loadedTabs().forEach(tab -> window.watch(tab, false)));
    }

    private static void add(Path file, String text) throws Exception {
        Files.writeString(file, text, StandardOpenOption.APPEND);
    }

    private boolean watching() {
        return get(() -> window.current().watching != null);
    }

    /**
     * Until the first look at the file: what changes before is read anew as a whole, with its
     * encoding found anew.
     */
    private void looked() {
        until("looked at", () -> window.current().watching.next >= 0);
    }

    private int caretLine() {
        return get(() -> area().selected().line());
    }

    @Test
    public void newLinesComeAndTheTextFollows() throws Exception {
        Path file = file("app.log", "eins\nzwei".getBytes(StandardCharsets.UTF_8));
        open(file);
        menu("watch");
        assertTrue(watching());
        assertEquals(Texts.text("watch.on", "app.log"), message());
        assertFalse(get(() -> area().isEditable()));
        until("at the end", () -> area().selected().line() == 1);
        add(file, "-ende\ndrei\n");
        until("grown", () -> text().equals("eins\nzwei-ende\ndrei\n"));
        assertTrue(get(() -> document().isSaved()));
        assertFalse(get(() -> document().canUndo()));
        assertEquals("the caret follows", 3, caretLine());
        type("x");
        assertEquals("eins\nzwei-ende\ndrei\n", text());
        menu("save");
        assertEquals(Texts.text("watch.readOnly"), message());
        picture("watching");

        run(() -> area().select(Document.at(0, 0)));
        add(file, "vier\n");
        until("grown again", () -> text().endsWith("vier\n"));
        assertEquals("who reads further up stays there", 0, caretLine());

        menu("watch");
        assertFalse(watching());
        assertTrue(get(() -> area().isEditable()));
        assertEquals(Texts.text("watch.off", "app.log"), message());
        type("x");
        assertEquals("xeins", get(() -> document().line(0)));
    }

    @Test
    public void anEmptiedFileIsReadAnew() throws Exception {
        Path file = file("b.log", "lang\nund alt\n".getBytes(StandardCharsets.UTF_8));
        open(file);
        menu("watch");
        Files.writeString(file, "neu\n");
        until("read anew", () -> text().equals("neu\n"));
        assertEquals(Texts.text("watch.anew", "b.log"), message());
        add(file, "mehr\n");
        until("grown", () -> text().equals("neu\nmehr\n"));
        Files.delete(file);
        until("gone", () -> message().equals(Texts.text("watch.gone", "b.log")));
        assertEquals("neu\nmehr\n", text());
        Files.writeString(file, "wieder da\n");
        until("back", () -> text().equals("wieder da\n"));
        assertTrue(watching());
    }

    @Test
    public void aLineCutAfterItsReturn() throws Exception {
        Path file = file("c.log", "a\r\nb\r".getBytes(StandardCharsets.UTF_8));
        open(file);
        menu("watch");
        add(file, "\nc\r\n");
        until("grown", () -> text().equals("a\nb\nc\n"));
        assertEquals("CRLF", get(() -> document().eol.name()));
        assertFalse(get(() -> document().mixed));
    }

    @Test
    public void onlyWhatIsOnTheDisk() throws Exception {
        Path file = file("d.log", "alt".getBytes(StandardCharsets.UTF_8));
        open(file);
        type("x");
        menu("watch");
        assertFalse(watching());
        assertEquals(Texts.text("watch.unsaved"), message());
        menu("new");
        menu("watch");
        assertFalse(watching());
    }

    @Test
    public void aWatchedTabCanBeClosed() throws Exception {
        Path file = file("e.log", "x\n".getBytes(StandardCharsets.UTF_8));
        open(file);
        menu("watch");
        EditorTab tab = get(() -> window.current());
        menu("close");
        assertFalse(get(() -> window.tabPane().getTabs().contains(tab)));
        assertNull(tab.watching);
    }

    @Test
    public void aBigLogStaysQuick() throws Exception {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 300_000; i++) {
            text.append("2000-01-01 10:00:00 INFO line ").append(i).append('\n');
        }
        Path file = file("big.log", text.toString().getBytes(StandardCharsets.UTF_8));
        open(file);
        menu("watch");
        long slowest = 0;
        for (int round = 0; round < 5; round++) {
            String line = "neu " + round + "\n";
            long start = System.nanoTime();
            add(file, line);
            int expected = 300_001 + round + 1;
            until("grown", () -> document().size() == expected);
            slowest = Math.max(slowest, System.nanoTime() - start);
        }
        assertNotNull(get(() -> window.current().watching));
        assertTrue("slowest " + slowest / 1_000_000 + " ms", slowest / 1e9 < limit(1.5));
        assertEquals("neu 4", get(() -> document().line(document().size() - 2)));
        picture("watchingBig");
        assertTrue("the end is in sight", inSight(Texts.number(300_006L)));
    }

    @Test
    public void aWatchedTextIsNotConverted() throws Exception {
        Path file = file("c.log", "alt\n".getBytes(StandardCharsets.UTF_8));
        open(file);
        menu("watch");
        EditorTab tab = get(() -> window.current());
        call("convert", tab, de.schliweb.notepadfx.core.Encoding.UTF16LE, de.schliweb.notepadfx.core.Eol.CRLF);
        assertEquals(Texts.text("watch.readOnly"), message());
        assertEquals(de.schliweb.notepadfx.core.Encoding.UTF8, get(() -> document().encoding));
        looked();
        add(file, "hallo\n");
        until("grown", () -> text().equals("alt\nhallo\n"));
        assertTrue(get(() -> document().isSaved()));
    }

    @Test
    public void bytesAWatchedFileCannotHaveAreNoticedAlsoInItsLastLine() throws Exception {
        Path file = file("d.log", "a\n".getBytes(StandardCharsets.UTF_8));
        open(file);
        menu("watch");
        looked();
        Files.write(file, new byte[] {'b', (byte) 0xFF}, StandardOpenOption.APPEND);
        // Both bytes, which Windows may let be read one by one.
        until("grown", () -> text().equals("a\nb\uFFFD"));
        assertFalse(get(() -> document().exact));
    }
}
