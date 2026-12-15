package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.Language;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

/**
 * Windows lets nobody but the person choose the app for a type. The installer names this app as one
 * to choose from, and here its page in the settings is opened. A copy that was only unpacked names
 * itself first, for this person only, with the same entries as the installer.
 */
final class WindowsFileTypes extends FileTypes {

    private static final String CLASSES = "HKEY_CURRENT_USER\\Software\\Classes\\";
    private static final String CAPABILITIES = "Software\\Schliweb\\NotepadFX\\Capabilities";

    private final Path app;

    WindowsFileTypes(String app) {
        this.app = Path.of(app);
    }

    /** The name of the entry for the files of a language, as the installer has it. */
    static String id(Language language) {
        return "NotepadFX." + language.label.replace(" ", "");
    }

    /** How the system starts the app with a file. */
    String command() {
        return "\"" + app + "\" \"%1\"";
    }

    /** Whether the system starts this very app with the files. */
    private boolean isNamed() throws IOException {
        Process process =
                new ProcessBuilder(
                                "reg", "query",
                                CLASSES + id(Language.PLAIN) + "\\shell\\open\\command", "/ve")
                        .redirectErrorStream(true)
                        .start();
        String said = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return waitFor(process) == 0
                && said.toLowerCase(java.util.Locale.ROOT)
                        .contains(command().toLowerCase(java.util.Locale.ROOT));
    }

    /** The entries of the installer, for where the app is now. */
    String entries() {
        StringBuilder all = new StringBuilder("Windows Registry Editor Version 5.00\r\n");
        String icon = app + ",0";
        StringBuilder types = new StringBuilder();
        for (Language language : Language.values()) {
            String id = id(language);
            key(all, CLASSES + id).append(value("@", language.label));
            key(all, CLASSES + id + "\\DefaultIcon").append(value("@", icon));
            key(all, CLASSES + id + "\\shell\\open\\command").append(value("@", command()));
            for (String ending : language.opened()) {
                key(all, CLASSES + "." + ending + "\\OpenWithProgids").append(value(id, ""));
                types.append(value("." + ending, id));
            }
        }
        key(all, "HKEY_CURRENT_USER\\" + CAPABILITIES)
                .append(value("ApplicationName", "NotepadFX"))
                .append(value("ApplicationDescription", "Text editor"));
        key(all, "HKEY_CURRENT_USER\\" + CAPABILITIES + "\\FileAssociations").append(types);
        key(all, "HKEY_CURRENT_USER\\Software\\RegisteredApplications")
                .append(value("NotepadFX", CAPABILITIES));
        return all.toString();
    }

    private static StringBuilder key(StringBuilder all, String key) {
        return all.append("\r\n[").append(key).append("]\r\n");
    }

    private static String value(String name, String value) {
        return (name.equals("@") ? "@" : quoted(name)) + "=" + quoted(value) + "\r\n";
    }

    private static String quoted(String text) {
        return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private void name() throws IOException {
        Path file = Files.createTempFile("notepadfx", ".reg");
        try {
            // With its mark, so that also a folder with umlauts in its name comes through.
            Files.writeString(file, "﻿" + entries(), StandardCharsets.UTF_16LE);
            if (run("reg", "import", file.toString()) != 0) {
                throw new IOException("reg import " + file);
            }
        } finally {
            Files.deleteIfExists(file);
        }
    }

    private static int run(String... command) throws IOException {
        Process process =
                new ProcessBuilder(command)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();
        return waitFor(process);
    }

    private static int waitFor(Process process) throws IOException {
        try {
            return process.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException(e);
        }
    }

    @Override
    boolean canSet() {
        return false;
    }

    @Override
    Void showSettings() throws IOException {
        if (!isNamed()) { // unpacked only, or moved since
            name();
        }
        run("rundll32", "url.dll,FileProtocolHandler",
                "ms-settings:defaultapps?registeredAppUser=NotepadFX");
        return null;
    }

    @Override
    String self() {
        throw new UnsupportedOperationException();
    }

    @Override
    String other(String type) {
        throw new UnsupportedOperationException();
    }

    @Override
    Set<String> types(Language language) {
        throw new UnsupportedOperationException();
    }

    @Override
    String app(String type) {
        throw new UnsupportedOperationException();
    }

    @Override
    void setApp(String type, String app) {
        throw new UnsupportedOperationException();
    }
}
