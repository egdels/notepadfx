package de.schliweb.notepadfx.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import de.schliweb.notepadfx.core.Language;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

/** Choosing the files that open with a double click. */
public class FileTypesTest extends Trial {

    /** A system that only remembers. */
    private static class System extends FileTypes {
        final Map<String, String> apps = new HashMap<>(Map.of("json", "other", "css", "browser", "html", "browser"));

        @Override
        String self() {
            return "me";
        }

        @Override
        String other(String type) {
            return "simple";
        }

        @Override
        Set<String> types(Language language) {
            return Set.copyOf(language.opened());
        }

        @Override
        String app(String type) {
            return apps.get(type);
        }

        @Override
        void setApp(String type, String app) {
            if (!type.equals("html")) { // as on macOS
                apps.put(type, app);
            }
        }
    }

    @Test
    public void takesAndGivesBack() throws Exception {
        System system = new System();
        Path kept = folder.resolve("kept.properties");
        assertEquals(Set.of(), system.ours());
        assertEquals(List.of("HTML"), system.set(EnumSet.allOf(Language.class), kept));
        assertEquals(EnumSet.complementOf(EnumSet.of(Language.HTML)), system.ours());
        assertEquals("browser", system.app("html"));

        // Asked again, it still knows what was there at first.
        system.set(EnumSet.allOf(Language.class), kept);
        assertEquals(List.of(), system.set(EnumSet.of(Language.CSS), kept));
        assertEquals(Set.of(Language.CSS), system.ours());
        assertEquals("other", system.app("json"));
        assertEquals("simple", system.app("yaml"));
        assertEquals("me", system.app("css"));
    }

    @Test
    public void filesThatADoubleClickStartsAreLeftAlone() {
        assertFalse(Language.SHELL.opened().contains("command"));
        assertTrue(Language.SHELL.opened().contains("sh"));
        assertEquals(Language.SHELL, Language.of("x.command", ""));
    }

    @Test
    public void readsTheDesktopsList() throws Exception {
        Path list = folder.resolve("globs2");
        Files.writeString(list, "# this\n50:text/css:*.css\n50:text/plain:*.txt\n50:video/mp2t:*.ts\n"
                + "50:text/vnd.trolltech.linguist:*.ts\n40:text/x-old:*.css\n50:text/x-makefile:makefile\n");
        FileTypes linux = new LinuxFileTypes(list, List.of(list, folder.resolve("missing")),
                folder.resolve("apps"));
        assertNull(linux.other("text/css"));
        Files.writeString(folder.resolve("apps"), "text/css=notepadfx-NotepadFX.desktop;web.desktop;\n"
                + "text/plain=simple.desktop;\n");
        assertEquals("web.desktop", linux.other("text/css"));
        assertEquals("simple.desktop", linux.other("text/html"));
        assertEquals(Set.of("text/css"), linux.types(Language.CSS));
        assertEquals(Set.of("text/plain"), linux.types(Language.PLAIN));
        assertEquals(Set.of("text/vnd.trolltech.linguist"), linux.types(Language.JAVASCRIPT));
    }

    @Test
    public void dialog() {
        run(() -> {
            FileTypesDialog dialog = new FileTypesDialog(EnumSet.allOf(Language.class));
            assertTrue(dialog.all.isSelected());
            dialog.boxes.get(2).fire();
            assertTrue(dialog.all.isIndeterminate());
            picture("filetypes", dialog.getDialogPane().snapshot(null, null));
            assertEquals(EnumSet.complementOf(EnumSet.of(Language.HTML)), dialog.chosen());
            dialog.all.fire();
            assertEquals(EnumSet.allOf(Language.class), dialog.chosen());
            dialog.all.fire();
            assertEquals(Set.of(), dialog.chosen());
        });
    }

    @Test
    public void anUnpackedWindowsCopyNamesItselfAsTheInstallerWould() {
        String all = new WindowsFileTypes("C:\\Users\\Jürgen\\NotepadFX\\NotepadFX.exe").entries();
        assertTrue(all.startsWith("Windows Registry Editor Version 5.00\r\n"));
        String command = "@=\"\\\"C:\\\\Users\\\\Jürgen\\\\NotepadFX\\\\NotepadFX.exe\\\" \\\"%1\\\"\"";
        assertTrue(all, all.contains(
                "[HKEY_CURRENT_USER\\Software\\Classes\\NotepadFX.Text\\shell\\open\\command]\r\n"
                        + command + "\r\n"));
        assertTrue(all.contains(
                "[HKEY_CURRENT_USER\\Software\\Classes\\.json\\OpenWithProgids]\r\n\"NotepadFX.JSON\"=\"\"\r\n"));
        assertTrue(all.contains("\".yaml\"=\"NotepadFX.YAML\"\r\n"));
        assertTrue(all.contains("[HKEY_CURRENT_USER\\Software\\RegisteredApplications]\r\n"
                + "\"NotepadFX\"=\"Software\\\\Schliweb\\\\NotepadFX\\\\Capabilities\"\r\n"));
        assertFalse("started, not opened", all.contains(".desktop"));
        assertFalse(all.contains(".command\\"));
    }
}
