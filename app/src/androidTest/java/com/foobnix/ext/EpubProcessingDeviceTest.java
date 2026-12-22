package com.foobnix.ext;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.sys.TempHolder;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** What the converter makes of books that are correct EPUBs, but not the usual ones. */
public class EpubProcessingDeviceTest {

    private static final String TEXT = "<p>Extraordinary transformation of documentation.</p>";
    private static final String SHY = "&#173;";

    private File dir;
    private boolean hyphens;
    private String language;

    @Before
    public void setUp() {
        final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        CacheZipUtils.init(c);
        CacheZipUtils.createAllCacheDirs();
        AppProfile.init(c);
        TempHolder.get().loadingCancelled.set(false);
        hyphens = BookCSS.get().isAutoHypens;
        language = AppSP.get().hypenLang;
        BookCSS.get().isAutoHypens = true;
        AppSP.get().hypenLang = "en";
        dir = new File(c.getCacheDir(), "epub-processing");
        dir.mkdirs();
    }

    @After
    public void tearDown() {
        BookCSS.get().isAutoHypens = hyphens;
        AppSP.get().hypenLang = language;
        for (File f : dir.listFiles()) {
            f.delete();
        }
        dir.delete();
    }

    private static String page(String body) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>t</title></head><body>\n" + body + "\n</body></html>";
    }

    private static String opf(String title, String author, String manifest) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\">"
                + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>" + title + "</dc:title><dc:creator>" + author
                + "</dc:creator><dc:description>About " + title + "</dc:description></metadata><manifest>" + manifest + "</manifest><spine/></package>";
    }

    private File epub(Object... nameAndContent) throws Exception {
        final File file = new File(dir, "book.epub");
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            put(zip, "mimetype", "application/epub+zip");
            put(zip, "META-INF/container.xml", "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                    + "<rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
            for (int i = 0; i < nameAndContent.length; i += 2) {
                put(zip, (String) nameAndContent[i], nameAndContent[i + 1]);
            }
        }
        return file;
    }

    private static void put(ZipOutputStream zip, String name, Object content) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content instanceof byte[] ? (byte[]) content : ((String) content).getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private Map<String, String> convert(File book) throws Exception {
        final File out = new File(dir, "out.epub");
        EpubExtractor.proccessHypens(book.getPath(), out.getPath(), null);
        final Map<String, String> res = new HashMap<>();
        try (ZipFile zip = new ZipFile(out)) {
            for (ZipEntry e : java.util.Collections.list(zip.entries())) {
                final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                try (InputStream in = zip.getInputStream(e)) {
                    final byte[] b = new byte[8192];
                    for (int n = in.read(b); n > 0; n = in.read(b)) bytes.write(b, 0, n);
                }
                res.put(e.getName(), bytes.toString("UTF-8"));
            }
        }
        return res;
    }

    @Test
    public void onlyTheNavigationDocumentIsLeftAsItIs() throws Exception {
        final Map<String, String> files = convert(epub(
                "OEBPS/content.opf", opf("T", "A", "<item id=\"n\" href=\"text/contents.xhtml\" properties=\"scripted nav\"/><item id=\"c\" href=\"text/protocol.xhtml\"/>"),
                "OEBPS/text/contents.xhtml", page(TEXT), "OEBPS/toc.xhtml", page(TEXT),
                "OEBPS/text/chapter01.xhtml", page(TEXT), "OEBPS/text/protocol.xhtml", page(TEXT), "OEBPS/text/navigation.xhtml", page(TEXT)));
        assertTrue(files.get("OEBPS/text/chapter01.xhtml").contains(SHY));
        assertEquals(files.get("OEBPS/text/chapter01.xhtml"), files.get("OEBPS/text/protocol.xhtml"));
        assertEquals(files.get("OEBPS/text/chapter01.xhtml"), files.get("OEBPS/text/navigation.xhtml"));
        assertFalse(files.get("OEBPS/text/contents.xhtml").contains(SHY));
        assertFalse(files.get("OEBPS/toc.xhtml").contains(SHY));
    }

    @Test
    public void attributesAndCdataAreNotHyphenated() throws Exception {
        final String link = "<a title=\"section > introduction\" href=\"documentation.xhtml\">";
        final String code = "<![CDATA[if (threshold > 0) return transformation;]]>";
        final String res = convert(epub("OEBPS/content.opf", opf("T", "A", ""),
                "OEBPS/ch.xhtml", page(TEXT + "<p>" + link + "Continue</a></p><pre>" + code + "</pre>" + TEXT))).get("OEBPS/ch.xhtml");
        assertTrue(res, res.contains(link));
        assertTrue(res, res.contains(code));
        assertTrue(res, res.substring(res.indexOf("]]>")).contains(SHY));
    }

    @Test
    public void aUtf16ChapterBecomesAUtf8One() throws Exception {
        final String text = "\uFEFF" + page(TEXT).replace("UTF-8", "UTF-16");
        final String res = convert(epub("OEBPS/content.opf", opf("T", "A", ""),
                "OEBPS/ch.xhtml", text.getBytes(StandardCharsets.UTF_16LE))).get("OEBPS/ch.xhtml");
        assertTrue(res, res.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"));
        assertTrue(res, res.replace(SHY, "").contains(TEXT));
        final org.xmlpull.v1.XmlPullParser xpp = android.util.Xml.newPullParser();
        xpp.setInput(new java.io.ByteArrayInputStream(res.getBytes(StandardCharsets.UTF_8)), null);
        while (xpp.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            // well formed to the end
        }
    }

    @Test
    public void theBookIsWhatItsContainerNames() throws Exception {
        final File book = epub("OEBPS/a_first.opf", opf("Backup", "Nobody", ""),
                "OEBPS/content.opf", opf("Primary Book Title", "Primary Author", ""),
                "OEBPS/zz_backup.opf", opf("Unreferenced Backup Title", "Other Author", ""), "OEBPS/ch.xhtml", page(TEXT));
        final EbookMeta meta = EpubExtractor.get().getBookMetaInformation(book.getPath());
        assertEquals("Primary Book Title", meta.getTitle());
        assertEquals("Primary Author", meta.getAuthor());
        assertEquals("About Primary Book Title", EpubExtractor.get().getBookOverview(book.getPath()));
    }
}
