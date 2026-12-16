package de.schliweb.notepadfx.ui;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;

/**
 * What Linux keeps about a file in its extended attributes: access lists, the SELinux label and
 * the like. Java reads only those of the person, user.*, so the others are copied by the system.
 */
final class LinuxFiles {

    private static final MethodHandle LIST;
    private static final MethodHandle GET;
    private static final MethodHandle SET;

    static {
        MethodHandle[] found = find();
        LIST = found[0];
        GET = found[1];
        SET = found[2];
    }

    private LinuxFiles() {}

    @SuppressWarnings("restricted") // calls to the system, as in MacFiles
    private static MethodHandle[] find() {
        MethodHandle[] none = new MethodHandle[3];
        if (!System.getProperty("os.name").startsWith("Linux")) {
            return none;
        }
        try {
            Linker linker = Linker.nativeLinker();
            var lookup = linker.defaultLookup();
            return new MethodHandle[] {
                // ssize_t listxattr(const char *path, char *list, size_t size)
                linker.downcallHandle(
                        lookup.find("listxattr").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                                ValueLayout.JAVA_LONG)),
                // ssize_t getxattr(const char *path, const char *name, void *value, size_t size)
                linker.downcallHandle(
                        lookup.find("getxattr").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.JAVA_LONG, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS, ValueLayout.JAVA_LONG)),
                // int setxattr(const char *path, const char *name, const void *value, size_t size,
                //              int flags)
                linker.downcallHandle(
                        lookup.find("setxattr").orElseThrow(),
                        FunctionDescriptor.of(
                                ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                                ValueLayout.ADDRESS, ValueLayout.JAVA_LONG, ValueLayout.JAVA_INT))
            };
        } catch (RuntimeException | LinkageError e) {
            System.err.println("Cannot copy extended attributes: " + e);
            return none;
        }
    }

    /**
     * Copies every extended attribute the file has. False if one could not be copied: then the file
     * is written into itself, which keeps them all. True on other systems, which have none of these.
     */
    static boolean copyAttributes(Path from, Path to) {
        if (LIST == null) {
            return true;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment source = arena.allocateFrom(from.toString());
            MemorySegment target = arena.allocateFrom(to.toString());
            long size = (long) LIST.invokeExact(source, MemorySegment.NULL, 0L);
            if (size <= 0) {
                return true; // none, or a file system without them
            }
            MemorySegment names = arena.allocate(size);
            size = (long) LIST.invokeExact(source, names, size);
            if (size < 0) {
                return false; // changed meanwhile
            }
            for (long at = 0; at < size; ) {
                MemorySegment name = names.asSlice(at);
                long end = at;
                while (end < size && names.get(ValueLayout.JAVA_BYTE, end) != 0) {
                    end++;
                }
                at = end + 1; // the names end with a zero each
                long length = (long) GET.invokeExact(source, name, MemorySegment.NULL, 0L);
                if (length < 0) {
                    return false;
                }
                MemorySegment value = arena.allocate(Math.max(1, length));
                length = (long) GET.invokeExact(source, name, value, length);
                if (length < 0 || (int) SET.invokeExact(target, name, value, length, 0) != 0) {
                    return false;
                }
            }
            return true;
        } catch (Throwable e) {
            System.err.println("Cannot copy extended attributes: " + e);
            return false;
        }
    }
}
