# Review

December 2026, at 1.0.0-rc4. Four reviewers, each on one part: data safety, search and replace,
formatting and highlighting, the window and the keyboard. Most findings were shown by a test that was
run (**[B]**); the others follow from the code (**[A]**).

Status: **open**, **fixed** (with a test), **kept** (on purpose, with the reason).

## P1: text or files changed without notice, or the app stands still

| # | Finding | Where | | Status |
|---|---|---|---|---|
| 1 | A watched file can be changed although it is read-only: Convert to (encoding, line ends) and taking a difference over in a comparison. When the file grows, everything counts as saved; after converting to UTF-16 the new lines are read with the wrong encoding, and saving writes a mix of both. | `MainWindow` encoding and line end menus, `CompareTab.take`, `Document.grow` | [B] | fixed |
| 2 | While watching, the unfinished last line is not checked for bytes its encoding does not have: `b\xE9` in UTF-8 is saved as `b�` without a question. | `Document.grow` | [B] | fixed |
| 3 | Opening the find panel (⌘F) in regex mode runs the expression on the selection without a limit, on the window's thread. `(a+)+\1x` and 40 selected "a" stop the app for hours. | `FindPanel.isMatch` | [B] | fixed |
| 4 | Formatting a selected part of an HTML file takes it as XML: the space in `<span>a</span> <span>b</span>` is removed, `<p>a<br>b</p>` is refused. | `MainWindow.formatPart` | [B] | fixed |
| 5 | Formatting a selected part removes the spaces around it, outside the JSON or XML: `INFO {"x":1} ende` becomes `INFO{"x":1}ende`. | `MainWindow.formatPart` | [B] | fixed |

## P2: wrong behaviour that is noticed

| # | Finding | Where | | Status |
|---|---|---|---|---|
| 6 | `^` never matches an empty last line: `^$` misses it, `^` → `> ` leaves it out. Most files end with a line end. | `Search.Block` | [B] | fixed |
| 7 | With the caret inside a match, the jump selects the rest of it and counts it as a match; Replace changes only that rest. | `FindPanel.refresh`, `Search.preview` | [B] | fixed |
| 8 | ⌘F while a match of several lines is selected switches to "Selection" and says nothing is selected. | `FindPanel.open` | [B] | fixed |
| 9 | After closing the panel in "Selection", F3 and ⇧F3 do nothing and say nothing. | `FindPanel.next`, `close` | [B] | fixed |
| 10 | ⌘Z, ⌘V and ⌘X act on the text behind the find panel when a check box or button there has the focus. | `MainWindow.edit` | [B] | fixed |
| 11 | INI and YAML: a line with many `\"` takes time with the square of its length (20,000 characters: 425 ms) on the window's thread. | `Language` INI and YAML strings | [B] | fixed |
| 12 | Shell: `$(( 1 << bits ))` makes the rest of the file a string; a heredoc ends early when a line has the end word's hash (`PY` and `pass`). | `CodeLexer` | [B] | fixed |
| 13 | HTML minify removes the space between `<font>`, `<tt>`, `<big>` and other old inline elements. | `Xml.INLINE` | [B] | fixed |
| 14 | "Read again as" is forgotten when the file is read anew after a change outside. | `MainWindow.changedOutside`, `load`, `look` | [B] | fixed |
| 15 | A U+FEFF at the start of a text is lost through the copies of unsaved texts. | `MainWindow` keeping, `TextFile.read` | [B] | fixed |
| 16 | Big5: five characters count as read exactly but are written back differently. | `TextFile` | [B] | fixed |
| 17 | Save As onto the file's own name skips the question about changes outside; on macOS another spelling of the name skips the encoding warning. | `MainWindow.save` | [A] | fixed |
| 18 | Linux: saving loses access lists and the SELinux label. | `Disk.beside` | [A] | fixed, tried in a Linux VM: all extended attributes are copied through the C library, else the file is written into itself |
| 19 | When the only file of the session is gone, the window has no tab. | `MainWindow.load` | [B] | fixed |
| 20 | A network drive that cannot be reached stops the window: file calls on its thread. | `MainWindow.open`, `save`, `load` | [A] | fixed: opening, saving and the folder search ask the disk in the background; what is saved is the text as it was when saving was asked for |

## P3: small

All fixed.

- Search: `\x0D\x0A` becomes two line ends; the folder search leaves out symbolic links without saying so;
  the filter `*.java;*` searches only `.java`; the frame of the current match stays after changing tabs;
  replacing in several texts stops without a word when one is busy or watched, and open texts not loaded
  yet are written on disk while their unsaved copy is not. **fixed**
- Number sort reads `.5` as 5 and `1e3` as 1. **fixed**
- JSON takes `1-2` as two values; `<a title=it's>` counts as not closed. **fixed**
- Highlighting: Markdown code indented by four spaces, YAML after `|`, CSS `url(//…)`. **fixed**
- Dialogs are light in the dark mode; Compare still opens after its tab was closed; a file handed over
  while the app quits opens at the next start; a dangling symbolic link becomes a file when saved.
  **fixed** (the hand-over without a test: it needs two processes)
- Saving a large file on Windows and Linux copies it first; with little free space it is then written in
  place without a backup. **fixed**: only what is known about the file is copied, not its text.
- Windows: names of files outside the code page may not arrive. **fixed**, tried in a Windows VM: Java reads
  them in the code page, where 日本.txt becomes ??.txt; they are read again from the command line as
  Windows keeps it.

## Kept

- `a*|b` does not find `b` after an empty match, and searching backwards does not find overlapping
  matches: as in Java, JavaScript and VS Code.
- "1,000" in a number sort is read as the other lines suggest.

## Checked and found right

Saving (beside the file and moved, rights, hard links, in place with a backup), reading (UTF-8 checked,
the other encodings come back byte for byte except Big5), undo, the session, one instance; search across
4 MiB blocks, which expressions may match a line end, `\U \L \u \l` with Unicode, whole words in many
scripts; JSON, XML and comparing up to 100,000 levels and 200,000 lines; keys without AltGr clashes and
following macOS; input methods; 4 million lines at 5–14 ms an edit.
