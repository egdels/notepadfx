package de.schliweb.notepadfx.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import de.schliweb.notepadfx.core.Query.Mode;
import de.schliweb.notepadfx.core.Search.Hit;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.regex.PatternSyntaxException;
import org.junit.Test;

public class SearchTest {

    private static Query query(Mode mode, String find, String by) {
        return new Query(mode, find, by, true, false, false);
    }

    private static Search search(String text, Query query) {
        return new Search(Snapshot.of(text), query.ready(), new Cancel());
    }

    private static String replace(String text, Mode mode, String find, String by) {
        return replace(text, query(mode, find, by));
    }

    private static String replace(String text, Query query) {
        Snapshot all = Snapshot.of(text);
        return new Search(all, query.ready(), new Cancel())
                .replace(Search.all(all), share -> {})
                .text()
                .text();
    }

    @Test
    public void regularExpressions() {
        assertEquals("b=a\nd=c", replace("a=b\nc=d", Mode.REGEX, "(\\w)=(\\w)", "$2=$1"));
        assertEquals("b-a", replace("a b", Mode.REGEX, "(?<x>\\w) (?<y>\\w)", "${y}-${x}"));
        assertEquals("Hallo WELT", replace("hallo welt", Mode.REGEX, "(\\w+) (\\w+)", "\\u$1 \\U$2\\E"));
        assertEquals("> a\n> \n> b", replace("a\n\nb", Mode.REGEX, "^", "> "));
        assertEquals("a;\nb;", replace("a\nb", Mode.REGEX, "$", ";"));
        // An empty last line, as after the line end at the end of most files, is a line too.
        assertEquals("a\nb\n-", replace("a\nb\n", Mode.REGEX, "^$", "-"));
        assertEquals("> a\n> ", replace("a\n", Mode.REGEX, "^", "> "));
        assertEquals("a;\n;", replace("a\n", Mode.REGEX, "$", ";"));
        assertEquals("a\nb", replace("a\nb", Mode.REGEX, "^$", "-"));
        assertEquals("x", replace("a\n", Mode.REGEX, "a\\n", "x"));
        assertEquals("a\n", replace("a\n", Mode.REGEX, "a(?=\\n\\n)", "x"));
        assertEquals("a", replace("a\n", Mode.REGEX, "\\n(?=\\n)|\\n$", "").substring(0, 1));
        assertEquals("> ", replace("", Mode.REGEX, "^", "> "));
        assertEquals("a\nb", replace("a\n\n\nb", Mode.REGEX, "\\n+", "\\n"));
        assertEquals("a,b", replace("a\nb", Mode.REGEX, "\\r\\n", ","));
        assertEquals("a,b", replace("a\nb", Mode.REGEX, "\\r?\\n", ","));
        assertEquals("a,b", replace("a\nb", Mode.REGEX, "\\R", ","));
        assertEquals("[a]", replace("a", Mode.REGEX, "[[:alpha:]]", "[$&]"));
        assertEquals("x2", replace("ab", Mode.REGEX, "(a)b", "x2"));
        assertEquals("a2", replace("ab", Mode.REGEX, "(a)b", "$12"));
        assertEquals("€$1", replace("a", Mode.REGEX, "(a)", "\\x{20AC}$$1"));
        assertEquals("", replace("a1", Mode.REGEX, "a(x)?1", "$1"));
    }

    @Test
    public void mistakesAreReportedWhereTheyAre() {
        var open = assertThrows(PatternSyntaxException.class, () -> query(Mode.REGEX, "a(b", "").ready());
        assertTrue(open.getIndex() >= 1);
        assertThrows(PatternSyntaxException.class, () -> query(Mode.REGEX, "(a)", "$2").ready());
        assertThrows(PatternSyntaxException.class, () -> query(Mode.REGEX, "(a)", "${no}").ready());
        assertThrows(PatternSyntaxException.class, () -> query(Mode.REGEX, "(a)", "\\xZZ").ready());
    }

    @Test
    public void plainAndEscaped() {
        assertEquals("a$1b", replace("a.*b", Mode.PLAIN, ".*", "$1"));
        assertEquals("a\\nb", replace("axb", Mode.PLAIN, "x", "\\n"));
        assertEquals("a\tb", replace("a\nb", Mode.ESCAPED, "\\r\\n", "\\t"));
        // However written, \r\n is one line end, and \r alone one too.
        assertEquals("a\nb", replace("a,b", Mode.ESCAPED, ",", "\\x0D\\x0A"));
        assertEquals("a\nb", replace("a,b", Mode.ESCAPED, ",", "\\r\\u000a"));
        assertEquals("a\nb", replace("a,b", Mode.REGEX, ",", "\\x0D\\x0A"));
        assertEquals("a\nb", replace("a,b", Mode.REGEX, ",", "\\x{D}\\n"));
        assertEquals("a\n\nb", replace("a,b", Mode.REGEX, ",", "\\r\\r"));
        assertEquals("a\nb", replace("a,b", Mode.REGEX, ",", "\\r"));
        assertEquals("x", replace("a\nb", Mode.ESCAPED, "a\\x0D\\x0Ab", "x"));
        assertEquals("a\nb", replace("a;b", Mode.ESCAPED, "\\x3B", "\\n"));
        var words = new Query(Mode.PLAIN, "über", "x", false, true, false);
        assertEquals("x überall x", replace("Über überall ÜBER", words));
    }

    @Test
    public void onlyInARange() {
        Snapshot text = Snapshot.of("aa aa\naa aa\naa aa");
        var ready = query(Mode.PLAIN, "aa", "b").ready();
        var search = new Search(text, ready, new Cancel());
        Hit range = new Hit(0, 3, 1, 4);
        assertEquals(2, search.find(range, 9, share -> {}).count());
        assertEquals("aa b\nb aa\naa aa", search.replace(range, share -> {}).text().text());
    }

    @Test
    public void forwardAndBack() {
        Search search = search("ab ab\n\nab", query(Mode.PLAIN, "ab", null));
        assertEquals(new Hit(0, 3, 0, 5), search.next(0, 1, false));
        assertEquals(new Hit(2, 0, 2, 2), search.next(0, 5, true));
        assertNull(search.next(2, 1, false));
        assertEquals(new Hit(0, 3, 0, 5), search.previous(2, 0, true));
        assertEquals(new Hit(0, 0, 0, 2), search.previous(0, 3, true));
        Search empty = search("a\nb\n", query(Mode.REGEX, "^", null));
        assertEquals(new Hit(1, 0, 1, 0), empty.next(0, 0, true));
        Search over = search("a\nb\na\nb", query(Mode.ESCAPED, "a\\nb", null));
        assertEquals(new Hit(2, 0, 3, 1), over.next(0, 1, false));
        assertEquals(new Hit(0, 0, 1, 1), over.previous(2, 0, true));
    }

    @Test
    public void previewShowsTheGroups() {
        Search search = search("x: 17 km", query(Mode.REGEX, "(\\d+) (km|m)", "$2=$1"));
        var shown = search.preview(search.next(0, 0, false));
        assertEquals("km=17", shown.replacement());
        assertEquals(List.of("17", "km"), shown.groups());
    }

    @Test
    public void whetherAMatchMayGoOverALine() {
        for (String one : List.of("a.b", "\\d+", "[abc]", "\\w\\h", "^x$", "\\bx", "(a|b)\\1",
                "\\p{L}+", "(?i)x", "(?<n>x)", "(?=x)", "a\\.b", "\\tx")) {
            assertFalse(one, Query.maySpan(one, false));
        }
        for (String one : List.of("\\s", "[^a]", "\\n", "\\R", "\\W", "\\D", "(?s).", "\\x0A",
                "[\\t-~]", "\\p{Space}", "\\P{L}", "\\Ax", "(?x)a", "(?-m)^", "\\Qa", "a\nb")) {
            assertTrue(one, Query.maySpan(one, false));
        }
        assertTrue(Query.maySpan(".", true));
    }

    /** Taken in blocks or as a whole, the result must be the same. */
    @Test
    public void blocksAndWholeAgree() {
        StringBuilder text = new StringBuilder();
        var random = new java.util.Random(5);
        for (int i = 0; i < 400_000; i++) {
            text.append("abcde ".charAt(random.nextInt(6)));
            text.append(random.nextInt(12) == 0 ? "\n" : "xäy");
        }
        text.append("ende\n");
        String big = text.toString().repeat(8); // several blocks
        Snapshot all = Snapshot.of(big);
        for (String regex : List.of("ab?", "^", "$", "(\\w)x(.)", "^.$", "a\\b", "(?<=x)ä")) {
            var one = query(Mode.REGEX, regex, "<$0>").ready();
            assertFalse(one.spans());
            var whole = new Query.Ready(one.pattern(), true, true, one.replacement());
            var parts = new Search(all, one, new Cancel());
            var piece = new Search(all, whole, new Cancel());
            var a = parts.find(Search.all(all), 1000, share -> {});
            var b = piece.find(Search.all(all), 1000, share -> {});
            assertEquals(regex, b, a);
            assertEquals(regex, piece.replace(Search.all(all), share -> {}).text().text(),
                    parts.replace(Search.all(all), share -> {}).text().text());
            Hit middle = new Hit(all.size() / 2, 0, 0, 0);
            assertEquals(regex, piece.next(middle.line(), 3, true), parts.next(middle.line(), 3, true));
            assertEquals(regex, piece.previous(middle.line(), 0, true), parts.previous(middle.line(), 0, true));
        }
        // Every line has a start and an end, also the empty one after the last line end.
        var starts = new Search(all, query(Mode.REGEX, "^", "").ready(), new Cancel());
        var ends = new Search(all, query(Mode.REGEX, "$", "").ready(), new Cancel());
        assertEquals(all.size(), starts.find(Search.all(all), 0, share -> {}).count());
        assertEquals(all.size(), ends.find(Search.all(all), 0, share -> {}).count());
        int last = all.size() - 1;
        assertEquals(new Hit(last, 0, last, 0), starts.next(last - 1, 3, true));
        assertEquals(new Hit(last, 0, last, 0), starts.previous(last, 0, false));
    }

    @Test(timeout = 20_000)
    public void aRunawayExpressionCanBeStopped() throws Exception {
        Cancel cancel = new Cancel();
        Snapshot text = Snapshot.of("a".repeat(60) + "!");
        var search = new Search(text, query(Mode.REGEX, "(a+)+\\1x", null).ready(), cancel);
        var thread = new Thread(() -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException e) {
                return;
            }
            cancel.cancel();
        });
        thread.start();
        assertThrows(CancellationException.class, () -> search.find(Search.all(text), 1, share -> {}));
    }

    @Test
    public void lineEndsAsWrittenElsewhere() {
        assertEquals("ab,cd", replace("ab\ncd", Mode.REGEX, "\\r\\n?|\\n", ","));
        assertEquals("ab,cd", replace("ab\ncd", Mode.REGEX, "(\\r\\n?|\\n)", ","));
        assertEquals("ab_c_d", replace("ab?c\nd", Mode.REGEX, "[\\r?\\n]", "_"));
        assertEquals("a,b", replace("a\n\n\nb", Mode.REGEX, "(?:\\r\\n)+", ","));
        assertEquals("a,b", replace("a\n\nb", Mode.REGEX, "\\r\\n*", ","));
        assertEquals("a,b", replace("a\n\nb", Mode.REGEX, "\\r?\\n+", ","));
        assertEquals("a_b", replace("a]b", Mode.REGEX, "[]\\r\\n]", "_"));
    }

    @Test
    public void umlautsAreLetters() {
        assertEquals("<Müller>", replace("Müller", Mode.REGEX, "\\w+", "<$0>"));
        assertEquals("über X", replace("über ber", Mode.REGEX, "\\bber\\b", "X"));
        assertEquals("<über>", replace("über", Mode.REGEX, "[[:alpha:]]+", "<$0>"));
        assertEquals("<ÜBER>", replace("ÜBER", Mode.REGEX, "[[:upper:]]+", "<$0>"));
    }

    /** An empty match between the halves of a character would tear it apart. */
    @Test
    public void charactersStayWhole() {
        assertEquals("a-😀-b", replace("a😀b", Mode.REGEX, "x*(?=😀)|(?<=😀)", "-"));
        assertEquals("-a-😀-b-", replace("a😀b", Mode.REGEX, "x*", "-"));
        assertEquals(4, search("a😀b", query(Mode.REGEX, "x*", null))
                .find(new Hit(0, 0, 0, 4), 9, share -> {}).count());
    }

    @Test
    public void capitalAndTheRestSmall() {
        assertEquals("Hello World", replace("HELLO wORLD", Mode.REGEX, "(\\w+)", "\\u\\L$1"));
        assertEquals("Hello World", replace("HELLO wORLD", Mode.REGEX, "(\\w+)", "\\L\\u$1"));
    }

    @Test
    public void aRangeThatOnlyTouchesALine() {
        Snapshot text = Snapshot.of("one\ntwo\nthree\n");
        var search = new Search(text, query(Mode.REGEX, "^", "> ").ready(), new Cancel());
        assertEquals("> one\n> two\nthree\n",
                search.replace(new Hit(0, 0, 2, 0), share -> {}).text().text());
        var ends = new Search(text, query(Mode.REGEX, "$", ";").ready(), new Cancel());
        assertEquals("the end of the text counts", 4, ends.find(new Hit(0, 0, 3, 0), 0, share -> {}).count());
        assertNull(search.next(new Hit(0, 0, 2, 0), 1, 0, true));
    }

    @Test
    public void searchingStaysInTheRange() {
        Snapshot text = Snapshot.of("foo\nfoo\nfoo\nfoo\nfoo");
        for (Query one : List.of(query(Mode.PLAIN, "foo", "x"), query(Mode.REGEX, "[^\\n]+", "x"))) {
            var search = new Search(text, one.ready(), new Cancel());
            Hit range = new Hit(1, 0, 2, 3);
            assertEquals(new Hit(1, 0, 1, 3), search.next(range, 0, 0, false));
            assertEquals(new Hit(2, 0, 2, 3), search.next(range, 1, 3, false));
            assertNull(search.next(range, 2, 3, false));
            assertNull(search.next(range, 4, 0, false));
            assertEquals(new Hit(2, 0, 2, 3), search.previous(range, 4, 3, false));
            assertNull(search.previous(range, 1, 0, false));
            assertNull(search.preview(new Hit(3, 0, 3, 3), range));
            assertEquals(1, search.before(new Hit(2, 0, 2, 3), range));
        }
    }

    @Test
    public void whereTheRangeIsAfterReplacing() {
        Snapshot text = Snapshot.of("aa aa aa");
        var search = new Search(text, query(Mode.PLAIN, "aa", "b").ready(), new Cancel());
        var done = search.replace(new Hit(0, 0, 0, 5), share -> {});
        assertEquals("b b aa", done.text().text());
        assertEquals(new Hit(0, 0, 0, 3), done.range());
        search = new Search(text, query(Mode.ESCAPED, "a a", "\\n").ready(), new Cancel());
        done = search.replace(new Hit(0, 1, 0, 5), share -> {});
        assertEquals("a\na aa", done.text().text());
        assertEquals(new Hit(0, 1, 1, 1), done.range());
    }

    /** x* matches x and right after it nothing: both are places of their own. */
    @Test
    public void emptyMatchesAreNotSkipped() {
        Search search = search("xab", query(Mode.REGEX, "x*", null));
        Hit first = search.next(0, 0, false);
        assertEquals(new Hit(0, 0, 0, 1), first);
        assertEquals(0, search.before(first, new Hit(0, 0, 0, 3)));
        assertEquals(new Hit(0, 1, 0, 1), search.next(0, 1, false));
        assertEquals(new Hit(0, 2, 0, 2), search.next(0, 1, true));
        assertEquals(new Hit(0, 1, 0, 1), search.previous(0, 2, true));
        assertEquals(1, search.before(new Hit(0, 1, 0, 1), new Hit(0, 0, 0, 3)));
    }

    /** What works in a small text must work in a large one. */
    @Test
    public void deepExpressionsInLargeTexts() throws Exception {
        StringBuilder text = new StringBuilder("ab".repeat(25_000)).append('\n');
        while (text.length() < 10 << 20) {
            text.append("cccccccccccccccccccccccccccccccccccccccccccccccc\n");
        }
        Snapshot all = Snapshot.of(text.toString());
        long[] count = {0};
        Thread thread = new Thread(null, () -> count[0] = new Search(
                all, query(Mode.REGEX, "(a|b)+", null).ready(), new Cancel())
                .find(Search.all(all), 0, share -> {}).count(), "deep", 64 << 20);
        thread.start();
        thread.join();
        assertEquals(1, count[0]);
    }

    @Test
    public void categoriesThatHoldTheLineEnd() {
        assertTrue(Query.maySpan("\\p{L1}", false));
        assertTrue(Query.maySpan("[\t-~]", false));
        assertFalse(Query.maySpan("\\p{Lu}\\p{Nd}\\p{M}", false));
    }

    @Test
    public void wholeWordsWithCommentsAndQuotes() {
        assertEquals("x xa.b", replace("a.b xa.b", new Query(Mode.REGEX, "\\Qa.b", "x", true, true, false)));
        assertEquals("x ab", replace("a ab", new Query(Mode.REGEX, "(?x)a #c", "x", true, true, false)));
        var wrong = assertThrows(PatternSyntaxException.class, () -> query(Mode.REGEX, "\\r\\n\\r\\na(", "").ready());
        assertEquals(10, wrong.getIndex());
    }
}
