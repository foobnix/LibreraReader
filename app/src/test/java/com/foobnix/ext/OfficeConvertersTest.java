package com.foobnix.ext;

import com.foobnix.android.utils.LOG;
import com.foobnix.ext.office.DocToEpub;
import com.foobnix.ext.office.DocxToEpub;
import com.foobnix.ext.office.OdtToEpub;
import com.foobnix.ext.office.RtfToEpub;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.MockedStatic;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

// .docx, .odt, .doc and .rtf to EPUB with Librera's own converters; the files in resources/office
// were made for this (python-docx, macOS textutil, LibreOffice from test.docx, and an RTF and
// features.odt written by hand)
public class OfficeConvertersTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private MockedStatic<LOG> log;

    @Before
    public void setUp() {
        log = TestBooks.setUp();
    }

    @After
    public void tearDown() {
        log.close();
    }

    @Test
    public void docx() throws Exception {
        final Map<String, byte[]> epub = convert("test.docx", "docx");
        final String text = chapters(epub);
        assertTrue(text, text.contains("<h1>Chapter One</h1>"));
        assertTrue(text, text.contains("<b>bold</b>"));
        assertTrue(text, text.contains("<i>italic</i>"));
        assertTrue(text, text.contains("<u> underlined</u>"));
        assertTrue(text, text.contains("<sub>2</sub>"));
        assertTrue(text, text.contains("<sup>2</sup>"));
        assertTrue(text, text.contains("&amp; &lt;escape&gt; &quot;quotes&quot;"));
        assertTrue(text, text.contains("<ul><li>First bullet</li><li>Second bullet</li></ul>"));
        assertTrue(text, text.contains("<ol><li>Numbered one</li></ol>"));
        assertTrue(text, text.contains("<h2>Sub section</h2>"));
        assertTrue(text, text.contains("<p class=\"center\">Centered Кирилиця ünïcödé</p>"));
        assertTrue(text, text.contains("<td><p>A1</p></td><td><p>B1</p></td>"));
        assertTrue(text, text.contains("<img src=\"images/image1.png\""));
        assertNotNull(epub.get("OEBPS/images/image1.png"));
        final String opf = new String(epub.get("OEBPS/content.opf"), "UTF-8");
        assertTrue(opf, opf.contains("<dc:title>Docx Test Title</dc:title>"));
        assertTrue(opf, opf.contains("<dc:creator>Test Author</dc:creator>"));
        final String nav = new String(epub.get("OEBPS/nav.xhtml"), "UTF-8");
        assertTrue(nav, nav.contains(">Chapter One<") && nav.contains(">Sub section<") && nav.contains(">Chapter Two<"));
    }

    @Test
    public void odt() throws Exception {
        // test.docx saved by LibreOffice Writer
        final Map<String, byte[]> epub = convert("test.odt", "odt");
        final String text = chapters(epub);
        assertTrue(text, text.contains("<h1>Chapter One</h1>"));
        assertTrue(text, text.contains("Plain, <b>bold</b>, <i>italic</i><u> underlined</u> H<sub>2</sub>O and x<sup>2</sup>"));
        assertTrue(text, text.contains("&amp; &lt;escape&gt; &quot;quotes&quot;"));
        assertTrue(text, text.contains("<ul><li>First bullet</li><li>Second bullet</li></ul>"));
        assertTrue(text, text.contains("<ol><li>Numbered one</li></ol>"));
        assertTrue(text, text.contains("<h2>Sub section</h2>"));
        assertTrue(text, text.contains("<p class=\"center\">Centered Кирилиця ünïcödé</p>"));
        assertTrue(text, text.contains("<tr><td><p>A1</p></td><td><p>B1</p></td></tr>"));
        assertTrue(text, text.contains("<img src=\"images/image1.png\""));
        assertNotNull(epub.get("OEBPS/images/image1.png"));
        final String nav = new String(epub.get("OEBPS/nav.xhtml"), "UTF-8");
        assertTrue(nav, nav.contains(">Chapter One<") && nav.contains(">Sub section<") && nav.contains(">Chapter Two<"));
        assertTrue(OdtToEpub.isOpenDocument(resource("test.odt").getPath()));
        assertFalse(OdtToEpub.isOpenDocument(resource("test.docx").getPath()));
    }

    @Test
    public void odtFeatures() throws Exception {
        final Map<String, byte[]> epub = convert("features.odt", "odt");
        final String text = chapters(epub);
        // the Title style is a heading, and its centring is the heading's
        assertTrue(text, text.contains("<h1>The Book Title</h1>"));
        assertTrue(text, text.contains("<h1>First Chapter<a id=\"place-2\"></a></h1>"));
        // spaces and new lines in the XML collapse; text:s keeps its spaces
        assertTrue(text, text.contains("Words with spaces \u00A0\u00A0kept,"));
        // a character style's parent, a numeric weight, struck, raised by percent, underlined
        assertTrue(text, text.contains("<b><i>bold italic</i></b> <b>strong</b> <s>struck</s> E=mc<sup>2</sup> <u>under</u>."));
        assertTrue(text, text.contains("<a href=\"https://librera.mobi/\">the site</a> or <a href=\"#place-2\">the start</a>.<br/>Second line."));
        assertTrue(text, text.contains("<p class=\"justify\"><i>A quotation, justified.</i></p>"));
        assertTrue(text, text.contains("<p class=\"right\">Right aligned.</p>"));
        assertTrue(text, text.contains("<ul><li>Bullet A<ol><li>Sub one</li><li>Sub two</li></ol></li><li>Bullet B</li></ul>"));
        assertTrue(text, text.contains("<ol><li>Step one</li><li>Step two</li></ol>"));
        // a captioned picture: the frame's text after the paragraph it is anchored to
        assertTrue(text, text.contains("<p>Text beside the picture.</p>"));
        assertTrue(text, text.contains("<p><i><img src=\"images/image1.png\" alt=\"\"/>Illustration 1: A red box</i></p>")
                || text.contains("<p><img src=\"images/image1.png\" alt=\"\"/><i>Illustration 1: A red box</i></p>"));
        assertTrue(text, text.contains("<td colspan=\"2\"><p>Spanned head</p></td></tr>"));
        assertTrue(text, text.contains("<td><ul><li><p>In cell</p></li></ul></td>"));
        // the same picture is kept once
        assertTrue(text, text.contains("<img src=\"images/image1.png\" alt=\"\"/><img src=\"images/image2.png\" alt=\"\"/>"));
        assertEquals(2, count(epub, "OEBPS/images/"));
        assertTrue(text, text.contains("href=\"notes.xhtml#note1\">[1]</a>"));
        assertTrue(text, text.contains("href=\"notes.xhtml#note2\">[2]</a>"));
        final String notes = new String(epub.get("OEBPS/notes.xhtml"), "UTF-8");
        assertTrue(notes, notes.contains("The footnote text.") && notes.contains("The endnote text."));
        // deleted, hidden, comments and the generated table of contents are not shown
        assertFalse(text, text.contains("DELETED"));
        assertFalse(text, text.contains("HIDDEN"));
        assertFalse(text, text.contains("COMMENT"));
        assertFalse(text, text.contains("TOC ENTRY"));
        final String opf = new String(epub.get("OEBPS/content.opf"), "UTF-8");
        assertTrue(opf, opf.contains("<dc:title>Odt Feature Test</dc:title>"));
        assertTrue(opf, opf.contains("<dc:creator>Odt Author</dc:creator>"));
        assertTrue(opf, opf.contains("<dc:language>uk-UA</dc:language>"));
        final String nav = new String(epub.get("OEBPS/nav.xhtml"), "UTF-8");
        assertTrue(nav, nav.contains(">First Chapter<") && nav.contains(">Second Chapter<"));
    }

    /** LQA: internal links became plain text. */
    @Test
    public void odtInternalLinks() throws Exception {
        final String body = "<text:p><text:a xlink:href=\"#Dest\">to range</text:a> <text:a xlink:href=\"#My%20Point\">to point</text:a>"
                + " <text:a xlink:href=\"#1.Far away|outline\">to heading</text:a> <text:a xlink:href=\"#Gone\">to nowhere</text:a>"
                + " <text:a xlink:href=\"https://example.invalid/\">outside</text:a></text:p>"
                + "<text:h text:outline-level=\"1\">Far <text:span>away</text:span></text:h>"
                + "<text:p><text:bookmark-start text:name=\"Dest\"/>DESTINATION<text:bookmark-end text:name=\"Dest\"/><text:bookmark text:name=\"Unused\"/></text:p>"
                + "<text:p><text:bookmark text:name=\"My Point\"/></text:p><text:p>POINT</text:p>"
                + "<text:p><text:a xlink:href=\"#Dest\">back</text:a></text:p>";
        final File odt = folder.newFile("links.odt");
        try (java.util.zip.ZipOutputStream zip = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(odt))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("content.xml"));
            zip.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?><office:document-content xmlns:office=\"o\" xmlns:text=\"t\" xmlns:xlink=\"x\">"
                    + "<office:body><office:text>" + body + "</office:text></office:body></office:document-content>").getBytes("UTF-8"));
        }
        final File epub = folder.newFile("links.epub");
        assertTrue(OdtToEpub.convert(odt.getPath(), epub));
        final Map<String, byte[]> files = entries(epub);
        final String first = new String(files.get("OEBPS/chapter0001.xhtml"), "UTF-8");
        final String second = new String(files.get("OEBPS/chapter0002.xhtml"), "UTF-8");
        assertTrue(first, first.contains("<a href=\"chapter0002.xhtml#place-1\">to range</a>"));
        assertTrue(first, first.contains("<a href=\"chapter0002.xhtml#place-2\">to point</a>"));
        assertTrue(first, first.contains("<a href=\"chapter0002.xhtml#place-3\">to heading</a>"));
        assertTrue(first, first.contains(" to nowhere "));
        assertTrue(first, first.contains("<a href=\"https://example.invalid/\">outside</a>"));
        assertTrue(second, second.contains("<h1>Far away<a id=\"place-3\"></a></h1>"));
        assertTrue(second, second.contains("<p><a id=\"place-1\"></a>DESTINATION</p>"));
        assertTrue(second, second.contains("<p><a id=\"place-2\"></a>POINT</p>"));
        assertTrue(second, second.contains("<a href=\"#place-1\">back</a>"));
    }

    @Test
    public void rtf() throws Exception {
        final Map<String, byte[]> epub = convert("test.rtf", "rtf");
        final String text = chapters(epub);
        assertTrue(text, text.contains("<h1>RTF Chapter One</h1>"));
        assertTrue(text, text.contains("<b>bold</b>"));
        assertTrue(text, text.contains("<i>italic</i>"));
        assertTrue(text, text.contains("<u>underlined</u>"));
        assertTrue(text, text.contains("<sub>2</sub>") && text.contains("<sup>2</sup>"));
        assertTrue(text, text.contains("<s>gone</s>"));
        // windows-1251 by the font's \fcharset204, and its unicode escapes
        assertTrue(text, text.contains("<p class=\"center\">Привіт and unicode ЖЖ.</p>"));
        assertTrue(text, text.contains("<a href=\"https://librera.mobi\">link text</a>"));
        assertTrue(text, text.contains("href=\"notes.xhtml#note1\">[1]</a>"));
        assertTrue(text, text.contains("<tr><td><p>Cell A1</p></td><td><p>Cell B1</p></td></tr>"));
        assertTrue(text, text.contains("<h2>Second Heading</h2>"));
        assertTrue(text, text.contains("<img src=\"images/image1.png\""));
        // the metafile copy of the picture is left out
        assertEquals(1, count(epub, "OEBPS/images/"));
        assertTrue(text, text.contains("Last paragraph {braces} and \\backslash."));
        assertFalse(text, text.contains("hidden"));
        final String notes = new String(epub.get("OEBPS/notes.xhtml"), "UTF-8");
        assertTrue(notes, notes.contains("The footnote text."));
        final String opf = new String(epub.get("OEBPS/content.opf"), "UTF-8");
        assertTrue(opf, opf.contains("<dc:title>RTF Test Title</dc:title>"));
        assertTrue(opf, opf.contains("<dc:creator>RTF Author</dc:creator>"));

        final File rtf = resource("test.rtf");
        final byte[] cover = RtfToEpub.coverImage(rtf.getPath());
        assertNotNull(cover);
        assertEquals((byte) 0x89, cover[0]);
    }

    @Test
    public void rtfFromTextEdit() throws Exception {
        final String text = chapters(convert("textutil.rtf", "rtf"));
        assertTrue(text, text.contains("Doc Heading One"));
        assertTrue(text, text.contains("<b>bold text</b>"));
        assertTrue(text, text.contains("Кирилиця"));
        assertTrue(text, text.contains("Cell B2"));
    }

    @Test
    public void doc() throws Exception {
        final Map<String, byte[]> epub = convert("test.doc", "doc");
        final String text = chapters(epub);
        assertTrue(text, text.contains("Doc Heading One"));
        assertTrue(text, text.contains("<b>bold text</b>"));
        assertTrue(text, text.contains("<i>italic text</i>"));
        assertTrue(text, text.contains("<u>underlined</u>"));
        assertTrue(text, text.contains("<sub>2</sub>") && text.contains("<sup>2</sup>"));
        assertTrue(text, text.contains("Centered Кирилиця line"));
        assertTrue(text, text.contains("Cell A1") && text.contains("Cell B2"));
        assertTrue(text, text.contains("<td>"));
        assertTrue(text, text.contains("Final paragraph &amp; end."));
    }

    @Test
    public void notAnOfficeFile() throws Exception {
        final File text = folder.newFile("plain.doc");
        final FileOutputStream out = new FileOutputStream(text);
        out.write("just text".getBytes("UTF-8"));
        out.close();
        assertFalse(DocToEpub.isDoc(text.getPath()));
        assertFalse(DocToEpub.convert(text.getPath(), folder.newFile("a.epub")));
        assertFalse(RtfToEpub.convert(text.getPath(), folder.newFile("b.epub")));
        assertFalse(DocxToEpub.convert(text.getPath(), folder.newFile("c.epub")));
        assertFalse(OdtToEpub.convert(text.getPath(), folder.newFile("d.epub")));
        assertFalse(OdtToEpub.isOpenDocument(text.getPath()));
    }

    // A footnote call alone in a table cell or a paragraph: the paragraph has no text, and used to
    // be taken as empty and dropped - the call gone, the note written with nothing leading to it.
    @Test
    public void docxFootnoteCallAloneInACell() throws Exception {
        final Map<String, byte[]> epub = convert("note-cell-alone.docx", "docx");
        final String text = chapters(epub);
        assertTrue(text, text.contains("<td><p><sup><a id=\"ref1\" href=\"notes.xhtml#note1\">[1]</a></sup></p></td>"));
        assertTrue(new String(epub.get("OEBPS/notes.xhtml"), "UTF-8").contains("Quartz note body."));
    }

    @Test
    public void docxFootnoteCallWithTextInACell() throws Exception {
        final String text = chapters(convert("note-cell-control.docx", "docx"));
        assertTrue(text, text.contains("href=\"notes.xhtml#note1\">[1]</a>"));
    }

    @Test
    public void docxFootnoteCallAloneInAParagraph() throws Exception {
        // The cell's document with the call in a paragraph of its own instead of in the table.
        final String body = "<w:p><w:r><w:t xml:space=\"preserve\">Hazel grows.</w:t></w:r></w:p>"
                + "<w:p><w:r><w:rPr><w:rStyle w:val=\"NoteMark\"/></w:rPr><w:footnoteReference w:id=\"1\"/></w:r></w:p>";
        final File docx = withDocumentBody(resource("note-cell-alone.docx"), body);
        final File epub = folder.newFile("paragraph.docx.epub");
        assertTrue(DocxToEpub.convert(docx.getPath(), epub));
        final String text = chapters(entries(epub));
        assertTrue(text, text.contains("<p><sup><a id=\"ref1\" href=\"notes.xhtml#note1\">[1]</a></sup></p>"));
    }

    @Test
    public void rtfFootnoteCallAloneInAParagraph() throws Exception {
        final Map<String, byte[]> epub = convert("note-paragraph-alone.rtf", "rtf");
        final String text = chapters(epub);
        assertTrue(text, text.contains("href=\"notes.xhtml#note1\">[1]</a>"));
        assertTrue(new String(epub.get("OEBPS/notes.xhtml"), "UTF-8").contains("Quartz note body."));
    }

    @Test
    public void rtfFootnoteCallWithText() throws Exception {
        final String text = chapters(convert("note-paragraph-control.rtf", "rtf"));
        assertTrue(text, text.contains("href=\"notes.xhtml#note1\">[1]</a>"));
    }

    // ---- helpers -----------------------------------------------------------------------------

    /** A copy of the .docx with the body of its document replaced. */
    private File withDocumentBody(File docx, String body) throws IOException {
        final File copy = folder.newFile("body-" + docx.getName());
        final ZipFile zip = new ZipFile(docx);
        final java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(new FileOutputStream(copy));
        try {
            final Enumeration<? extends ZipEntry> all = zip.entries();
            while (all.hasMoreElements()) {
                final ZipEntry entry = all.nextElement();
                byte[] data = read(zip.getInputStream(entry));
                if ("word/document.xml".equals(entry.getName())) {
                    final String xml = new String(data, "UTF-8");
                    data = (xml.substring(0, xml.indexOf("<w:body>") + 8) + body + xml.substring(xml.indexOf("<w:sectPr"))).getBytes("UTF-8");
                }
                out.putNextEntry(new ZipEntry(entry.getName()));
                out.write(data);
                out.closeEntry();
            }
        } finally {
            out.close();
            zip.close();
        }
        return copy;
    }

    private Map<String, byte[]> convert(String name, String kind) throws Exception {
        final File source = resource(name);
        final File epub = folder.newFile(name + ".epub");
        final boolean converted;
        if ("docx".equals(kind)) {
            converted = DocxToEpub.convert(source.getPath(), epub);
        } else if ("odt".equals(kind)) {
            converted = OdtToEpub.convert(source.getPath(), epub);
        } else if ("doc".equals(kind)) {
            converted = DocToEpub.convert(source.getPath(), epub);
        } else {
            converted = RtfToEpub.convert(source.getPath(), epub);
        }
        assertTrue(name + " converted", converted);
        return entries(epub);
    }

    private static Map<String, byte[]> entries(File epub) throws Exception {
        final Map<String, byte[]> entries = new LinkedHashMap<String, byte[]>();
        final ZipFile zip = new ZipFile(epub);
        try {
            final Enumeration<? extends ZipEntry> all = zip.entries();
            boolean first = true;
            while (all.hasMoreElements()) {
                final ZipEntry entry = all.nextElement();
                if (first) {
                    assertEquals("mimetype", entry.getName());
                    assertEquals(ZipEntry.STORED, entry.getMethod());
                    first = false;
                }
                entries.put(entry.getName(), read(zip.getInputStream(entry)));
            }
        } finally {
            zip.close();
        }
        // every document of the book is well formed XML, as foliate needs it
        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
            final String path = entry.getKey();
            if (path.endsWith(".xhtml") || path.endsWith(".opf") || path.endsWith(".ncx") || path.endsWith(".xml")) {
                factory.newDocumentBuilder().parse(new ByteArrayInputStream(entry.getValue()));
            }
        }
        return entries;
    }

    private static String chapters(Map<String, byte[]> epub) throws IOException {
        final StringBuilder text = new StringBuilder();
        for (Map.Entry<String, byte[]> entry : epub.entrySet()) {
            if (entry.getKey().startsWith("OEBPS/chapter")) {
                text.append(new String(entry.getValue(), "UTF-8"));
            }
        }
        return text.toString();
    }

    private static int count(Map<String, byte[]> epub, String prefix) {
        int n = 0;
        for (String name : epub.keySet()) {
            if (name.startsWith(prefix)) {
                n++;
            }
        }
        return n;
    }

    private static File resource(String name) {
        return new File(OfficeConvertersTest.class.getClassLoader().getResource("office/" + name).getFile());
    }

    private static byte[] read(InputStream in) throws IOException {
        try {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }
}
