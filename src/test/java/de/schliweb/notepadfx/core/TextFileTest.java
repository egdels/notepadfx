package de.schliweb.notepadfx.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.junit.Test;

public class TextFileTest {

    private static byte[] save(TextFile file) throws Exception {
        var out = new ByteArrayOutputStream();
        TextFile.write(
                file.text(), file.encoding(), file.eol(), false, out, new Cancel(), share -> {});
        return out.toByteArray();
    }

    private static TextFile same(byte[] bytes) throws Exception {
        TextFile file = TextFile.of(bytes, null);
        assertTrue(file.exact());
        assertArrayEquals(bytes, save(file));
        return file;
    }

    @Test
    public void everyEncodingComesBackAsItWas() throws Exception {
        String text = "Grüße aus Köln\r\nzweite Zeile mit äöü\r\n";
        for (Encoding one : Encoding.UNICODE) {
            byte[] mark = one.markBytes();
            byte[] body = text.getBytes(one.charset());
            byte[] all = java.util.Arrays.copyOf(mark, mark.length + body.length);
            System.arraycopy(body, 0, all, mark.length, body.length);
            TextFile file = same(all);
            assertEquals(one, file.encoding());
            assertEquals(Eol.CRLF, file.eol());
            assertEquals(3, file.text().size());
            assertEquals("Grüße aus Köln", file.text().line(0));
            assertEquals("", file.text().line(2));
        }
        TextFile old = same(text.getBytes("windows-1252"));
        assertEquals("Windows-1252", old.encoding().label());
        assertEquals("Grüße aus Köln", old.text().line(0));
        assertEquals("UTF-16LE (no BOM)", same(text.getBytes(StandardCharsets.UTF_16LE)).encoding().label());
        assertEquals("UTF-16BE (no BOM)", same(text.getBytes(StandardCharsets.UTF_16BE)).encoding().label());
    }

    @Test
    public void theFileSaysItsEncoding() throws Exception {
        String xml = "<?xml version=\"1.0\" encoding=\"ISO-8859-15\"?>\n<a>5 €</a>";
        TextFile file = same(xml.getBytes("ISO-8859-15"));
        assertEquals("ISO-8859-15", file.encoding().label());
        assertEquals("<a>5 €</a>", file.text().line(1));
        String cyrillic = "# -*- coding: windows-1251 -*-\nпривет";
        assertEquals("привет", same(cyrillic.getBytes("windows-1251")).text().line(1));
        // It says UTF-8 and is not.
        String wrong = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><a>ä</a>";
        assertEquals("Windows-1252", same(wrong.getBytes("windows-1252")).encoding().label());
    }

    @Test
    public void anyBytesAtAllComeBack() throws Exception {
        Random random = new Random(7);
        for (int i = 0; i < 3000; i++) {
            byte[] bytes = new byte[random.nextInt(40)];
            random.nextBytes(bytes);
            for (int j = 0; j < bytes.length; j++) { // no lone carriage returns: see lineEnds
                bytes[j] = bytes[j] == '\r' || random.nextInt(6) == 0 ? (byte) '\n' : bytes[j];
            }
            TextFile file = TextFile.of(bytes, null);
            if (file.exact() && !file.mixed()) {
                assertArrayEquals(bytes, save(file));
            }
            assertTrue(file.exact() || file.encoding().isUtf16());
        }
    }

    @Test
    public void lineEnds() throws Exception {
        assertEquals(1, TextFile.of(new byte[0], null).text().size());
        assertEquals(Eol.LF, same("a\nb".getBytes()).eol());
        assertEquals(Eol.CR, same("a\rb\r".getBytes()).eol());
        assertEquals(Eol.CRLF, same("a\r\n\r\nb".getBytes()).eol());
        TextFile mixed = TextFile.of("a\r\nb\nc\rd\r\n".getBytes(), null);
        assertTrue(mixed.mixed());
        assertEquals(Eol.CRLF, mixed.eol());
        assertEquals("a\nb\nc\nd\n", mixed.text().text());
        assertEquals("a\r\nb\r\nc\r\nd\r\n", new String(save(mixed)));
        assertFalse(TextFile.of("a\r\nb".getBytes(), null).mixed());
    }

    @Test
    public void aWrongEncodingIsNoticed() throws Exception {
        TextFile file = TextFile.of("Grüße".getBytes("windows-1252"), Encoding.UTF8);
        assertFalse(file.exact());
        assertTrue(TextFile.of(new byte[] {'a', 0, 1, 'b', 'c'}, null).binary());
        assertTrue(TextFile.of("ä".getBytes(StandardCharsets.UTF_8), Encoding.LATIN1).exact());
        // Big5 reads A1 5A, but writes what it reads as A1 C4: saving would change the file.
        Encoding big5 = Encoding.ofKey("Big5");
        assertFalse(TextFile.of(new byte[] {'a', (byte) 0xA1, 0x5A}, big5).exact());
        assertTrue(TextFile.of("中文".getBytes("Big5"), big5).exact());
    }

    @Test
    public void whatTheEncodingDoesNotHave() {
        Snapshot text = Snapshot.of("gut\nnur 5 \uD83D\uDE00 hier");
        var latin = new Encoding(Charset.forName("ISO-8859-1"), false);
        var problem =
                assertThrows(
                        TextFile.Unwritable.class,
                        () -> TextFile.write(
                                text, latin, Eol.LF, false, new ByteArrayOutputStream(),
                                new Cancel(), share -> {}));
        assertEquals(1, problem.line);
        assertEquals(6, problem.column);
        assertEquals("\uD83D\uDE00", problem.character);
    }

    @Test
    public void utf8IsCheckedAsJavaDoes() {
        Random random = new Random(3);
        byte[] seeds = {(byte) 0xC3, (byte) 0xA4, (byte) 0xE2, (byte) 0x82, (byte) 0xAC, (byte) 0xF0,
            (byte) 0x9F, (byte) 0x98, (byte) 0x80, (byte) 0xED, (byte) 0xA0, (byte) 0xC0, 65, 10,
            (byte) 0xF4, (byte) 0x90, (byte) 0xE0};
        for (int i = 0; i < 200_000; i++) {
            byte[] bytes = new byte[random.nextInt(6)];
            for (int j = 0; j < bytes.length; j++) {
                bytes[j] = seeds[random.nextInt(seeds.length)];
            }
            boolean right;
            try {
                StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes));
                right = true;
            } catch (java.nio.charset.CharacterCodingException e) {
                right = false;
            }
            assertEquals(right, TextFile.isUtf8(bytes));
        }
    }
}
