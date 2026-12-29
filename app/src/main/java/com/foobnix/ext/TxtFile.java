package com.foobnix.ext;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/**
 * A text book as the edit window needs it: its text, and all it takes to write the text back the
 * way it was - the encoding, the byte order mark, the line ends. Read as UTF-8 whatever it was, a
 * book in windows-1251 lost every letter at the first save.
 */
public final class TxtFile {

    /** The text, its lines ending in {@code \n}. */
    public final String text;
    public final Charset charset;
    private final boolean mark;
    private final boolean crlf;

    private TxtFile(String text, Charset charset, boolean mark, boolean crlf) {
        this.text = text;
        this.charset = charset;
        this.mark = mark;
        this.crlf = crlf;
    }

    /**
     * @param shownIn the encoding the book is shown in, null when not known. It may be a guess, so
     *                it is used only if the very same bytes can be made of the text again; if not,
     *                the first encoding they can be made in.
     */
    public static TxtFile read(File file, String shownIn) throws IOException {
        return read(Files.readAllBytes(file.toPath()), shownIn);
    }

    static TxtFile read(byte[] bytes, String shownIn) {
        String text = null;
        Charset charset = null;
        for (String name : new String[]{shownIn, "UTF-8", "windows-1252", "ISO-8859-1"}) {
            try {
                charset = Charset.forName(name);
                text = charset.newDecoder()
                              .onMalformedInput(CodingErrorAction.REPORT)
                              .onUnmappableCharacter(CodingErrorAction.REPORT)
                              .decode(ByteBuffer.wrap(bytes)).toString();
                if (charset.canEncode() && Arrays.equals(bytes, text.getBytes(charset))) {
                    break;
                }
            } catch (IllegalArgumentException | CharacterCodingException e) {
                // not a name of an encoding, or not the one of this file
            }
            text = null;
        }
        if (text == null) { // ISO-8859-1 takes any bytes
            throw new IllegalStateException();
        }
        final boolean mark = text.startsWith("\uFEFF");
        if (mark) {
            text = text.substring(1);
        }
        final String unix = text.replace("\r\n", "\n");
        // Only when every line ends so; a file of both kinds keeps each as it is
        final boolean crlf = text.contains("\r\n") && unix.replace("\n", "\r\n").equals(text);
        return new TxtFile(crlf ? unix : text, charset, mark, crlf);
    }

    /** The bytes of an edited text: as the file was, or in UTF-8 when it now has letters its encoding lacks. */
    public byte[] bytes(String edited) {
        final String lines = crlf ? edited.replace("\r\n", "\n").replace("\n", "\r\n") : edited;
        final boolean fits = charset.newEncoder().canEncode(lines);
        return ((mark ? "\uFEFF" : "") + lines).getBytes(fits ? charset : StandardCharsets.UTF_8);
    }
}
