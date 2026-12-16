package de.schliweb.notepadfx.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Random;
import org.junit.Test;

public class LanguageTest {

    private static String parts(Language language, String text) {
        StringBuilder out = new StringBuilder();
        int state = 0;
        for (String line : text.split("\n", -1)) {
            state = language.lexer.line(line, state, (from, to, kind) ->
                    out.append(kind.name().charAt(0)).append('[').append(line, from, to).append(']'));
        }
        return out.toString();
    }

    @Test
    public void colours() {
        assertEquals("K[int]N[0x1F]C[// x]", parts(Language.JAVA, "int a = 0x1F; // x"));
        // After a dot it is a name, though the language knows the word.
        assertEquals("K[const]", parts(Language.JAVASCRIPT, "const v = map.get(k); p.catch(e).finally(f); a\n  .delete(x)"));
        assertEquals("K[import]K[if]", parts(Language.PYTHON, "import re\nif re.match(x): a.print"));
        assertEquals("T[Foo]K[class]K[this]K[super]K[new]T[Inner]",
                parts(Language.JAVA, "Foo.class; a.this; b.super; o.new Inner(); x.default"));
        assertEquals("K[let]K[await]", parts(Language.JAVASCRIPT, "let a = [...await b]"));
        assertEquals("C[/* a]C[b */]K[new]T[Foo]S[\"\\\"x\"]", parts(Language.JAVA, "/* a\nb */ new Foo(\"\\\"x\")"));
        assertEquals("S[\"\"\"]S[ // no]S[\"\"\"]M[@Test]", parts(Language.JAVA, "\"\"\"\n // no\n\"\"\" @Test"));
        assertEquals("N[\"a\"]S[\"b\"]N[\"c\"]K[null]", parts(Language.JSON, "{\"a\": \"b\", \"c\" : null}"));
        assertEquals("T[<a]N[b]S[\"1>2\"]T[>]M[&lt;]T[</a]T[>]", parts(Language.XML, "<a b=\"1>2\">x&lt;</a>"));
        assertEquals("C[<!--]C[ <b>]C[-->]T[<c]T[/]T[>]", parts(Language.XML, "<!-- <b>\n--><c/>"));
        assertEquals("N[a]C[# x]N[b]K[true]", parts(Language.YAML, "a: text # x\nb: true"));
        // Not closed, a string goes on to the end of the line.
        assertEquals("N[a]S[\"b \\\" c]", parts(Language.YAML, "a: \"b \\\" c"));
        assertEquals("N[a ]S[\"b]", parts(Language.INI, "a = \"b"));
        assertEquals("T[.a]N[color]N[#fff]C[/* x]C[*/]N[top]N[-1px]", parts(Language.CSS, ".a { color: #fff; /* x\n*/ top: -1px }"));
        assertEquals("K[SELECT]K[from]S['it']S['s']C[-- c]", parts(Language.SQL, "SELECT a from b 'it''s' -- c"));
        assertEquals("M[$HOME]C[# c]M[${a#b}]", parts(Language.SHELL, "$HOME/x # c\n${a#b}"));
        // Within (( )) << shifts a number; the end word of a text is not taken for another one.
        assertEquals("N[1]K[echo]S[\"x\"]", parts(Language.SHELL, "n=$(( 1 << bits ))\necho \"x\""));
        assertEquals("M[<<PY]S[if x:]S[    pass]S[PY]K[echo]",
                parts(Language.SHELL, "python3 - <<PY\nif x:\n    pass\nPY\necho"));
        assertEquals("H[# T]S[```]S[# x]S[```]", parts(Language.MARKDOWN, "# T\n```\n# x\n```"));
        // Code indented by four, but not the lines that go on a paragraph or a list item.
        assertEquals("S[    # x]S[    *y*]", parts(Language.MARKDOWN, "a\n\n    # x\n\n    *y*\nb"));
        assertEquals("T[*y*]", parts(Language.MARKDOWN, "a\n    *y*"));
        assertEquals("M[-]T[*y*]", parts(Language.MARKDOWN, "- a\n\n    *y*"));
        // Text after | or >, as far as it is indented further.
        assertEquals("N[k]S[a: b # no]S['x']N[next]K[true]",
                parts(Language.YAML, "k: |-\n  a: b # no\n\n  'x'\nnext: true"));
        assertEquals("N[k]N[x]", parts(Language.YAML, "k: a|b\nx: 1x"));
        assertEquals("N[background]S[url(//x.org/a.png)]N[color]",
                parts(Language.CSS, "p { background: url(//x.org/a.png); color: red }").replace("T[p]", ""));
    }

    @Test
    public void found() {
        assertEquals(Language.XML, Language.of("pom.xml", ""));
        assertEquals(Language.PYTHON, Language.of("run", "#!/usr/bin/env python3"));
        assertEquals(Language.PLAIN, Language.of("java", ""));
    }

    /** Whatever is typed, the parts follow one another within the line and the state stays small. */
    @Test
    public void anyText() {
        String[] bits = {"\"", "'", "\\", "/*", "*/", "<", ">", "<!--", "-->", "a", "Ab", " ", "#",
            "$", "{", "}", ":", "=", "1", ".", "`", "```", "\t", "ä", "@", "[", "]", "&x;", "--", "\"\"\""};
        Random random = new Random(9);
        for (Language language : Language.values()) {
            if (language.lexer == null) {
                continue;
            }
            int state = 0;
            for (int i = 0; i < 40_000; i++) {
                StringBuilder line = new StringBuilder();
                for (int j = random.nextInt(9); j > 0; j--) {
                    line.append(bits[random.nextInt(bits.length)]);
                }
                int[] last = {0};
                state = language.lexer.line(line.toString(), state, (from, to, kind) -> {
                    assertTrue(language + " " + line, from >= last[0] && to > from && to <= line.length());
                    last[0] = to;
                });
                assertTrue(state >= 0 && state < 128);
            }
        }
    }

    private static int after(Language language, String text) {
        int state = 0;
        for (String line : text.split("\n", -1)) {
            state = language.lexer.line(line, state, (from, to, kind) -> {});
        }
        return state;
    }

    /** A single mark in usual code must not colour the rest of the file. */
    @Test
    public void whatEndsOnItsLine() {
        assertEquals(0, after(Language.SHELL, "echo it\\'s"));
        assertEquals(0, after(Language.SHELL, "cat <<EOF\nDon't\nEOF"));
        assertEquals(0, after(Language.SHELL, "cat <<-'END' | x\n\tDon't EOF\n\tEND"));
        assertEquals(0, after(Language.SHELL, "x=$((1 << 2))\ngrep a <<< b"));
        assertTrue(after(Language.SHELL, "cat <<EOF\nDon't") > 0);
        assertEquals(0, after(Language.JAVASCRIPT, "s.replace(/`/g, '')"));
        assertEquals(0, after(Language.JAVASCRIPT, "return /[/`]/.test(a)"));
        assertEquals("N[2]N[3]", parts(Language.JAVASCRIPT, "a / 2 / 3"));
        assertEquals(0, after(Language.SQL, "insert ('O\\'Reilly', 1)"));
        assertEquals(0, after(Language.SQL, "insert ('C:\\', 'x')"));
        // No block is open: the state only says that a line of text came last.
        assertEquals(after(Language.MARKDOWN, "ist"), after(Language.MARKDOWN, "```code``` ist"));
        assertEquals(0, after(Language.MARKDOWN, "````\n```\n````"));
        assertEquals("S[```code```]H[# T]", parts(Language.MARKDOWN, "```code``` ist\n# T"));
    }

    @Test
    public void scriptsInHtml() {
        String script = "<script>\nfor (let i = 0; i <= n; i++) {\n// don't\n}\n</script>\n<p>a</p>";
        assertEquals("T[<script]T[>]K[for]K[let]N[0]C[// don't]T[</script]T[>]T[<p]T[>]T[</p]T[>]",
                parts(Language.HTML, script));
        assertEquals("T[<style]T[>]T[.a]N[top]N[0]T[</style]T[>]T[<b]T[/]T[>]",
                parts(Language.HTML, "<style>.a { top: 0 }</style><b/>"));
        assertEquals("T[<script]N[src]S[\"a\"]T[>]T[</script]T[>]",
                parts(Language.HTML, "<script\nsrc=\"a\"></script>"));
        assertEquals("", parts(Language.HTML, "1 < 2"));
    }

    @Test
    public void nestedCss() {
        assertEquals("M[@media]T[.a]N[color]T[.b]N[color]",
                parts(Language.CSS, "@media {\n.a { color: red }\n.b { color: red }\n}"));
        assertEquals("T[.c]T[.d]N[x]N[color]T[p]",
                parts(Language.CSS, ".c { .d { x: y } color: red }\np"));
    }

    /** Painting happens while typing, with the small stack such a thread has. */
    @Test
    public void longValuesAreQuickAndNeedNoDepth() throws Exception {
        String value = "ab cd ".repeat(3300);
        Throwable[] wrong = {null};
        long[] time = {0};
        Thread thread = new Thread(null, () -> {
            try {
                for (Language language : Language.values()) {
                    if (language.lexer == null) {
                        continue;
                    }
                    for (String line : new String[] {
                        "key: \"" + value + "\"", "key = \"" + value + "\"", "key: '" + value + "'",
                        "text: " + value, value, "[".repeat(19_000), "*".repeat(19_000),
                        "`".repeat(19_000), "a:".repeat(9_000), "{ ".repeat(9_000), "_a ".repeat(6_000),
                        "{,".repeat(9_000), "\"a ".repeat(6_000), "<".repeat(19_000), "a ".repeat(9_000),
                        "a = x\\\"".repeat(4_000), "\\\"".repeat(10_000)
                    }) {
                        for (int i = 0; i < 2; i++) {
                            long start = System.nanoTime();
                            language.lexer.line(line, 0, (from, to, kind) -> {});
                            long took = System.nanoTime() - start;
                            // What grows with the square of the length takes seconds here.
                            long most = System.getenv("CI") == null ? 200_000_000 : 800_000_000;
                            if (i == 1 && took > most) {
                                throw new AssertionError(language + " " + took / 1_000_000 + " ms for "
                                        + line.substring(0, 12));
                            }
                        }
                    }
                }
            } catch (Throwable e) {
                wrong[0] = e;
            }
        }, "small", 512 << 10);
        thread.start();
        thread.join();
        if (wrong[0] != null) {
            throw new AssertionError(wrong[0]);
        }
    }
}
