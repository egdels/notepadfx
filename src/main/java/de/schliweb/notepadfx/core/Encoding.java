package de.schliweb.notepadfx.core;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.Stream;

/** How the characters of a file are written as bytes, and whether a byte order mark comes first. */
public record Encoding(Charset charset, boolean mark) {

    public static final Encoding UTF8 = new Encoding(StandardCharsets.UTF_8, false);
    public static final Encoding UTF8_MARK = new Encoding(StandardCharsets.UTF_8, true);
    public static final Encoding UTF16LE = new Encoding(StandardCharsets.UTF_16LE, true);
    public static final Encoding UTF16BE = new Encoding(StandardCharsets.UTF_16BE, true);
    public static final Encoding LATIN1 = new Encoding(StandardCharsets.ISO_8859_1, false);

    /** The Unicode encodings to choose from. */
    public static final List<Encoding> UNICODE = List.of(UTF8, UTF8_MARK, UTF16LE, UTF16BE);

    /** The others, as far as this Java has them. */
    public static final List<Encoding> OTHERS =
            Stream.of(
                            "windows-1252", "ISO-8859-1", "ISO-8859-15", "IBM850", "IBM437",
                            "x-MacRoman", "windows-1250", "ISO-8859-2", "windows-1251", "KOI8-R",
                            "windows-1253", "windows-1254", "windows-1255", "windows-1256",
                            "Shift_JIS", "EUC-JP", "GB18030", "Big5", "EUC-KR")
                    .filter(Charset::isSupported)
                    .map(name -> new Encoding(Charset.forName(name), false))
                    .toList();

    public boolean isUtf8() {
        return charset.equals(StandardCharsets.UTF_8);
    }

    boolean isUtf16() {
        return charset.equals(StandardCharsets.UTF_16LE)
                || charset.equals(StandardCharsets.UTF_16BE);
    }

    byte[] markBytes() {
        return mark ? "﻿".getBytes(charset) : new byte[0];
    }

    /** For people: "UTF-8", "UTF-8 BOM", "Windows-1252". */
    public String label() {
        String name = charset.name().replaceFirst("^x-", "").replaceFirst("^windows", "Windows");
        boolean usual = isUtf16() == mark;
        return usual ? name : name + (mark ? " BOM" : " (no BOM)");
    }

    /** For the session file. */
    public String key() {
        return charset.name() + (mark ? "+" : "");
    }

    public static Encoding ofKey(String key) {
        boolean mark = key.endsWith("+");
        return new Encoding(Charset.forName(mark ? key.substring(0, key.length() - 1) : key), mark);
    }
}
