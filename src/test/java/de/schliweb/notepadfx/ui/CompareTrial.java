package de.schliweb.notepadfx.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import de.schliweb.notepadfx.core.Encoding;
import java.lang.ref.WeakReference;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javafx.scene.Node;
import javafx.scene.control.Label;
import jfx.incubator.scene.control.richtext.CodeArea;
import jfx.incubator.scene.control.richtext.TextPos;
import org.junit.Test;

/** Two texts side by side, and what is kept in memory of closed ones. */
public class CompareTrial extends Trial {

    private Path leftFile;
    private Path rightFile;

    /** Left the first text, right the second. */
    private CompareTab compare(String left, String right) throws Exception {
        leftFile = file("links.txt", left.getBytes("UTF-8"));
        rightFile = file("rechts.txt", right.getBytes("UTF-8"));
        open(rightFile);
        open(leftFile);
        menu("compareTabs");
        run(() -> {});
        draw();
        return compared();
    }

    private CompareTab compared() {
        return (CompareTab) get(() -> window.tabPane().getSelectionModel().getSelectedItem());
    }

    private static String numbered(int size, int... changed) {
        StringBuilder out = new StringBuilder();
        for (int i = 1; i <= size; i++) {
            int line = i;
            out.append(java.util.Arrays.stream(changed).anyMatch(c -> c == line) ? "anders " : "Zeile ")
                    .append(i).append('\n');
        }
        return out.toString();
    }

    private String count() {
        return get(() -> ((Label) field(compared(), "count")).getText());
    }

    private boolean inSight(int line) {
        draw();
        String number = Texts.number(line);
        return get(() -> compared().getContent().lookupAll(".line-number-text").stream()
                .anyMatch(n -> ((javafx.scene.text.Text) n).getText().equals(number)));
    }

    private List<CodeArea> sides() {
        List<CodeArea> all = new ArrayList<>();
        run(() -> {
            for (Node node : compared().getContent().lookupAll(".code-area")) {
                all.add((CodeArea) node);
            }
        });
        return all;
    }

    @Test
    public void takingOverOnlyWhatIsSeen() throws Exception {
        compare(numbered(5000, 11, 13, 4001), numbered(5000));
        click("compare.toRight");
        click("compare.toRight");
        run(() -> {});
        assertEquals(Texts.text("compare.number", 1, 1), count());
        assertTrue(inSight(4001));
        picture("40-weiter");
        // Away from it: the next click brings it back, and only the one after changes something.
        run(() -> {
            for (CodeArea side : sides()) {
                side.select(TextPos.ofLeading(0, 0));
            }
        });
        draw();
        assertFalse(inSight(4001));
        click("compare.toRight");
        assertEquals(Texts.text("compare.number", 1, 1), count());
        run(() -> {});
        assertTrue(inSight(4001));
        click("compare.toRight");
        assertEquals(Texts.text("compare.same"), count());
    }

    @Test
    public void clickedDifferenceIsTheOne() throws Exception {
        compare(numbered(300, 2, 201), numbered(300));
        run(() -> sides().get(0).select(TextPos.ofLeading(200, 3)));
        assertEquals(Texts.text("compare.number", 2, 2), count());
        click("compare.toRight");
        assertEquals(numbered(300, 201), get(() -> window.tabOf(compared().changed()).document().snapshot().text()));
    }

    @Test
    public void savingAndUndoing() throws Exception {
        compare("a\nb\n", "a\nc\n");
        click("compare.toRight");
        picture("41-ungesichert");
        menu("save");
        assertEquals("a\nb\n", Files.readString(rightFile));
        menu("undo");
        assertEquals(Texts.text("compare.number", 1, 1), count());
        menu("redo");
        assertEquals(Texts.text("compare.same"), count());
        assertNull(get(() -> compared().changed()));
        menu("save");
        assertEquals(Texts.text("compare.nothingToSave"), message());
        menu("find");
        assertFalse(get(() -> window.find().isVisible()));
        assertEquals(Texts.text("compare.noFind"), message());
        menu("sort");
        assertEquals(Texts.text("compare.notHere"), message());
    }

    @Test
    public void insertedLineBeforeAChangedOne() throws Exception {
        CompareTab tab = compare("x\nint a = 1;\ny", "x\n// neu\nint a = 2;\ny");
        picture("42-eingefuegt");
        assertEquals("x\nint a = 1;\ny", get(() -> tab.textOf(true, TextPos.ZERO, TextPos.ofLeading(3, 1))));
        assertEquals("", get(() -> sides().get(0).getModel().getPlainText(1)));
        assertEquals("int a = 1;", get(() -> sides().get(0).getModel().getPlainText(2)));
        assertEquals("int a = 2;", get(() -> sides().get(1).getModel().getPlainText(2)));
    }

    @Test
    public void veryLongLine() throws Exception {
        String line = "{\"a\":[" + "1234567890,".repeat(500_000) + "]}";
        long start = System.nanoTime();
        compare(line + "\nx", line + "\ny");
        double seconds = (System.nanoTime() - start) / 1e9;
        assertTrue("" + seconds, seconds < limit(6));
        picture("43-lang");
    }

    @Test
    public void savedStateInItsEncoding() throws Exception {
        Path file = file("pl.txt", "Zażółć gęślą jaźń\nx".getBytes("windows-1250"));
        open(file);
        call("reload", get(() -> window.current()), new Encoding(Charset.forName("windows-1250"), false), false);
        idle();
        assertEquals("Zażółć gęślą jaźń\nx", text());
        menu("compareSaved");
        assertEquals(Texts.text("compare.same"), count());
    }

    @Test
    public void sidewaysByTheSame() {
        // 1000 wide with 200 in sight, and 4000 wide with 200 in sight: 400 of 800, 400 of 3800.
        assertEquals(400 / 3800., CompareTab.sideways(0.5, 0.2, 0.05), 1e-9);
        assertEquals(1, CompareTab.sideways(0.5, 0.05, 0.2), 0);
        assertEquals(0, CompareTab.sideways(0.5, 0.2, 1), 0);
    }

    @Test
    public void lastTabClosedLeavesANewOne() throws Exception {
        compare("a", "b");
        for (int i = 0; i < 6 && tabs() > 1; i++) {
            tab(0);
            if (get(() -> window.tabPane().getSelectionModel().getSelectedItem()) instanceof CompareTab) {
                tab(1);
            }
            menu("close");
        }
        assertTrue(get(() -> window.tabPane().getSelectionModel().getSelectedItem()) instanceof CompareTab);
        menu("close");
        assertEquals(1, tabs());
        assertEquals("", text());
    }

    @Test
    public void closedTextsAreLetGo() throws Exception {
        List<WeakReference<Object>> texts = new ArrayList<>();
        String much = "viel Text\n".repeat(100_000);
        for (int i = 0; i < 4; i++) {
            open(file("t" + i + ".txt", much.getBytes()));
            type("x");
            menu("undo");
            texts.add(new WeakReference<>(get(() -> document().store())));
            texts.add(new WeakReference<>(get(() -> document().snapshot())));
            if (i == 1) {
                menu("compareSaved");
                draw();
                texts.add(new WeakReference<>(get(() -> field(compared(), "leftText"))));
                menu("close");
                assertFalse(get(() -> window.tabPane().getSelectionModel().getSelectedItem()) instanceof CompareTab);
            }
            run(() -> window.tabPane().getSelectionModel().select(window.tabPane().getTabs().size() - 1));
            menu("close");
        }
        keep();
        long left = 0;
        for (int i = 0; i < 20; i++) {
            System.gc();
            Thread.sleep(50);
            run(() -> {});
            left = texts.stream().filter(one -> one.get() != null).count();
            if (left == 0) {
                break;
            }
        }
        assertEquals(0, left);
    }

    @Test
    public void aWatchedSideTakesNothingOver() throws Exception {
        rightFile = file("rechts.txt", "a\nb\n".getBytes("UTF-8"));
        leftFile = file("links.txt", "a\nX\n".getBytes("UTF-8"));
        open(rightFile);
        menu("watch");
        EditorTab watched = get(() -> window.current());
        open(leftFile);
        menu("compareTabs");
        run(() -> {});
        draw();
        click("compare.toRight");
        click("compare.toRight");
        run(() -> {});
        assertEquals(Texts.text("watch.readOnly"), message());
        assertEquals("a\nb\n", get(() -> watched.document().snapshot().text()));
        assertTrue(get(() -> watched.document().isSaved()));
        run(() -> window.watch(watched, false));
    }
}
