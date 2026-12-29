package com.foobnix.ext;

import static org.junit.Assert.assertEquals;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.android.utils.IO;
import com.foobnix.model.AppProfile;
import com.foobnix.pdf.info.ExtUtils;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** metadata.opf is about one book: the others of the folder keep their own titles. */
public class CalibreOpfDeviceTest {

    private File dir;

    @Before
    public void setUp() {
        final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppProfile.init(c);
        dir = new File(c.getCacheDir(), "calibre-opf");
        ExtUtils.deleteRecursive(dir);
    }

    @After
    public void tearDown() {
        ExtUtils.deleteRecursive(dir);
    }

    private static String opf(String title, String author) {
        return "<?xml version='1.0' encoding='utf-8'?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:title>" + title + "</dc:title><dc:creator>" + author + "</dc:creator></metadata></package>";
    }

    private String epub(String path, String title, String author) throws Exception {
        final File file = new File(dir, path);
        file.getParentFile().mkdirs();
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(file))) {
            zip.putNextEntry(new ZipEntry("content.opf"));
            zip.write(opf(title, author).getBytes(StandardCharsets.UTF_8));
        }
        return file.getPath();
    }

    /** The .opf file taken for the book, or null: its own data is used. */
    private String opfOf(String path) {
        final File opf = CalirbeExtractor.getCalibreOPF(path);
        return opf == null ? null : opf.getName();
    }

    @Test
    public void metadataOpfIsForTheBookItIsAbout() throws Exception {
        final String g = epub("two/g.epub", "Harbour", "");
        final String h = epub("two/h.epub", "Tides", "Own Author");
        final String named = epub("two/Harbour - Anna Karr.epub", "Other", "");
        IO.writeString(new File(dir, "two/metadata.opf"), opf("Harbour", "Anna Karr"));
        assertEquals(null, opfOf(h));
        assertEquals("metadata.opf", opfOf(g));
        assertEquals("metadata.opf", opfOf(named));
        assertEquals("Anna Karr", CalirbeExtractor.getBookMetaInformation(g).getAuthor());
    }

    @Test
    public void theFileWithTheBooksOwnNameComesFirst() throws Exception {
        final String f = epub("own/f.epub", "x", "");
        IO.writeString(new File(dir, "own/f.opf"), opf("Harbour", ""));
        IO.writeString(new File(dir, "own/metadata.opf"), opf("Another book", ""));
        assertEquals("f.opf", opfOf(f));
        assertEquals("Harbour", CalirbeExtractor.getBookMetaInformation(f).getTitle());
    }

    @Test
    public void aFolderOfOneBookTakesItWhateverItsName() throws Exception {
        final String epub = epub("one/a1.epub", "x", "");
        IO.writeString(new File(dir, "one/A1.fb2"), "<FictionBook/>");
        IO.writeString(new File(dir, "one/a1.fb2.zip"), "");
        IO.writeString(new File(dir, "one/cover.jpg"), "");
        IO.writeString(new File(dir, "one/metadata.opf"), opf("Harbour", ""));
        assertEquals("metadata.opf", opfOf(epub));
        assertEquals("metadata.opf", opfOf(new File(dir, "one/A1.fb2").getPath()));
        assertEquals(null, opfOf(epub("none/b.epub", "x", "")));
    }
}
