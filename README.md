# NotepadFX

A text editor for Windows, Linux and macOS. It does a few things, and those well: search and replace,
comparing, highlighting, formatting JSON and XML, working on lines, and encodings. Also with files of a
gigabyte. GPLv3.

## What it does

- **Search and replace:** plain, with `\n` and `\t`, or with regular expressions. While you type, all
  matches are marked and counted, the first one from the caret on is selected and framed, and for an expression its groups and the result of the replacement are
  shown before anything is changed. `$1`, `${name}`, `\U…\E`, `\L…\E`, `\u`, `\l`. In the text, the
  selection, all open texts or a folder. The selection stays the one you made, also while you go from match
  to match. An expression that would run forever can be stopped.
- **Compare:** two texts side by side, or a text with its saved state. Changed words are marked, and a
  difference can be taken over to the other side.
- **Lines:** sort (by letters, as in a dictionary, by number), remove duplicates or empty ones, trim,
  duplicate, move, join. On the selected lines, or on all if nothing is selected. One line
  alone cannot be sorted: then all are.
- **JSON, XML and HTML:** format and minify, also just a selected part of a line. Numbers, the order of the
  keys and the text between the tags stay as they are. If the text is faulty, the app goes to the place,
  says what is wrong, and changes nothing.
- **Encodings:** recognised when opening, "read again as" and "convert to" in the menu and in the status bar. If a
  character does not exist in the chosen encoding, the app asks before writing. Line endings as well.
- **Highlighting:** Java, JSON, XML, HTML, CSS, JavaScript, Python, SQL, shell, YAML, properties, INI,
  Markdown.
- **Watching a file (tail -f):** View › Watch File, or the eye in the status bar. What others add to the file
  appears at the end, as long as the caret is there; whoever clicks further up stays there. Meanwhile the
  text cannot be changed. Only what was added is read, so a log of gigabytes is followed as quickly as a
  small one. If the file is emptied or replaced (log rotation), it is read anew.
- **Nothing gets lost:** what is not saved is there again at the next start. Files are written beside the
  old one first, which they then replace; rights, tags and the date of creation stay. If another program changes an open file, the app says so.

Deliberately not there: several carets, column selection, macros, plugins.

## Rules

- No library but JavaFX, for the window. JavaFX's text area is still marked as unfinished
  ("incubator") there, so its version is fixed.
- No network: no updates, no telemetry.

## Limits

- The whole text is in memory: as much as the file has, plus 8 bytes a line.
- Of a line, the first million characters are shown. Searching, changing and saving apply to all of it.
- Undoing is limited by memory (an eighth of what the app may use), but the last five steps are always there.
- For an expression that can match a line end, the first million matches are marked. All are counted,
  listed (up to 10,000) and replaced.
- In a comparison, the first 100,000 characters of a line are shown.
- Which app opens a file on a double click is chosen under File › Default App for Files. Two systems keep
  part of it to themselves: macOS for web pages (.html; there with ⌘I in the Finder), and Windows for
  everything (the app opens the page in the settings).
- `.command` and `.desktop` files are never claimed: a double click has to go on starting them.
- A watched file is looked at twice a second. If it is changed somewhere other than at its end without
  becoming shorter, only the end is read. Watching ends with the app; it is not remembered for the next start.
- An expression that can match a line end needs the text as one piece, which works up to about a
  gigabyte. All others have no such limit.

## Packages

Each brings its own Java, except the last kind.

| System | To install | To unpack, nothing to install |
|---|---|---|
| Windows | `NotepadFX-…-windows-x86_64.msi` | `NotepadFX-…-windows-x86_64.zip`: start `NotepadFX.exe`, or `NotepadFX.bat` where .exe files of unknown origin may not be started |
| macOS | `NotepadFX-…-macos-arm64.dmg` (Apple silicon), `…-macos-x86_64.dmg` (Intel) | – |
| Linux | `notepadfx_…_amd64.deb`, `…_arm64.deb` | `NotepadFX-…-linux-x86_64.tar.gz`, `…-linux-arm64.tar.gz`: start `NotepadFX/bin/NotepadFX` |

For a Java 25 or newer of one's own there is `NotepadFX-…-jar-<system>.zip`: the app's .jar and JavaFX for
that system, started by `NotepadFX.bat` or `notepadfx.sh`. They take the Java in `JAVA_HOME`, else the one
on the `PATH`.

The unpacked Windows app enters itself for the files when it is chosen under File › Default App for Files,
for this person only, with the same entries as the installer. Deleting its folder leaves these entries;
apps started by a .bat or .sh cannot be chosen there at all.

## Building

Needs JDK 25.

```
./gradlew run         # starts the app
./gradlew build       # with the tests, which need a screen but show no window
./gradlew appImage    # a folder or .app that runs where it is
./gradlew installer   # .dmg, .msi or .deb
./gradlew portable    # Windows .zip, Linux .tar.gz
./gradlew jars        # the .jar packages for every system, from any system
```

GitHub Actions builds and tests on Windows, Linux and macOS (each on both processors where there are
two) with every push and makes all packages. A tag such as `v1.0.0` makes a release of them.

To see how it does with a huge file: `./gradlew test --tests '*AppTrial' -Phuge=<text file>
-Pjson=<JSON file> -Ptrial=<folder for pictures>`.
