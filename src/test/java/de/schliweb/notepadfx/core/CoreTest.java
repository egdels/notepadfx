package de.schliweb.notepadfx.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.junit.Test;

public class CoreTest {

    private static String lines(LineOps.Operation operation, String text) {
        Snapshot all = Snapshot.of(text);
        long[] out = operation.apply(all, 0, all.size(), new Cancel());
        return out.length == 0 ? "" : new Snapshot(all.store(), out).text();
    }

    @Test
    public void lineOperations() {
        assertEquals("B\na\nb\nä", lines(LineOps.SORT, "b\nä\na\nB"));
        assertEquals("ä\nb\na\nB", lines(LineOps.SORT_DOWN, "b\nä\na\nB"));
        java.util.Locale.setDefault(java.util.Locale.GERMANY);
        assertEquals("a\nÄ\nb\nB\nz", lines(LineOps.SORT_WORDS, "z\nB\nÄ\nb\na"));
        assertEquals("x\na -3\na 2\nb 10", lines(LineOps.SORT_NUMBERS, "b 10\nx\na 2\na -3"));
        assertEquals(".25\n.5\n2\n1e3\n1.5E4", lines(LineOps.SORT_NUMBERS, "1e3\n.5\n1.5E4\n2\n.25"));
        assertEquals("-.5\n.500\n3em", lines(LineOps.SORT_NUMBERS, "3em\n.500\n-.5"));
        assertEquals("c\nb\na", lines(LineOps.REVERSE, "a\nb\nc"));
        assertEquals("a\nb", lines(LineOps.UNIQUE, "a\nb\na\nb\na"));
        assertEquals("a\nb\na", lines(LineOps.UNIQUE_NEIGHBOURS, "a\na\nb\na"));
        assertEquals("a\nb", lines(LineOps.REMOVE_EMPTY, "a\n\n \t\nb"));
        assertEquals(" a\nb", lines(LineOps.TRIM_END, " a \t\nb"));
        assertEquals("a\nb c", lines(LineOps.TRIM, " a \t\n\tb c"));
        assertEquals("a b c", lines(LineOps.JOIN, "a\n  b\n\nc "));
        assertEquals("a   b", LineOps.tabsToSpaces("a\tb", 4));
        assertEquals("\t\t b", LineOps.spacesToTabs("         b", 4));
    }

    @Test
    public void sortingMany() {
        Random random = new Random(1);
        List<String> words = new ArrayList<>();
        for (int i = 0; i < 50_000; i++) {
            words.add(Integer.toString(random.nextInt(30_000), 36));
        }
        String sorted = lines(LineOps.SORT, String.join("\n", words));
        words.sort(null);
        assertEquals(String.join("\n", words), sorted);
    }

    @Test
    public void editingLines() {
        Random random = new Random(2);
        List<String> wanted = new ArrayList<>(List.of("a", "b", "c"));
        Lines lines = new Lines(Snapshot.of("a\nb\nc"));
        for (int i = 0; i < 30_000; i++) {
            int at = random.nextInt(wanted.size());
            switch (random.nextInt(5)) {
                case 0, 1 -> {
                    wanted.add(at, "i" + i);
                    lines.insert(at, "i" + i);
                }
                case 2 -> {
                    wanted.set(at, "s" + i);
                    lines.set(at, "s" + i);
                }
                case 3 -> {
                    int to = Math.min(wanted.size(), at + random.nextInt(4));
                    if (to - at < wanted.size()) {
                        wanted.subList(at, to).clear();
                        lines.remove(at, to);
                    }
                }
                default -> {
                    if (i % 50 == 0) {
                        assertEquals(String.join("\n", wanted), lines.snapshot().text());
                    }
                }
            }
            assertEquals(wanted.size(), lines.size());
        }
        assertEquals(String.join("\n", wanted), lines.snapshot().text());
    }

    private static String json(String text, String indent) {
        Snapshot all = Snapshot.of(text);
        return new Snapshot(all.store(), Json.format(all, 0, all.size(), indent, new Cancel())).text();
    }

    @Test
    public void json() {
        assertEquals(
                "{\n  \"a\": [\n    1.50,\n    -2e+3,\n    true\n  ],\n  \"ü\\n\": {},\n  \"a\": []\n}",
                json("{\"a\":[1.50,-2e+3 ,true],\n\"ü\\n\":{ } , \"a\":[\n]}", "  "));
        assertEquals("{\"a\":[1,{\"b\":null}]}", json("{ \"a\" : [ 1,\n {\"b\": null} ] }", null));
        assertEquals("{\"a\":1}\n{\"b\":2}", json("{\"a\": 1}\n\n{\"b\": 2}", null));
        assertEquals("1\n2", json("1 2", "  "));
        for (String wrong : List.of("", " ", "{", "[1,]", "{\"a\" 1}", "{a:1}", "[01]", "[1.]",
                "[\"a]", "nul", "[1 2]", "[}", "\"\\x\"", "[1,", "{\"a\":}")) {
            assertThrows(wrong, FormatException.class, () -> json(wrong, " "));
        }
        var place = assertThrows(FormatException.class, () -> json("[1,\n \"ä\", falsch]", " "));
        assertEquals(1, place.line);
        assertEquals(6, place.column);
        assertEquals("falsch", place.what);
        assertEquals("[".repeat(50_000) + "]".repeat(50_000),
                json("[".repeat(50_000) + "]".repeat(50_000), null));
    }

    private static String xml(String text, String indent) {
        Snapshot all = Snapshot.of(text);
        return new Snapshot(all.store(), Xml.format(all, 0, all.size(), indent, false, new Cancel())).text();
    }

    @Test
    public void xml() {
        assertEquals(
                "<?xml version=\"1.0\"?>\n<a x=\"1>2\">\n  <b>text</b>\n  <c/>\n  <d></d>\n  <!-- x -->\n</a>",
                xml("<?xml version=\"1.0\"?><a x=\"1>2\"><b>text</b>\n\n<c/><d></d><!-- x --></a>", "  "));
        String mixed = "<p>Das ist <b>fett</b> und\n <i>schräg</i></p>";
        assertEquals("<x>\n  " + mixed + "\n</x>", xml("<x>" + mixed + "</x>", "  "));
        assertEquals("<a><b> </b><c>x</c></a>", xml("<a>\n  <b> </b>\n  <c>x</c>\n</a>\n", null));
        String kept = "<a xml:space=\"preserve\"> <b/> <c> <d/> </c></a>";
        assertEquals(kept, xml(kept, "  "));
        assertEquals("<a><![CDATA[ <b> ]]></a>", xml("<a><![CDATA[ <b> ]]></a>", "  "));
        String type = "<!DOCTYPE a [<!ENTITY b \"c>d\"><!-- > -->]>";
        assertEquals(type + "\n<a/>", xml(type + "<a/>", "  "));
        for (String wrong : List.of("", "x", "<a>", "<a></b>", "</a>", "<a", "<a><!-- </a>", "<a/>x", "<a b=\"></a>")) {
            assertThrows(wrong, FormatException.class, () -> xml(wrong, " "));
        }
        // Doing it twice changes nothing more.
        String once = xml("<a><b><c>1</c><c> 2 </c></b>\n<!--\n x\n--></a>", "\t");
        assertEquals(once, xml(once, "\t"));
    }

    private static String diff(String left, String right) {
        return Diff.of(Snapshot.of(left), Snapshot.of(right), false, false, new Cancel()).stream()
                .map(c -> c.leftFrom() + "-" + c.leftTo() + ":" + c.rightFrom() + "-" + c.rightTo())
                .toList()
                .toString();
    }

    @Test
    public void comparing() {
        assertEquals("[]", diff("a\nb", "a\nb"));
        assertEquals("[1-2:1-2]", diff("a\nb\nc", "a\nx\nc"));
        assertEquals("[1-1:1-2]", diff("a\nc", "a\nb\nc"));
        assertEquals("[0-1:0-0, 3-3:2-3]", diff("x\na\nb", "a\nb\ny"));
        assertEquals("[2-2:2-4]", diff("{\n}\nb", "{\n}\n{\n}\nb"));
        Snapshot one = Snapshot.of("A  b \nc");
        Snapshot two = Snapshot.of("a b\nc");
        assertEquals(1, Diff.of(one, two, true, false, new Cancel()).size());
        assertEquals(0, Diff.of(one, two, true, true, new Cancel()).size());
        var words = Diff.inline("int a = 5;", "int b = 5;", false, false);
        assertEquals(List.of(new Diff.Span(4, 5)), words.left());
        assertEquals(List.of(new Diff.Span(4, 5)), words.right());
    }

    /** Whatever it finds, putting in the changes must make the left text the right one. */
    @Test
    public void comparingGivesTheOtherText() {
        Random random = new Random(4);
        for (int round = 0; round < 3000; round++) {
            int kinds = 1 + random.nextInt(8);
            int[] left = random.ints(random.nextInt(30), 0, kinds).toArray();
            int[] right = random.ints(random.nextInt(30), 0, kinds).toArray();
            int a = 0;
            int b = 0;
            for (var change : Diff.of(left, right, kinds, new Cancel())) {
                while (a < change.leftFrom()) {
                    assertEquals(left[a++], right[b++]);
                }
                assertEquals(b, change.rightFrom());
                a = change.leftTo();
                b = change.rightTo();
            }
            while (a < left.length || b < right.length) {
                assertEquals(left[a++], right[b++]);
            }
        }
    }

    @Test
    public void undoTakesBackWords() {
        History history = new History();
        history.saved();
        int column = 0;
        for (char c : "ein wort".toCharArray()) {
            history.add(new History.Typed(0, column++, "", String.valueOf(c)));
        }
        assertFalse(history.isSaved());
        assertEquals(new History.Typed(0, 4, "", "wort"), history.undo());
        assertEquals(new History.Typed(0, 0, "", "ein "), history.undo());
        assertTrue(history.isSaved());
        history.redo();
        assertEquals(new History.Typed(0, 4, "", "wort"), history.redo());
        history.saved();
        history.add(new History.Typed(0, 8, "", "x"));
        assertEquals("x", ((History.Typed) history.undo()).added());
        assertTrue(history.isSaved());
        history.add(new History.Typed(0, 7, "t", ""));
        history.add(new History.Typed(0, 6, "r", ""));
        assertEquals(new History.Typed(0, 6, "rt", ""), history.undo());
        assertFalse(history.canRedo() && history.redo() == null);
    }

    private static String sortedNumbers(String lines) {
        Snapshot all = Snapshot.of(lines);
        return new Snapshot(all.store(),
                LineOps.SORT_NUMBERS.apply(all, 0, all.size(), new Cancel())).text();
    }

    @Test
    public void numbersAsPeopleWriteThem() {
        java.util.Locale before = java.util.Locale.getDefault();
        try {
            for (var one : List.of(java.util.Locale.GERMANY, java.util.Locale.US)) {
                java.util.Locale.setDefault(one);
                assertEquals("-0,75\n-0,5\n1,25\n1,5\n999,00\n1.234,56",
                        sortedNumbers("1,5\n1,25\n1.234,56\n999,00\n-0,5\n-0,75"));
                assertEquals("-0.75\n1.5\n999.00\n1,234.56\n1,234,567",
                        sortedNumbers("1.5\n1,234,567\n1,234.56\n999.00\n-0.75"));
                assertEquals("the others tell what 1.234 is", "1.234\n1.5\n2",
                        sortedNumbers("1.5\n2\n1.234"));
                assertEquals("1,5\n2\n1.234", sortedNumbers("1,5\n1.234\n2"));
                assertEquals("x\nfile1\nfile2\nfile10", sortedNumbers("file10\nfile2\nx\nfile1"));
                assertEquals("a-2\na-3", sortedNumbers("a-3\na-2"));
                assertEquals("24.11.2026\n24.12.2026", sortedNumbers("24.12.2026\n24.11.2026"));
                assertEquals("1'234\n2'000'000", sortedNumbers("2'000'000\n1'234"));
            }
            assertEquals("2\n1,234", sortedNumbers("1,234\n2"));
            java.util.Locale.setDefault(java.util.Locale.GERMANY);
            assertEquals("1,234\n2\n1.234", sortedNumbers("2\n1.234\n1,234"));
        } finally {
            java.util.Locale.setDefault(before);
        }
    }

    private static String html(String text, String indent) {
        Snapshot all = Snapshot.of(text);
        return new Snapshot(all.store(),
                Xml.format(all, 0, all.size(), indent, true, new Cancel())).text();
    }

    @Test
    public void htmlLooksTheSameAfterwards() {
        String pre = "<pre><span>if x:</span>\n<span>    y</span></pre>";
        assertEquals("<div>\n  " + pre + "\n</div>", html("<div>" + pre + "</div>", "  "));
        assertEquals("<div>" + pre + "</div>", html("<div>" + pre + " </div>", null));
        String words = "<p><b>Hallo</b> <i>Welt</i></p>";
        assertEquals(words, html(words, null));
        assertEquals("<p><b>a</b><i>b</i></p>", html("<p><b>a</b><i>b</i></p>", "  "));
        assertEquals("<p>a<br>b</p>", html("<p>a<br>b</p>", "  "));
        String old = "<p><font>a</font> <tt>b</tt> <big>c</big> <strike>d</strike> <acronym>e</acronym></p>";
        assertEquals(old, html(old, null));
        assertEquals("<head>\n  <meta charset=\"utf-8\">\n  <title>x</title>\n</head>",
                html("<head><meta charset=\"utf-8\"><title>x</title></head>", "  "));
        String script = "<script>for(i=0;i<n;i++){ '</b>' }\n  x</script>";
        assertEquals("<body>\n  " + script + "\n</body>", html("<body>" + script + "</body>", "  "));
        assertEquals("<ul>\n  <li>a\n  <li>b\n</ul>", html("<ul><li>a<li>b</ul>", "  ").replaceAll(" +\n", "\n"));
        assertEquals("<DIV>\n  <P>a</p>\n</div>", html("<DIV><P>a</p></div>", "  "));
        assertEquals("<!DOCTYPE html>\n<html>\n  <body>\n    <p>1 < 2\n    <div>x</div>",
                html("<!DOCTYPE html>\n<html><body><p>1 < 2<div>x</div>", "  "));
        assertEquals("a <b>b</b> c", html("a <b>b</b> c", "  "));
        assertEquals(FormatException.Reason.WRONG_END,
                org.junit.Assert.assertThrows(FormatException.class, () -> html("<div><b>a</div>", "")).reason);
        // A quote within a value without quotes is a letter of it.
        assertEquals("<p><a title=it's>x</a> y</p>", html("<p><a title=it's>x</a> y</p>", null));
        assertEquals("<a title='it\"s'>x</a>", html("<a title = 'it\"s'>x</a>", null).replace(" = ", "="));
        assertEquals(FormatException.Reason.NUMBER,
                org.junit.Assert.assertThrows(FormatException.class, () -> json("[1-2]", "")).reason);
        assertEquals(FormatException.Reason.NUMBER,
                org.junit.Assert.assertThrows(FormatException.class, () -> json("1-2", "")).reason);
    }

    @Test
    public void xmlKeepsWhatIsNoWhiteSpaceThere() {
        for (String space : List.of("\u2003", "\u3000", "\u00a0")) {
            String text = "<p><b>a</b>" + space + "<i>b</i></p>";
            assertEquals(text, xml(text, "  "));
            assertEquals(text, xml(text, null));
        }
        assertEquals("<!DOCTYPE a [<?x it's ?>]>\n<a/>", xml("<!DOCTYPE a [<?x it's ?>]><a/>", "  "));
    }

    /** Where very much differs the comparison goes on, and what it finds is still right. */
    @Test
    public void manyChangesInRepetitiveText() {
        Random random = new Random(3);
        int[] left = random.ints(60_000, 0, 1000).toArray();
        int[] right = left.clone();
        for (int i = 0; i < 4000; i++) {
            right[random.nextInt(right.length)] = random.nextInt(1000);
        }
        var changes = Diff.of(left, right, 1000, new Cancel());
        assertTrue(changes.size() + " changes", changes.size() > 3000);
        int a = 0;
        int b = 0;
        for (var change : changes) {
            while (a < change.leftFrom()) {
                assertEquals(left[a++], right[b++]);
            }
            assertEquals(b, change.rightFrom());
            a = change.leftTo();
            b = change.rightTo();
        }
        assertEquals(left.length - a, right.length - b);
        // Nothing in common at all must not take for ever either.
        int[] other = new int[300_000];
        java.util.Arrays.fill(other, 1);
        assertEquals(1, Diff.of(new int[300_000], other, 2, new Cancel()).size());
    }

    @Test
    public void linesThatAreAlikeStandOpposite() {
        Snapshot left = Snapshot.of("int a = 1;");
        Snapshot right = Snapshot.of("// neu\nint a = 2;");
        var rows = Diff.rows(left, right, new Diff.Change(0, 1, 0, 2), new Cancel());
        assertArrayEquals(new int[][] {{-1, 0}, {0, 1}}, rows);
        left = Snapshot.of("x\nint a = 1;\ny");
        right = Snapshot.of("z\nint a = 2;");
        rows = Diff.rows(left, right, new Diff.Change(0, 3, 0, 2), new Cancel());
        assertArrayEquals(new int[][] {{0, 0}, {1, 1}, {2, -1}}, rows);
    }

    @Test
    public void wordMarksIgnoreWhatIsIgnored() {
        var words = Diff.inline("HALLO  welt x", "hallo welt y", true, true);
        assertEquals(List.of(new Diff.Span(12, 13)), words.left());
        assertEquals(List.of(new Diff.Span(11, 12)), words.right());
    }

    @Test
    public void theLastStepsAreNeverForgotten() {
        History history = new History(100);
        for (int i = 0; i < 9; i++) {
            history.add(new History.Lines(i, new long[50], new long[50]));
        }
        int steps = 0;
        while (history.undo() != null) {
            steps++;
        }
        assertEquals(5, steps);
    }

    /** Each look at a long line that is being typed in would otherwise stay in memory. */
    @Test
    public void whatNoOneNeedsIsGivenBack() {
        Snapshot first = Snapshot.of("x".repeat(4 << 20) + "\nzwei");
        Lines lines = new Lines(first);
        History history = new History();
        long[] before = lines.references(1, 2);
        lines.replace(1, 2, Snapshot.of("y").size() == 1 ? before : before);
        history.add(new History.Lines(1, before, before));
        for (int i = 0; i < 100; i++) {
            lines.set(0, lines.line(0) + "a");
            lines.trim(history);
            lines.snapshot();
        }
        lines.trim(history);
        assertTrue(lines.store().size() + " bytes", lines.store().size() < 150 << 20);
        assertEquals((4 << 20) + 100, lines.line(0).length());
        assertEquals("zwei", lines.line(1));
        assertEquals("what was taken before stays", "zwei", first.line(1));
    }
}
