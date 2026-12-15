package de.schliweb.notepadfx.ui;

import de.schliweb.notepadfx.core.Language;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;

/** Which files the system opens with this app. */
abstract class FileTypes {

    /** Null if the app runs without having been packaged: then the system does not know it. */
    static final FileTypes HERE = here();

    private static FileTypes here() {
        String app = System.getProperty("jpackage.app-path");
        if (app == null) {
            return null;
        }
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        try {
            FileTypes found =
                    os.contains("mac") ? new MacFileTypes()
                            : os.contains("win") ? new WindowsFileTypes(app) : new LinuxFileTypes(app);
            return found.isKnown() ? found : null;
        } catch (RuntimeException | LinkageError e) {
            System.err.println("Cannot look at file types: " + e);
            return null;
        }
    }

    /** Whether the system knows the app. */
    boolean isKnown() {
        return true;
    }

    /** Whether an app may decide this, not only the person. */
    boolean canSet() {
        return true;
    }

    /** Where the person decides it. */
    Void showSettings() throws IOException {
        throw new UnsupportedOperationException();
    }

    /** This app's name for the system. */
    abstract String self();

    /** The system's names for the files of a language. */
    abstract Set<String> types(Language language) throws IOException;

    /** The app that opens files of this type, or null. */
    abstract String app(String type) throws IOException;

    abstract void setApp(String type, String app) throws IOException;

    /** Another app that can open this type, if nobody knows what did so before, or null. */
    abstract String other(String type) throws IOException;

    /** The languages whose files all open here. */
    Set<Language> ours() throws IOException {
        Set<Language> ours = EnumSet.noneOf(Language.class);
        for (Language one : Language.values()) {
            boolean all = true;
            for (String type : types(one)) {
                all &= self().equals(app(type));
            }
            if (all) {
                ours.add(one);
            }
        }
        return ours;
    }

    /**
     * Files of the {@code chosen} languages open here from now on, the others where they did before,
     * which is kept in the file {@code kept}. Returns what did not work.
     */
    List<String> set(Set<Language> chosen, Path kept) throws IOException {
        Properties before = new Properties();
        Settings.load(kept, before);
        for (Language one : chosen) {
            for (String type : types(one)) {
                String app = app(type);
                if (app != null && !app.equals(self())) {
                    before.setProperty(type, app);
                }
            }
        }
        Settings.save(kept, before, true); // first: afterwards nobody knows it any more
        List<String> left = new ArrayList<>();
        for (Language one : Language.values()) {
            boolean here = chosen.contains(one);
            boolean done = true;
            for (String type : types(one)) {
                if (here == self().equals(app(type))) {
                    continue;
                }
                String next = here ? self() : before.getProperty(type);
                if (next == null) {
                    next = other(type);
                }
                if (next == null) { // then it stays with the only one
                    continue;
                }
                setApp(type, next);
                done &= here == self().equals(app(type));
            }
            if (!done) {
                left.add(one.label);
            }
        }
        return left;
    }
}
