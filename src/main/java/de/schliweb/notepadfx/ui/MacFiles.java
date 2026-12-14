package de.schliweb.notepadfx.ui;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;

/**
 * What macOS knows about a file besides its content, such as tags and access lists. Java copies only
 * some of it.
 */
final class MacFiles {

    /** From copyfile.h: access lists and extended attributes. */
    private static final int ACL_AND_ATTRIBUTES = 1 | 1 << 2;

    private static final MethodHandle COPY = find();

    private MacFiles() {}

    @SuppressWarnings("restricted") // the only call to the system that is not Java's own
    private static MethodHandle find() {
        if (!System.getProperty("os.name").startsWith("Mac")) {
            return null;
        }
        try {
            Linker linker = Linker.nativeLinker();
            return linker.downcallHandle(
                    linker.defaultLookup().find("copyfile").orElseThrow(),
                    FunctionDescriptor.of(
                            ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        } catch (RuntimeException | LinkageError e) {
            System.err.println("Cannot copy access lists: " + e);
            return null;
        }
    }

    /** False if this is no Mac or it did not work. */
    static boolean copyAttributes(Path from, Path to) {
        if (COPY == null) {
            return false;
        }
        try (Arena arena = Arena.ofConfined()) {
            int done =
                    (int)
                            COPY.invokeExact(
                                    arena.allocateFrom(from.toString()),
                                    arena.allocateFrom(to.toString()), MemorySegment.NULL,
                                    ACL_AND_ATTRIBUTES);
            return done == 0;
        } catch (Throwable e) {
            System.err.println("Cannot copy access lists: " + e);
            return false;
        }
    }
}
