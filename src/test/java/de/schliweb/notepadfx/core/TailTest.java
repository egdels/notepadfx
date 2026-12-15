package de.schliweb.notepadfx.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class TailTest {

    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    /** A file that grows, and the lines a document shows of it. */
    private final class Log {
        final Path file;
        final Encoding encoding;
        final List<String> lines = new ArrayList<>();
        long next;
        boolean exact = true;

        Log(byte[] start, Encoding encoding) throws Exception {
            file = temporary.newFile().toPath();
            Files.write(file, start);
            this.encoding = encoding;
            try (FileChannel channel = FileChannel.open(file)) {
                TextFile text = Tail.whole(channel, start.length, encoding, new Cancel(), at -> {});
                for (int i = 0; i < text.text().size(); i++) {
                    lines.add(text.text().line(i));
                }
                next = Tail.lastLine(channel, start.length, encoding);
            }
        }

        Log add(byte[] bytes) throws Exception {
            Files.write(file, bytes, StandardOpenOption.APPEND);
            try (FileChannel channel = FileChannel.open(file)) {
                Tail.Grown grown = Tail.read(channel, next, channel.size(), encoding, new Cancel());
                Store store = new Store();
                Store.Writer writer = store.new Writer();
                grown.writeTo(writer);
                long[] added = writer.finish();
                assertEquals(grown.size(), added.length);
                lines.removeLast();
                for (long line : added) {
                    lines.add(store.text(line));
                }
                next = grown.next();
                exact = grown.done().exact();
            }
            return this;
        }

        Log add(String text) throws Exception {
            return add(text.getBytes(encoding.charset()));
        }

        /** What the whole file reads as now. */
        void same() throws Exception {
            TextFile all = TextFile.of(Files.readAllBytes(file), encoding);
            List<String> expected = new ArrayList<>();
            for (int i = 0; i < all.text().size(); i++) {
                expected.add(all.text().line(i));
            }
            assertEquals(expected, lines);
        }
    }

    @Test
    public void unfinishedLinesAreFinishedLater() throws Exception {
        Log log = new Log("eins\nzwei".getBytes(StandardCharsets.UTF_8), Encoding.UTF8);
        assertEquals(5, log.next);
        log.add("-ende\ndrei\n");
        assertEquals(List.of("eins", "zwei-ende", "drei", ""), log.lines);
        assertEquals(20, log.next);
        log.add("").add("vier").add(" und mehr\n");
        assertEquals(List.of("eins", "zwei-ende", "drei", "vier und mehr", ""), log.lines);
        log.same();
    }

    @Test
    public void aCharacterCutInTwoComesTogether() throws Exception {
        Log log = new Log("a\n".getBytes(StandardCharsets.UTF_8), Encoding.UTF8);
        byte[] umlaut = "ä".getBytes(StandardCharsets.UTF_8);
        log.add(new byte[] {umlaut[0]});
        assertTrue("an unfinished line does not count", log.exact);
        log.add(new byte[] {umlaut[1], '\n'});
        assertEquals(List.of("a", "ä", ""), log.lines);
        assertTrue(log.exact);
        log.same();
    }

    @Test
    public void wrongBytesInFinishedLinesAreNoticed() throws Exception {
        Log log = new Log("a\n".getBytes(StandardCharsets.UTF_8), Encoding.UTF8);
        log.add(new byte[] {(byte) 0xFF, '\n'});
        assertFalse(log.exact);
    }

    @Test
    public void aReturnAtTheEndWaitsForItsLineFeed() throws Exception {
        Log log = new Log("a\r".getBytes(StandardCharsets.UTF_8), Encoding.UTF8);
        assertEquals(List.of("a"), log.lines);
        assertEquals(0, log.next);
        log.add("\nb\r\nc");
        assertEquals(List.of("a", "b", "c"), log.lines);
        assertEquals(6, log.next);
        log.add("\r");
        assertEquals(6, log.next);
        log.add("d\r");
        assertEquals(List.of("a", "b", "c", "d"), log.lines);
        assertEquals(8, log.next);
        log.add("\n");
        assertEquals(List.of("a", "b", "c", "d", ""), log.lines);
        log.same();
        log.add("e\r\r");
        assertEquals(List.of("a", "b", "c", "d", "e", ""), log.lines);
    }

    @Test
    public void everyUnicodeEncoding() throws Exception {
        for (Encoding one : Encoding.UNICODE) {
            Charset charset = one.charset();
            ByteArrayOutputStream start = new ByteArrayOutputStream();
            start.writeBytes(one.markBytes());
            start.writeBytes("Grüße\r\nKöln".getBytes(charset));
            Log log = new Log(start.toByteArray(), one);
            assertEquals(one.label(), one.markBytes().length + "Grüße\r\n".getBytes(charset).length, log.next);
            log.add("\r\n€ zwei\r\n਍ഊ\r\n");
            assertEquals(one.label(), List.of("Grüße", "Köln", "€ zwei", "਍ഊ", ""), log.lines);
            assertTrue(log.exact);
            log.same();
        }
        Log alone = new Log(Encoding.UTF16LE.markBytes(), Encoding.UTF16LE);
        assertEquals(List.of(""), alone.lines);
        assertEquals(2, alone.next);
        alone.add("x\n").same();
    }

    @Test
    public void otherEncodings() throws Exception {
        Encoding japanese = new Encoding(Charset.forName("Shift_JIS"), false);
        Log log = new Log("日本\n語".getBytes(japanese.charset()), japanese);
        log.add("と表\n");
        assertEquals(List.of("日本", "語と表", ""), log.lines);
        log.same();
    }

    @Test
    public void aLastLineLongerThanWhatIsReadAtOnce() throws Exception {
        String start = "first\n" + "z".repeat(200_000);
        Log log = new Log(start.getBytes(StandardCharsets.UTF_8), Encoding.UTF8);
        assertEquals(6, log.next);
        log.add("!\n");
        assertEquals(200_001, log.lines.get(1).length());
        assertEquals(start.length() + 2, log.next);
        log.same();
    }

    @Test
    public void onlyWhatIsThereWhenLookingIsRead() throws Exception {
        Path file = temporary.newFile().toPath();
        Files.writeString(file, "a\nb\nc\n");
        try (FileChannel channel = FileChannel.open(file)) {
            Tail.Grown grown = Tail.read(channel, 0, 3, Encoding.UTF8, new Cancel());
            assertEquals(2, grown.next());
            assertEquals("b", grown.rest().text().line(0));
            assertEquals(1, grown.rest().text().size());
            TextFile whole = Tail.whole(channel, 4, null, new Cancel(), at -> {});
            assertEquals("a\nb\n", whole.text().text());
        }
    }
}
