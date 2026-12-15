package de.schliweb.notepadfx.ui;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.List;

/** What Windows knows about a file and Java does not tell: how many names it has, and which it is. */
final class WindowsFiles {

    private static final int SHARE_ALL = 1 | 2 | 4;
    private static final int OPEN_EXISTING = 3;
    private static final int BACKUP_SEMANTICS = 0x02000000; // also for folders
    /** In BY_HANDLE_FILE_INFORMATION, after attributes, three times and three numbers. */
    private static final long VOLUME = 28;
    private static final long LINKS = 40;
    private static final long INDEX = 44;
    private static final long INFORMATION = 52;

    private static final MethodHandle OPEN;
    private static final MethodHandle INFO;
    private static final MethodHandle CLOSE;

    static {
        MethodHandle open = null;
        MethodHandle info = null;
        MethodHandle close = null;
        if (System.getProperty("os.name").startsWith("Windows")) {
            try {
                Linker linker = Linker.nativeLinker();
                SymbolLookup kernel = kernel();
                open = handle(linker, kernel, "CreateFileW", FunctionDescriptor.of(
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT,
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
                info = handle(linker, kernel, "GetFileInformationByHandle", FunctionDescriptor.of(
                        ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                close = handle(linker, kernel, "CloseHandle",
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
            } catch (RuntimeException | LinkageError e) {
                System.err.println("Cannot ask Windows about files: " + e);
                open = null;
            }
        }
        OPEN = open;
        INFO = info;
        CLOSE = close;
    }

    private WindowsFiles() {}

    @SuppressWarnings("restricted") // the system's own library
    private static SymbolLookup kernel() {
        return SymbolLookup.libraryLookup("kernel32", Arena.global());
    }

    @SuppressWarnings("restricted") // calls to the system that Java has no way for
    private static MethodHandle handle(
            Linker linker, SymbolLookup lookup, String name, FunctionDescriptor descriptor) {
        return linker.downcallHandle(lookup.find(name).orElseThrow(), descriptor);
    }

    /** How many names the file has; 0 if this is no Windows or it cannot be told. */
    static int links(Path file) {
        MemorySegment information = information(file);
        return information == null ? 0 : information.get(ValueLayout.JAVA_INT, LINKS);
    }

    /** Which file it is, whatever its name, as Java tells elsewhere; null if it cannot be told. */
    static Object key(Path file) {
        MemorySegment information = information(file);
        return information == null
                ? null
                : List.of(
                        information.get(ValueLayout.JAVA_INT, VOLUME),
                        information.get(ValueLayout.JAVA_INT, INDEX),
                        information.get(ValueLayout.JAVA_INT, INDEX + 4));
    }

    private static MemorySegment information(Path file) {
        if (OPEN == null) {
            return null;
        }
        try (Arena arena = Arena.ofConfined()) {
            String name = file.toAbsolutePath() + "\0";
            MemorySegment wide = arena.allocate((long) name.length() * 2);
            for (int i = 0; i < name.length(); i++) {
                wide.setAtIndex(ValueLayout.JAVA_CHAR, i, name.charAt(i));
            }
            MemorySegment handle =
                    (MemorySegment) OPEN.invokeExact(
                            wide, 0, SHARE_ALL, MemorySegment.NULL, OPEN_EXISTING,
                            BACKUP_SEMANTICS, MemorySegment.NULL);
            if (handle.address() == -1L || handle.address() == 0) {
                return null;
            }
            try {
                MemorySegment information = Arena.ofAuto().allocate(INFORMATION, 4);
                int done = (int) INFO.invokeExact(handle, information);
                return done == 0 ? null : information;
            } finally {
                int closed = (int) CLOSE.invokeExact(handle);
                assert closed != 0;
            }
        } catch (Throwable e) {
            System.err.println("Cannot ask Windows about " + file + ": " + e);
            return null;
        }
    }
}
