package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.Language;
import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** Asks and tells macOS's Launch Services. */
final class MacFileTypes extends FileTypes {

    private static final int UTF_8 = 0x08000100;
    private static final int ALL_ROLES = -1;

    private final SymbolLookup library;
    private final MethodHandle create;
    private final MethodHandle read;
    private final MethodHandle release;
    private final MethodHandle type;
    private final MethodHandle app;
    private final MethodHandle setApp;

    @SuppressWarnings("restricted") // there is no way to this from Java
    MacFileTypes() {
        library = SymbolLookup.libraryLookup(
                "/System/Library/Frameworks/CoreServices.framework/CoreServices", Arena.global());
        ValueLayout pointer = ValueLayout.ADDRESS;
        ValueLayout number = ValueLayout.JAVA_INT;
        create = find("CFStringCreateWithCString",
                FunctionDescriptor.of(ValueLayout.ADDRESS, pointer, pointer, number));
        read = find("CFStringGetCString",
                FunctionDescriptor.of(
                        ValueLayout.JAVA_BYTE, pointer, pointer, ValueLayout.JAVA_LONG, number));
        release = find("CFRelease", FunctionDescriptor.ofVoid(pointer));
        type = find("UTTypeCreatePreferredIdentifierForTag",
                FunctionDescriptor.of(ValueLayout.ADDRESS, pointer, pointer, pointer));
        app = find("LSCopyDefaultRoleHandlerForContentType",
                FunctionDescriptor.of(ValueLayout.ADDRESS, pointer, number));
        setApp = find("LSSetDefaultRoleHandlerForContentType",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, pointer, number, pointer));
    }

    @SuppressWarnings("restricted")
    private MethodHandle find(String name, FunctionDescriptor kind) {
        return Linker.nativeLinker().downcallHandle(library.find(name).orElseThrow(), kind);
    }

    @Override
    String self() {
        return "de.schliweb.notepadfx";
    }

    @Override
    String other(String type) {
        return "com.apple.textedit";
    }

    @Override
    Set<String> types(Language language) throws IOException {
        Set<String> types = new TreeSet<>();
        for (String ending : language.opened()) {
            types.add(type(ending));
        }
        return types;
    }

    /** macOS has a name for every ending, if need be one it makes up from it. */
    String type(String ending) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment kind = text(arena, "public.filename-extension");
            MemorySegment tag = text(arena, ending);
            try {
                return taken((MemorySegment) type.invokeExact(kind, tag, MemorySegment.NULL));
            } finally {
                release.invokeExact(kind);
                release.invokeExact(tag);
            }
        } catch (Throwable e) {
            throw new IOException(e);
        }
    }

    @Override
    String app(String name) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment of = text(arena, name);
            try {
                String found = taken((MemorySegment) app.invokeExact(of, ALL_ROLES));
                return found == null ? null : found.toLowerCase(Locale.ROOT);
            } finally {
                release.invokeExact(of);
            }
        } catch (Throwable e) {
            throw new IOException(e);
        }
    }

    @Override
    void setApp(String name, String next) throws IOException {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment of = text(arena, name);
            MemorySegment to = text(arena, next);
            try {
                int wrong = (int) setApp.invokeExact(of, ALL_ROLES, to);
                if (wrong != 0) {
                    System.err.println("Cannot set the app for " + name + ": " + wrong);
                }
            } finally {
                release.invokeExact(of);
                release.invokeExact(to);
            }
        } catch (Throwable e) {
            throw new IOException(e);
        }
    }

    private MemorySegment text(Arena arena, String text) throws Throwable {
        return (MemorySegment)
                create.invokeExact(MemorySegment.NULL, arena.allocateFrom(text), UTF_8);
    }

    /** The text, which is given back to the system. */
    private String taken(MemorySegment text) throws Throwable {
        if (text.equals(MemorySegment.NULL)) {
            return null;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment bytes = arena.allocate(1024);
            byte fits = (byte) read.invokeExact(text, bytes, bytes.byteSize(), UTF_8);
            return fits == 0 ? null : bytes.getString(0);
        } finally {
            release.invokeExact(text);
        }
    }
}
