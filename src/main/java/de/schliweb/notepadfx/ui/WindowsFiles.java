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
    private static final MethodHandle COMMAND_LINE;
    private static final MethodHandle SPLIT;
    private static final MethodHandle FREE;

    static {
        MethodHandle open = null;
        MethodHandle info = null;
        MethodHandle close = null;
        MethodHandle commandLine = null;
        MethodHandle split = null;
        MethodHandle free = null;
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
                commandLine = handle(linker, kernel, "GetCommandLineW",
                        FunctionDescriptor.of(ValueLayout.ADDRESS));
                free = handle(linker, kernel, "LocalFree",
                        FunctionDescriptor.of(ValueLayout.ADDRESS, ValueLayout.ADDRESS));
                split = handle(linker, shell(), "CommandLineToArgvW", FunctionDescriptor.of(
                        ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            } catch (RuntimeException | LinkageError e) {
                System.err.println("Cannot ask Windows about files: " + e);
                open = null;
            }
        }
        OPEN = open;
        INFO = info;
        CLOSE = close;
        COMMAND_LINE = commandLine;
        SPLIT = split;
        FREE = free;
    }

    private WindowsFiles() {}

    @SuppressWarnings("restricted") // the system's own library
    private static SymbolLookup kernel() {
        return SymbolLookup.libraryLookup("kernel32", Arena.global());
    }

    @SuppressWarnings("restricted") // the system's own library
    private static SymbolLookup shell() {
        return SymbolLookup.libraryLookup("shell32", Arena.global());
    }

    /**
     * The names of the files to open as they were given. Java reads them in the old code page of
     * Windows, where a name such as 日本.txt becomes ??.txt: then they are read once more from the
     * command line as Windows keeps it, whose last ones they are.
     */
    @SuppressWarnings("restricted") // what Windows hands back has a size Java cannot know
    static String[] arguments(String[] given) {
        if (SPLIT == null || java.util.Arrays.stream(given).noneMatch(one -> one.indexOf('?') >= 0)) {
            return given;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment line = (MemorySegment) COMMAND_LINE.invokeExact();
            MemorySegment count = arena.allocate(ValueLayout.JAVA_INT);
            MemorySegment all = (MemorySegment) SPLIT.invokeExact(line, count);
            if (all.equals(MemorySegment.NULL)) {
                return given;
            }
            try {
                int size = count.get(ValueLayout.JAVA_INT, 0);
                if (size < given.length) {
                    return given;
                }
                all = all.reinterpret(size * ValueLayout.ADDRESS.byteSize());
                String[] real = new String[given.length];
                for (int i = 0; i < given.length; i++) {
                    real[i] = all.getAtIndex(ValueLayout.ADDRESS, size - given.length + i)
                            .reinterpret(Long.MAX_VALUE)
                            .getString(0, java.nio.charset.StandardCharsets.UTF_16LE);
                    if (!same(given[i], real[i])) {
                        return given; // not the ones meant
                    }
                }
                return real;
            } finally {
                MemorySegment unused = (MemorySegment) FREE.invokeExact(all);
            }
        } catch (Throwable e) {
            System.err.println("Cannot read the command line: " + e);
            return given;
        }
    }

    /** Whether {@code given} is {@code real} with a ? for each character the code page has not. */
    static boolean same(String given, String real) {
        // A character outside the 16 bits may become one ? or two.
        return same(given.codePoints().toArray(), real.codePoints().toArray())
                || same(given.chars().toArray(), real.chars().toArray());
    }

    private static boolean same(int[] a, int[] b) {
        if (a.length != b.length) {
            return false;
        }
        for (int i = 0; i < a.length; i++) {
            if (a[i] != b[i] && a[i] != '?') {
                return false;
            }
        }
        return true;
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
