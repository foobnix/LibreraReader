package com.foobnix.ext;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/** A text book edited in the app: only the edit is new, every other byte is as it was. */
public class TxtFileTest {

    private static final String RUSSIAN = "Первая строка\n  Вторая строка\n";

    private static void addsALine(byte[] before, String shownIn, String text, byte[] line) {
        final TxtFile file = TxtFile.read(before, shownIn);
        assertEquals(text, file.text);
        final byte[] expected = java.util.Arrays.copyOf(before, before.length + line.length);
        System.arraycopy(line, 0, expected, before.length, line.length);
        assertArrayEquals(expected, file.bytes(file.text + "My own line"));
        assertArrayEquals(before, file.bytes(file.text));
    }

    @Test
    public void aBookKeepsItsEncoding() {
        final byte[] line = "My own line".getBytes(StandardCharsets.US_ASCII);
        for (String charset : new String[]{"windows-1251", "UTF-8", "KOI8-R"}) {
            addsALine(RUSSIAN.getBytes(Charset.forName(charset)), charset, RUSSIAN, line);
        }
        addsALine(new byte[]{0x43, 0x61, 0x66, (byte) 0xE9}, "windows-1252", "Café", line);
        // Shown as UTF-8 for want of a better guess
        addsALine(new byte[]{0x43, 0x61, 0x66, (byte) 0xE9}, "UTF-8", "Café", line);
        addsALine(new byte[]{0x43, 0x61, 0x66, (byte) 0xE9}, "no such encoding", "Café", line);
        addsALine(new byte[]{0x43, 0x61, 0x66, (byte) 0xE9}, null, "Café", line);
        addsALine(new byte[0], null, "", line);
    }

    @Test
    public void aByteOrderMarkStaysAndIsNotInTheText() {
        for (Charset c : new Charset[]{StandardCharsets.UTF_16LE, StandardCharsets.UTF_16BE, StandardCharsets.UTF_8}) {
            addsALine(("\uFEFF" + RUSSIAN).getBytes(c), c.name(), RUSSIAN, "My own line".getBytes(c));
        }
    }

    @Test
    public void windowsLineEndsStay() {
        final TxtFile file = TxtFile.read("a\r\nb\r\n".getBytes(StandardCharsets.UTF_8), "UTF-8");
        assertEquals("a\nb\n", file.text);
        assertEquals("a\r\nb\r\nc\r\n", new String(file.bytes("a\nb\nc\n"), StandardCharsets.UTF_8));
        // Both kinds in one file: each stays what it is
        final byte[] mixed = "a\r\nb\nc".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(mixed, TxtFile.read(mixed, "UTF-8").bytes(TxtFile.read(mixed, "UTF-8").text));
    }

    @Test
    public void lettersTheEncodingLacksMakeItUtf8() {
        final TxtFile file = TxtFile.read("Café".getBytes(Charset.forName("windows-1252")), "windows-1252");
        assertEquals("Café Привіт", new String(file.bytes("Café Привіт"), StandardCharsets.UTF_8));
    }
}
