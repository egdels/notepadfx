package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.Language;
import java.io.IOException;
import java.util.Set;

/**
 * Windows lets nobody but the person choose the app for a type. The installer names this app as one
 * to choose from, and here its page in the settings is opened.
 */
final class WindowsFileTypes extends FileTypes {

    @Override
    boolean isKnown() {
        try {
            return run("reg", "query", "HKCU\\Software\\RegisteredApplications", "/v", "NotepadFX") == 0;
        } catch (IOException e) {
            return false;
        }
    }

    private static int run(String... command) throws IOException {
        Process process =
                new ProcessBuilder(command)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .redirectError(ProcessBuilder.Redirect.DISCARD)
                        .start();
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
