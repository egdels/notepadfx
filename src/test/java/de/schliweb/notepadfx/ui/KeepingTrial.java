package de.schliweb.notepadfx.ui;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import de.schliweb.notepadfx.core.Encoding;
import de.schliweb.notepadfx.core.Eol;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import org.junit.Test;

/** No text may get lost, whatever goes wrong. */
public class KeepingTrial extends Trial {

    private List<String> copies() throws Exception {
        Path unsaved = folder.resolve("unsaved");
        if (!Files.isDirectory(unsaved)) {
            return List.of();
        }
        try (var files = Files.list(unsaved)) {
            List<String> all = new java.util.ArrayList<>();
            for (Path file : files.toList()) {
                all.add(Files.readString(file));
            }
            return all;
        }
    }

    private void rights(Path file, String rights) throws Exception {
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString(rights));
    }

    private static void later(Path file, String text) throws Exception {
        Files.writeString(file, text);
        Files.setLastModifiedTime(
                file, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 5000));
    }

    @Test
    public void failedKeepLeavesTheOldCopy() throws Exception {
        type("first");
        keep();
        assertEquals(List.of("first"), copies());
        type(" second");
        // A folder in the way of the list: whoever the test runs as, this cannot be written.
        Path unsaved = folder.resolve("unsaved");
        Path aside = folder.resolve("aside");
        Files.move(unsaved, aside);
        Files.writeString(unsaved, "in the way");
        keep();
        assertTrue(get(() -> shownFailure()));
        Files.delete(unsaved);
        Files.move(aside, unsaved);
        assertEquals(List.of("first"), copies());
        keep();
        assertFalse(get(() -> shownFailure()));
        assertEquals(List.of("first second"), copies());
        restart();
        assertEquals("first second", text());
    }

    private boolean shownFailure() {
        var label = (javafx.scene.control.Label) window.stage.getScene().getRoot().lookup(".failure");
        return !label.getText().isEmpty();
    }

    @Test
    public void quittingAsksIfNothingCouldBeKept() throws Exception {
        type("wichtig");
        Files.writeString(folder.resolve("unsaved"), "in the way");
        boolean[] left = {false};
        run(() -> window.exit = () -> left[0] = true);
        answer(null);
        run(() -> window.quit());
        until("asked", () -> !asked.isEmpty());
        assertEquals(List.of(Texts.text("quit.notKept")), List.copyOf(asked));
        assertFalse(left[0]);
        assertFalse(get(() -> window.stage.getScene().getRoot().isDisabled()));
        type("er Text"); // one can go on
        assertEquals("wichtiger Text", text());
        answer("quit.anyway");
        run(() -> window.quit());
        until("left", () -> left[0]);
    }

    @Test
    public void quittingKeepsEverything() throws Exception {
        type("wichtig");
        boolean[] left = {false};
        run(() -> window.exit = () -> left[0] = true);
        run(() -> window.quit());
        until("left", () -> left[0]);
        assertEquals(List.of("wichtig"), copies());
    }

    @Test
    public void typedWhileSavingForClosing() throws Exception {
        Path file = file("a.txt", "a".getBytes());
        open(file);
        type("x");
        answer("close.save");
        var go = hold();
        call("closeCurrent");
        type("y");
        go.countDown();
        idle();
        idle();
        assertEquals(2, asked.size()); // again, because of the y
        assertEquals("xya", Files.readString(file));
        assertFalse(get(() -> file.equals(window.current().file())));
    }

    @Test
    public void rememberedEncodingOnlyForTheSameFile() throws Exception {
        Path file = file("a.txt", "nur ascii".getBytes());
        open(file);
        assertEquals(Encoding.UTF8, document().encoding);
        keep();
        Files.write(file, "Grüße und Äpfel".getBytes("windows-1252"));
        restart();
        assertEquals("Grüße und Äpfel", text());
        assertEquals("Windows-1252", document().encoding.label());
    }

    @Test
    public void fileThatCameBackIsNotOverwritten() throws Exception {
        Path file = file("b.txt", "alt".getBytes());
        open(file);
        Files.delete(file);
        call("lookForChanges");
        idleAfterLooking();
        assertEquals(Texts.text("outside.gone", "b.txt"), message());
        assertFalse(get(() -> document().isSaved()));
        later(file, "von anderen");
        answer("reload.yes");
        call("lookForChanges");
        idleAfterLooking();
        assertEquals(1, asked.size());
        assertEquals("von anderen", text());
        assertEquals(Texts.text("outside.reloaded", "b.txt"), message());
    }

    /** The files are looked at in the background, which the window does not call being busy. */
    private void idleAfterLooking() throws Exception {
        for (int i = 0; i < 8; i++) {
            Thread.sleep(50);
            idle();
        }
    }

    @Test
    public void failedReloadIsNotUpToDate() throws Exception {
        assumePosix(); // a file only some may read
        Path file = file("c.txt", "alt".getBytes());
        open(file);
        later(file, "neu von anderen");
        rights(file, "-wx------");
        answer(null);
        call("lookForChanges");
        idleAfterLooking();
        assertEquals("alt", text());
        assertFalse(get(() -> document().isSaved()));
        rights(file, "rw-------");
        answer(null);
        menu("save");
        assertEquals(List.of(Texts.text("save.changedOutside", "c.txt")), List.copyOf(asked));
        assertEquals("neu von anderen", Files.readString(file));
    }

    @Test
    public void reloadedIsSaid() throws Exception {
        Path file = file("c.txt", "alt".getBytes());
        open(file);
        later(file, "neu");
        call("lookForChanges");
        idleAfterLooking();
        assertEquals("neu", text());
        assertEquals(Texts.text("outside.reloaded", "c.txt"), message());
        assertTrue(get(() -> document().isSaved()));
    }

    @Test
    public void savingWaitsForReloading() throws Exception {
        Path file = file("d.txt", "alt".getBytes());
        open(file);
        later(file, "neu von anderen");
        var go = hold();
        call("changedOutside", get(() -> window.current()), Disk.Stamp.of(file));
        assertFalse(get(() -> area().isEditable()));
        call("saveCurrent");
        assertEquals(Texts.text("busy"), message());
        go.countDown();
        idle();
        assertEquals("neu von anderen", Files.readString(file));
        assertEquals("neu von anderen", text());
    }

    @Test
    public void unreadableEntryKeepsItsText() throws Exception {
        type("ein Gedanke");
        keep();
        Path list = folder.resolve("session.properties");
        Files.writeString(
                list,
                Files.readString(list)
                        .replaceAll("(?m)^(.*\\.(language|encoding|eol|caret))=.*$", "$1=QUATSCH"));
        restart();
        assertEquals("ein Gedanke", text());
        keep();
        assertEquals(List.of("ein Gedanke"), copies());
    }

    @Test
    public void keptWhileTypingGoesOn() throws Exception {
        for (int i = 0; i < 12 && copies().isEmpty(); i++) {
            type("wort ");
            Thread.sleep(500);
        }
        assertFalse(copies().isEmpty());
    }

    @Test
    public void inexactTextIsAskedForAlsoAfterRestart() throws Exception {
        byte[] bytes = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'a', (byte) 0xFC, '\r', '\n', 'b', '\n'};
        Path file = file("e.txt", bytes);
        open(file);
        assertFalse(document().exact);
        assertTrue(document().mixed);
        type("x");
        keep();
        restart();
        assertFalse(document().exact);
        assertTrue(document().mixed);
        picture("30-ungenau");
        answer(null);
        menu("save");
        assertEquals(1, asked.size());
        assertArrayEquals(bytes, Files.readAllBytes(file));
        answer("save.inexactYes");
        menu("save");
        assertEquals(1, asked.size());
        assertTrue(document().exact);
        assertFalse(document().mixed);
    }

    @Test
    public void mixedLineEndsAreSaidWhenSaving() throws Exception {
        open(file("m.txt", "a\r\nb\r\nc\n".getBytes()));
        type("x");
        menu("save");
        assertEquals(Texts.text("saved", "m.txt") + ". " + Texts.text("saved.mixed", Eol.CRLF), message());
    }

    @Test
    public void convertedWhileSaving() throws Exception {
        Path file = file("f.txt", "abc".getBytes());
        open(file);
        type("x");
        var go = hold();
        call("saveCurrent");
        run(() -> document().setFormat(Encoding.UTF16LE, Eol.CRLF));
        go.countDown();
        idle();
        assertFalse(get(() -> document().isSaved()));
        assertEquals("xabc", Files.readString(file));
        menu("save");
        assertTrue(get(() -> document().isSaved()));
        assertEquals("﻿xabc", Files.readString(file, Charset.forName("UTF-16LE")));
    }

    @Test
    public void copiesAreForOneselfOnly() throws Exception {
        assumePosix();
        type("geheim");
        keep();
        try (var files = Files.list(folder.resolve("unsaved"))) {
            Path copy = files.findFirst().orElseThrow();
            assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(copy)));
        }
        assertEquals(
                "rwx------",
                PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.resolve("unsaved"))));
        assertEquals(
                "rw-------",
                PosixFilePermissions.toString(
                        Files.getPosixFilePermissions(folder.resolve("session.properties"))));
    }

    @Test
    public void twiceAtOnceIsOneTab() throws Exception {
        Path file = file("g.txt", "abc".getBytes());
        run(() -> {
            window.open(List.of(file));
            window.open(List.of(file));
        });
        idle();
        assertEquals(1, get(() -> window.loadedTabs().stream()
                .filter(t -> file.equals(t.file())).count()).intValue());
        // The same by another name.
        Path link = symlink(file.resolveSibling("link.txt"), file);
        int before = tabs();
        open(link);
        assertEquals(before, tabs());
    }

    @Test
    public void brokenReadingOfATabIsNoLoss() throws Exception {
        Path file = file("h.txt", "abc".getBytes());
        open(file);
        type("x");
        keep();
        Files.delete(file);
        restart();
        assertEquals("xabc", text());
        assertNull(get(() -> window.current().waiting));
    }

    @Test
    public void savingAsAFileOpenInAnotherTabClosesThatTabFirst() throws Exception {
        Path a = file("a.txt", "eins\n".getBytes());
        Path b = file("b.txt", "zwei\n".getBytes());
        open(a);
        open(b);
        int before = tabs();
        EditorTab second = get(() -> window.current());
        String[] offered = new String[1];
        // Another way to the same file counts too.
        Path same = a.getParent().resolve(".").resolve("a.txt");
        window.savesTo = chooser -> {
            offered[0] = chooser.getInitialFileName();
            return same.toFile();
        };
        answer(null); // no
        menu("saveAs");
        assertEquals("b.txt", offered[0]);
        assertEquals(before, tabs());
        assertEquals("eins\n", Files.readString(a));
        answer("save.closeOther");
        menu("saveAs");
        assertEquals(1, asked.size());
        assertEquals(before - 1, tabs());
        assertTrue(get(() -> window.current() == second));
        assertEquals("zwei\n", Files.readString(a));
        assertEquals(a.toRealPath(), Disk.real(get(second::file)));
        // With unsaved changes there, closing it asks; cancelling that keeps both.
        Files.writeString(b, "drei\n");
        open(b);
        type("neu ");
        asked.clear();
        window.answers = (words, buttons) -> {
            asked.add(words);
            for (var button : buttons) {
                if (Texts.text("save.closeOther").equals(button.getText())) {
                    return button;
                }
            }
            return javafx.scene.control.ButtonType.CANCEL;
        };
        tab(tabs() - 2);
        assertTrue(get(() -> window.current() == second));
        window.savesTo = chooser -> b.toFile();
        menu("saveAs");
        assertEquals(2, asked.size());
        assertEquals(before, tabs());
        assertEquals("drei\n", Files.readString(b));
        // Cancelling the system's dialog does nothing at all.
        window.savesTo = chooser -> null;
        asked.clear();
        menu("saveAs");
        assertTrue(asked.isEmpty());
        assertEquals(before, tabs());
    }

    @Test
    public void anEncodingChosenHoldsWhenTheFileIsReadAnew() throws Exception {
        Path file = file("e.txt", "é".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        open(file);
        assertEquals("é", text());
        call("reload", get(() -> window.current()), de.schliweb.notepadfx.core.Encoding.LATIN1, true);
        idle();
        assertEquals("Ã©", text());
        later(file, "neu é");
        call("lookForChanges");
        idleAfterLooking();
        assertEquals("neu Ã©", text());
        // Also after the next start, when others have written to it meanwhile.
        keep();
        Files.writeString(file, "wieder é");
        Files.setLastModifiedTime(
                file, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() + 9000));
        restart();
        until("read", () -> document() != null && text().startsWith("wieder"));
        assertEquals("wieder Ã©", text());
        assertEquals(de.schliweb.notepadfx.core.Encoding.LATIN1, get(() -> document().encoding));
    }

    @Test
    public void savingAsUnderItsOwnNameAsksAsSavingDoes() throws Exception {
        Path file = file("f.txt", "alt".getBytes());
        open(file);
        later(file, "neu von anderen");
        type("x");
        // Spelt otherwise, as a Mac takes it too; on other systems the same name.
        Path name = Files.exists(file.resolveSibling("F.TXT")) ? file.resolveSibling("F.TXT") : file;
        window.savesTo = chooser -> name.toFile();
        asked.clear();
        answer(null);
        menu("saveAs");
        assertEquals(List.of(Texts.text("save.changedOutside", "f.txt")), List.copyOf(asked));
        assertEquals("neu von anderen", Files.readString(file));
        // A file read with bytes its encoding does not have is not written over without a word.
        Path inexact = file("g.txt", new byte[] {'a', (byte) 0xFF});
        open(inexact);
        call("reload", get(() -> window.current()), de.schliweb.notepadfx.core.Encoding.UTF8, true);
        idle();
        assertFalse(get(() -> document().exact));
        Path other = Files.exists(inexact.resolveSibling("G.TXT")) ? inexact.resolveSibling("G.TXT") : inexact;
        window.savesTo = chooser -> other.toFile();
        asked.clear();
        answer(null);
        menu("saveAs");
        assertEquals(1, asked.size());
        assertArrayEquals(new byte[] {'a', (byte) 0xFF}, Files.readAllBytes(inexact));
    }

    @Test
    public void whenTheOnlyFileIsGoneThereIsAnEmptyText() throws Exception {
        Path file = file("h.txt", "da".getBytes());
        open(file);
        run(() -> window.tabPane().getTabs().removeIf(t -> t != window.current()));
        keep();
        Files.delete(file);
        restart(true);
        until("a tab", () -> window.tabPane().getTabs().size() == 1 && document() != null);
        assertEquals(1, asked.size());
        assertNull(get(() -> document().file));
        assertEquals("", text());
    }
}
