package de.schliweb.notepadfx.ui;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * The files that macOS wants the app to open. They are not named at the start: macOS tells JavaFX,
 * and JavaFX only passes it on inside the process, meant for Java's older windows. This listens there.
 */
final class MacOpening {

    private static final int UTF_8 = 0x08000100;
    private static final int AT_ONCE = 4;

    private static final List<Path> early = new ArrayList<>();
    private static Consumer<List<Path>> open;

    private static MethodHandle value;
    private static MethodHandle read;
    private static MemorySegment key;

    private MacOpening() {}

    /** Where the files go, from now on and those that have come already. On JavaFX's thread. */
    static void to(Consumer<List<Path>> where) {
        open = where;
        if (!early.isEmpty()) {
            where.accept(List.copyOf(early));
            early.clear();
        }
    }

    @SuppressWarnings("restricted") // there is no way to this from Java
    static void listen() {
        if (!System.getProperty("os.name").startsWith("Mac")) {
            return;
        }
        try {
            Linker linker = Linker.nativeLinker();
            SymbolLookup library = SymbolLookup.libraryLookup(
                    "/System/Library/Frameworks/CoreFoundation.framework/CoreFoundation", Arena.global());
            ValueLayout pointer = ValueLayout.ADDRESS;
            ValueLayout number = ValueLayout.JAVA_LONG;
            MethodHandle text = linker.downcallHandle(
                    library.find("CFStringCreateWithCString").orElseThrow(),
                    FunctionDescriptor.of(pointer, pointer, pointer, ValueLayout.JAVA_INT));
            value = linker.downcallHandle(
                    library.find("CFDictionaryGetValue").orElseThrow(),
                    FunctionDescriptor.of(pointer, pointer, pointer));
            read = linker.downcallHandle(
                    library.find("CFStringGetCString").orElseThrow(),
                    FunctionDescriptor.of(
                            ValueLayout.JAVA_BYTE, pointer, pointer, number, ValueLayout.JAVA_INT));
            MethodHandle center = linker.downcallHandle(
                    library.find("CFNotificationCenterGetLocalCenter").orElseThrow(),
                    FunctionDescriptor.of(pointer));
            MethodHandle observe = linker.downcallHandle(
                    library.find("CFNotificationCenterAddObserver").orElseThrow(),
                    FunctionDescriptor.ofVoid(pointer, pointer, pointer, pointer, pointer, number));
            MemorySegment told = linker.upcallStub(
                    MethodHandles.lookup().findStatic(
                            MacOpening.class, "told",
                            MethodType.methodType(
                                    void.class, MemorySegment.class, MemorySegment.class,
                                    MemorySegment.class, MemorySegment.class, MemorySegment.class)),
                    FunctionDescriptor.ofVoid(pointer, pointer, pointer, pointer, pointer),
                    Arena.global());
            MemorySegment none = MemorySegment.NULL;
            // What is made here is needed as long as the app runs.
            key = (MemorySegment) text.invokeExact(none, Arena.global().allocateFrom("url"), UTF_8);
            MemorySegment name = (MemorySegment)
                    text.invokeExact(none, Arena.global().allocateFrom("AWTEmbeddedEvent"), UTF_8);
            observe.invokeExact(
                    (MemorySegment) center.invokeExact(), told, told, name, none, (long) AT_ONCE);
        } catch (Throwable e) {
            System.err.println("Cannot learn of files to open: " + e);
        }
    }

    /** Called by macOS, on JavaFX's thread. Nothing may be thrown: that would end the app. */
    private static void told(
            MemorySegment center, MemorySegment observer, MemorySegment name, MemorySegment from,
            MemorySegment about) {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment url = (MemorySegment) value.invokeExact(about, key);
            if (url.equals(MemorySegment.NULL)) {
                return;
            }
            MemorySegment bytes = arena.allocate(16 << 10);
            if ((byte) read.invokeExact(url, bytes, bytes.byteSize(), UTF_8) == 0) {
                return;
            }
            URI uri = URI.create(bytes.getString(0));
            if (!"file".equals(uri.getScheme())) {
                return;
            }
            Path file = Path.of(uri.getPath());
            if (open == null) {
                early.add(file);
            } else {
                open.accept(List.of(file));
            }
        } catch (Throwable e) {
            System.err.println("Cannot open what macOS named: " + e);
        }
    }
}
