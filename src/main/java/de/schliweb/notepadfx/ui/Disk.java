package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.Cancel;
import de.schliweb.notepadfx.core.Encoding;
import de.schliweb.notepadfx.core.Eol;
import de.schliweb.notepadfx.core.Snapshot;
import de.schliweb.notepadfx.core.TextFile;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileSystemException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.DosFileAttributeView;
import java.nio.file.attribute.DosFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserDefinedFileAttributeView;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** Reads and writes files. */
final class Disk {

    private static final boolean POSIX =
            FileSystems.getDefault().supportedFileAttributeViews().contains("posix");

    /** How many files are being written to directly, which must not be stopped halfway. */
    static final AtomicInteger IN_PLACE = new AtomicInteger();

    private Disk() {}

    /** Tells whether a file is still the one that was read. */
    record Stamp(FileTime time, long size) {

        /** There was no file. Never the same as that of a file. */
        static final Stamp NONE = new Stamp(FileTime.fromMillis(0), -1);

        static Stamp of(Path file) {
            try {
                BasicFileAttributes now = Files.readAttributes(file, BasicFileAttributes.class);
                return new Stamp(now.lastModifiedTime(), now.size());
            } catch (IOException e) {
                return NONE;
            }
        }
    }

    /** A file that could be written only in part. What was in it before is gone. */
    static final class Damaged extends IOException {
        private static final long serialVersionUID = 1;
        final transient Path file;

        Damaged(Path file, Throwable cause) {
            super(file.toString(), cause);
            this.file = file;
        }
    }

    /** The one true name of a file, whatever links or spelling led to it. */
    static Path real(Path file) {
        try {
            return file.toRealPath();
        } catch (IOException e) {
            return file.toAbsolutePath().normalize();
        }
    }

    static TextFile read(Path file, Encoding wanted, Cancel cancel, TextFile.Progress progress)
            throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return TextFile.read(in, Files.size(file), wanted, cancel, progress);
        }
    }

    /** Whether the file begins like one that holds no text. Huge films need not be read for that. */
    static boolean looksBinary(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return TextFile.isBinary(in.readNBytes(64 << 10));
        }
    }

    /**
     * Writes a new file beside the old one and puts it in its place, so that a full disk or a crash
     * cannot leave half a text. Where that would change more than the text (a link with a second
     * name, another owner, a folder that takes no new files), it is written into the file itself.
     */
    static Stamp write(
            Path file, Snapshot text, Encoding encoding, Eol eol, boolean anyway, Cancel cancel,
            TextFile.Progress progress)
            throws IOException {
        Path target = file.toAbsolutePath();
        // A link stays a link, also one whose file is not there yet: that file is written.
        for (int i = 0; i < 40 && Files.isSymbolicLink(target); i++) {
            target = target.resolveSibling(Files.readSymbolicLink(target)).normalize();
        }
        target = Files.exists(target) ? target.toRealPath() : target;
        if (!encoding.isUtf8() && !anyway) {
            // So that a character missing in the encoding is noticed before anything is written.
            TextFile.write(
                    text, encoding, eol, false, OutputStream.nullOutputStream(), cancel,
                    share -> progress.at(share / 2));
        }
        Content content = out -> TextFile.write(text, encoding, eol, anyway, out, cancel, progress);
        Path part = beside(target);
        if (part != null) {
            try {
                try (FileChannel channel =
                        FileChannel.open(
                                part, StandardOpenOption.WRITE,
                                StandardOpenOption.TRUNCATE_EXISTING)) {
                    write(channel, content);
                }
                if (Files.exists(target)) {
                    keepCreation(target, part);
                }
                if (exchanged(part, target)) {
                    return Stamp.of(target);
                }
            } finally {
                delete(part);
            }
        }
        cancel.check();
        IN_PLACE.incrementAndGet();
        try {
            Cancel never = new Cancel(); // now it must not be stopped halfway
            into(target, out -> TextFile.write(text, encoding, eol, anyway, out, never, progress));
        } finally {
            IN_PLACE.decrementAndGet();
        }
        return Stamp.of(target);
    }

    /** What is to be written. */
    interface Content {
        void to(OutputStream out) throws IOException;
    }

    private static void write(FileChannel channel, Content content) throws IOException {
        OutputStream out = new BufferedOutputStream(Channels.newOutputStream(channel), 1 << 16);
        content.to(out);
        out.flush();
        channel.force(true);
    }

    /** Puts {@code part} in the place of {@code target}. False if the system does not let it. */
    private static boolean exchanged(Path part, Path target) throws IOException {
        try {
            Files.move(
                    part, target, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(part, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (FileSystemException e) {
            return false;
        }
        return true;
    }

    /** Up to this size a file is read before it is written to, to put it back if that fails. */
    private static final int SMALL = 64 << 20;

    /**
     * Writes into a file that is there. First it is made long enough, so that a full disk shows
     * before anything in it is changed.
     */
    private static void into(Path target, Content content) throws IOException {
        long[] size = {0};
        content.to(
                new OutputStream() {
                    @Override
                    public void write(int b) {
                        size[0]++;
                    }

                    @Override
                    public void write(byte[] b, int from, int length) {
                        size[0] += length;
                    }
                });
        byte[] old =
                Files.exists(target) && Files.size(target) <= SMALL
                        ? Files.readAllBytes(target)
                        : null;
        try (FileChannel channel =
                FileChannel.open(target, StandardOpenOption.WRITE, StandardOpenOption.CREATE)) {
            long before = channel.size();
            try {
                ByteBuffer zeros = ByteBuffer.allocate(1 << 20);
                for (long at = before; at < size[0]; ) {
                    zeros.clear().limit((int) Math.min(zeros.capacity(), size[0] - at));
                    at += channel.write(zeros, at);
                }
                if (size[0] > before) {
                    channel.force(true);
                }
            } catch (IOException e) {
                channel.truncate(before);
                throw e;
            }
            try {
                channel.position(0);
                write(channel, content);
                channel.truncate(size[0]);
                channel.force(true);
            } catch (IOException | RuntimeException | Error e) {
                try {
                    if (old == null) {
                        throw new Damaged(target, e);
                    }
                    channel.position(0);
                    write(channel, out -> out.write(old));
                    channel.truncate(old.length);
                } catch (Damaged damaged) {
                    throw damaged;
                } catch (IOException again) {
                    throw new Damaged(target, again);
                }
                throw e;
            }
        }
    }

    /**
     * An empty file with everything the system knows about {@code target} besides its text: rights,
     * marks of the file manager and the like. Null if it has to be written itself.
     */
    private static Path beside(Path target) {
        Path part = null;
        try {
            part = Files.createTempFile(target.getParent(), ".notepadfx", ".part");
            if (!Files.exists(target)) {
                Files.delete(part); // a new file gets the usual rights
                return Files.createFile(part);
            }
            boolean fits = Files.isWritable(target);
            PosixFileAttributes old = null;
            if (fits && POSIX) {
                old = Files.readAttributes(
                        target, PosixFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                Object names = Files.getAttribute(target, "unix:nlink");
                fits = old.owner().equals(Files.getOwner(part)) && ((Number) names).intValue() == 1;
            } else if (fits && !POSIX) {
                fits = WindowsFiles.links(target) <= 1; // 0: cannot be told, which is rare
            }
            if (fits && !MacFiles.copyAttributes(target, part)) {
                fits = copyAttributes(target, part);
            }
            if (fits && old != null) {
                var view = Files.getFileAttributeView(part, PosixFileAttributeView.class);
                if (!old.group().equals(view.readAttributes().group())) {
                    view.setGroup(old.group());
                }
                view.setPermissions(old.permissions());
            }
            if (fits) {
                return part;
            }
        } catch (IOException | UnsupportedOperationException | IllegalArgumentException e) {
            // Then it is written into the file itself.
        }
        delete(part);
        return null;
    }

    /**
     * What else the system knows about a file, without its text: copying the file and then emptying
     * it would take long for a large one, and twice its room on the disk. False if not all of it
     * could be copied.
     */
    static boolean copyAttributes(Path from, Path to) throws IOException {
        if (!LinuxFiles.copyAttributes(from, to)) {
            return false;
        }
        var user = Files.getFileAttributeView(from, UserDefinedFileAttributeView.class);
        if (user != null) {
            var into = Files.getFileAttributeView(to, UserDefinedFileAttributeView.class);
            for (String name : user.list()) {
                ByteBuffer value = ByteBuffer.allocate(user.size(name));
                user.read(name, value);
                into.write(name, value.flip());
            }
        }
        if (!POSIX) {
            DosFileAttributes dos = Files.readAttributes(from, DosFileAttributes.class);
            var view = Files.getFileAttributeView(to, DosFileAttributeView.class);
            view.setHidden(dos.isHidden());
            view.setSystem(dos.isSystem());
            view.setArchive(dos.isArchive());
            var acl = Files.getFileAttributeView(from, AclFileAttributeView.class);
            if (acl != null) {
                Files.getFileAttributeView(to, AclFileAttributeView.class).setAcl(acl.getAcl());
            }
        }
        return true;
    }

    private static void keepCreation(Path target, Path part) {
        try {
            FileTime created =
                    Files.readAttributes(target, BasicFileAttributes.class).creationTime();
            Files.getFileAttributeView(part, BasicFileAttributeView.class)
                    .setTimes(null, null, created);
        } catch (IOException e) {
            // Not every system has such a time.
        }
    }

    private static void delete(Path part) {
        if (part != null) {
            try {
                Files.deleteIfExists(part);
            } catch (IOException e) {
                System.err.println("Cannot delete " + part + ": " + e);
            }
        }
    }

    /** A folder only for this person: there are copies of texts that others must not read. */
    static void ownFolder(Path folder) throws IOException {
        Files.createDirectories(folder);
        if (POSIX) {
            try {
                Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"));
            } catch (IOException e) {
                System.err.println("Cannot protect " + folder + ": " + e);
            }
        }
    }

    /**
     * Writes a file of the app's own, for this person only: whole or not at all. With {@code sure} it
     * is on the disk afterwards, even if the computer goes off.
     */
    static void put(Path file, boolean sure, Content content) throws IOException {
        Path part = file.resolveSibling(file.getFileName() + ".part");
        Files.deleteIfExists(part);
        FileAttribute<?>[] rights =
                POSIX
                        ? new FileAttribute<?>[] {
                            PosixFilePermissions.asFileAttribute(
                                    PosixFilePermissions.fromString("rw-------"))
                        }
                        : new FileAttribute<?>[0];
        try {
            try (FileChannel channel =
                    FileChannel.open(
                            part,
                            Set.of(StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW),
                            rights)) {
                OutputStream out =
                        new BufferedOutputStream(Channels.newOutputStream(channel), 1 << 16);
                content.to(out);
                out.flush();
                if (sure) {
                    channel.force(true);
                }
            }
            Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            delete(part);
        }
    }

    /** Makes sure that new names in a folder are on the disk. */
    static void sync(Path folder) {
        if (POSIX) {
            try (FileChannel channel = FileChannel.open(folder, StandardOpenOption.READ)) {
                channel.force(true);
            } catch (IOException e) {
                // Not every file system can do that.
            }
        }
    }
}
