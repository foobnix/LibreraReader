package com.foobnix.ext;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

/** A page is read in the encoding it is in, and says it is UTF-8 as it is written back. */
public class EpubPageTextTest {

    private static final String BODY = "<html><body>\u0417\u0430\u043c\u043e\u043a caf\u00e9</body></html>";

    private static String page(String encoding) {
        return "<?xml version=\"1.0\" encoding=\"" + encoding + "\"?>" + BODY;
    }

    private static byte[] join(byte[] a, byte[] b) {
        final byte[] res = java.util.Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, res, a.length, b.length);
        return res;
    }

    @Test
    public void utf16WithAndWithoutAMark() {
        final byte[] le = page("UTF-16").getBytes(StandardCharsets.UTF_16LE);
        final byte[] be = page("UTF-16").getBytes(StandardCharsets.UTF_16BE);
        assertEquals(page("UTF-8"), EpubExtractor.pageText(join(new byte[]{(byte) 0xFF, (byte) 0xFE}, le)));
        assertEquals(page("UTF-8"), EpubExtractor.pageText(join(new byte[]{(byte) 0xFE, (byte) 0xFF}, be)));
        assertEquals(page("UTF-8"), EpubExtractor.pageText(le));
        assertEquals(page("UTF-8"), EpubExtractor.pageText(be));
    }

    @Test
    public void oldEncodings() {
        final String text = page("windows-1251").replace("\u00e9", "e");
        assertEquals(page("UTF-8").replace("\u00e9", "e"), EpubExtractor.pageText(text.getBytes(Charset.forName("windows-1251"))));
        // it says one thing and is UTF-8: it was read as that before, and still is
        assertEquals(page("UTF-8"), EpubExtractor.pageText(page("iso-8859-1").getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    public void aUtf8PageStaysAsItIs() {
        for (String page : new String[]{page("utf-8"), BODY, "", "plain text"}) {
            assertEquals(page, EpubExtractor.pageText(page.getBytes(StandardCharsets.UTF_8)));
        }
        final String meta = "<html><head><meta http-equiv=\"Content-Type\" content=\"text/html; charset=utf-8\"/></head></html>";
        assertArrayEquals(meta.getBytes(StandardCharsets.UTF_8), EpubExtractor.pageText(meta.getBytes(StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
        assertEquals(meta, EpubExtractor.pageText(meta.replace("utf-8", "UTF-8").getBytes(StandardCharsets.UTF_8)).replace("UTF-8", "utf-8"));
    }
}
