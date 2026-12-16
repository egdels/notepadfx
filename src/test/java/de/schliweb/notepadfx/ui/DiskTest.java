package de.schliweb.notepadfx.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import de.schliweb.notepadfx.core.Cancel;
import de.schliweb.notepadfx.core.Encoding;
import de.schliweb.notepadfx.core.Eol;
import de.schliweb.notepadfx.core.Snapshot;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserDefinedFileAttributeView;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class DiskTest {

    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    private static void write(Path file, String text) throws IOException {
        Disk.write(file, Snapshot.of(text), Encoding.UTF8, Eol.LF, false, new Cancel(), share -> {});
    }

    private static String run(String... command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String said = new String(process.getInputStream().readAllBytes());
        assertEquals(said, 0, process.waitFor());
        return said;
    }

    @Test
    public void keepsWhatElseIsKnownAboutAFile() throws Exception {
        Path file = Files.writeString(temporary.getRoot().toPath().resolve("a.txt"), "alt");
        boolean posix = file.getFileSystem().supportedFileAttributeViews().contains("posix");
        if (posix) {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r-----"));
        }
        FileTime created = FileTime.fromMillis(1_500_000_000_000L);
        Files.getFileAttributeView(file, BasicFileAttributeView.class).setTimes(null, null, created);
        var view = Files.getFileAttributeView(file, UserDefinedFileAttributeView.class);
        view.write("merkmal", java.nio.ByteBuffer.wrap("rot".getBytes()));
        boolean mac = System.getProperty("os.name").startsWith("Mac");
        if (mac) {
            run("chmod", "+a", "everyone deny delete", file.toString());
        }
        Object node = posix ? Files.getAttribute(file, "unix:ino") : null;
        write(file, "neu");
        assertEquals("neu", Files.readString(file));
        assertTrue(Files.getFileAttributeView(file, UserDefinedFileAttributeView.class).list().contains("merkmal"));
        if (!posix) { // Windows
            assertEquals(created, Files.getAttribute(file, "creationTime"));
            return;
        }
        assertEquals("rw-r-----", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        if (mac) {
            assertEquals(created, Files.getAttribute(file, "creationTime"));
            assertTrue(run("ls", "-le", file.toString()).contains("everyone deny delete"));
            run("chmod", "-N", file.toString());
        } else {
            assertNotEquals(node, Files.getAttribute(file, "unix:ino"));
        }
    }

    @Test
    public void fileWithTwoNamesStaysOne() throws Exception {
        Path file = Files.writeString(temporary.getRoot().toPath().resolve("a.txt"), "ein alter Text");
        Path other = Files.createLink(file.resolveSibling("b.txt"), file);
        write(file, "kurz");
        assertEquals("kurz", Files.readString(other));
        write(file, "viel länger als alles vorher");
        assertEquals("viel länger als alles vorher", Files.readString(other));
    }

    /** Names Windows gives Java in its old code page, with a ? for what that has not. */
    @Test
    public void namesReadAgainAreTheOnesGiven() {
        assertTrue(WindowsFiles.same("C:\\np\\??€.txt", "C:\\np\\日本€.txt"));
        assertTrue(WindowsFiles.same("?.txt", "😀.txt"));
        assertTrue(WindowsFiles.same("??.txt", "😀.txt"));
        assertFalse(WindowsFiles.same("C:\\a?.txt", "C:\\b日.txt"));
        assertFalse(WindowsFiles.same("?.txt", "日本.txt"));
        String[] plain = {"a.txt"};
        assertTrue(plain == WindowsFiles.arguments(plain)); // nothing to read again
    }

    /** Linux keeps access lists in attributes Java does not read: they must stay all the same. */
    @Test
    public void accessListsStayOnLinux() throws Exception {
        Assume.assumeTrue(System.getProperty("os.name").startsWith("Linux")
                && Files.isExecutable(Path.of("/usr/bin/setfacl")));
        Path file = Files.writeString(temporary.getRoot().toPath().resolve("acl.txt"), "alt");
        run("setfacl", "-m", "u:nobody:rw", file.toString());
        Object node = Files.getAttribute(file, "unix:ino");
        write(file, "neu");
        assertEquals("neu", Files.readString(file));
        assertTrue(run("getfacl", "-c", file.toString()).contains("user:nobody:rw-"));
        assertNotEquals("written beside it, not into it", node, Files.getAttribute(file, "unix:ino"));
    }

    /** What macOS copies itself, the others do here: without the text, which may be large. */
    @Test
    public void attributesAreCopiedWithoutTheText() throws Exception {
        Path from = Files.writeString(temporary.getRoot().toPath().resolve("von.txt"), "x".repeat(10_000));
        Files.getFileAttributeView(from, UserDefinedFileAttributeView.class)
                .write("merkmal", java.nio.ByteBuffer.wrap("rot".getBytes()));
        Path to = Files.createFile(temporary.getRoot().toPath().resolve("nach.txt"));
        assertTrue(Disk.copyAttributes(from, to));
        assertEquals(0, Files.size(to));
        var view = Files.getFileAttributeView(to, UserDefinedFileAttributeView.class);
        java.nio.ByteBuffer value = java.nio.ByteBuffer.allocate(view.size("merkmal"));
        view.read("merkmal", value);
        assertEquals("rot", new String(value.array()));
    }

    @Test
    public void aLinkStaysALinkAlsoWithoutItsFile() throws Exception {
        Path folder = temporary.getRoot().toPath();
        Path link;
        try {
            link = Files.createSymbolicLink(folder.resolve("l.txt"), Path.of("sub/ziel.txt"));
        } catch (UnsupportedOperationException | IOException e) {
            Assume.assumeNoException(e); // Windows without the right to make links
            return;
        }
        Files.createDirectories(folder.resolve("sub"));
        write(link, "neu");
        assertTrue(Files.isSymbolicLink(link));
        assertEquals("neu", Files.readString(folder.resolve("sub/ziel.txt")));
        write(link, "wieder");
        assertTrue(Files.isSymbolicLink(link));
        assertEquals("wieder", Files.readString(folder.resolve("sub/ziel.txt")));
    }

    /** On a disk of its own with hardly any room, which needs a program of macOS. */
    @Test
    public void fullDiskLeavesTheOldText() throws Exception {
        Assume.assumeTrue(Files.exists(Path.of("/usr/bin/hdiutil")));
        Path image = temporary.getRoot().toPath().resolve("disk.dmg");
        Path place = temporary.newFolder("disk").toPath();
        run("hdiutil", "create", "-size", "5m", "-fs", "HFS+", "-volname", "klein", image.toString());
        run("hdiutil", "attach", "-nobrowse", "-mountpoint", place.toString(), image.toString());
        try {
            Path file = Files.writeString(place.resolve("a.txt"), "alt\n".repeat(500_000));
            Path other = Files.createLink(place.resolve("b.txt"), file);
            String old = Files.readString(file);
            assertThrows(file, "neuer Text\n".repeat(800_000));
            assertEquals(old, Files.readString(file));
            Files.delete(other); // and so by the usual way
            assertThrows(file, "neuer Text\n".repeat(800_000));
            assertEquals(old, Files.readString(file));
            try (var files = Files.list(place)) {
                assertFalse(files.anyMatch(one -> one.toString().endsWith(".part")));
            }
            write(file, "passt");
            assertEquals("passt", Files.readString(file));
        } finally {
            run("hdiutil", "detach", "-force", place.toString());
        }
    }

    private static void assertThrows(Path file, String text) {
        try {
            write(file, text);
        } catch (IOException e) {
            assertFalse(e.toString(), e instanceof Disk.Damaged);
            return;
        }
        throw new AssertionError("It had room");
    }
}
