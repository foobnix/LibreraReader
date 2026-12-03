package com.foobnix.ext;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.ParcelFileDescriptor;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.sys.TempHolder;

import org.ebookdroid.core.codec.AbstractCodecContext;
import org.ebookdroid.core.codec.CodecDocument;
import org.ebookdroid.droids.EpubContext;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * The app's folder in Android/data deleted while the app runs - with a file manager or a cleaner -
 * took the cache folders with it: the book could not be converted, saving its page counts failed
 * and took the count with it, and it opened with no pages until the app was restarted. The app may
 * not make that folder again with mkdirs, only the system can.
 * <p>
 * Deletes the folder from the shell, as a file manager does, and opens a book that is converted.
 */
@RunWith(AndroidJUnit4.class)
public class AppFolderDeletedDeviceTest {

    private File book;
    private boolean hyphensBefore;
    private String langBefore;
    private int engineBefore;

    @Before
    public void setUp() throws Exception {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppsConfig.IS_LOG = false;
        CacheZipUtils.init(context);
        AppProfile.init(context);
        TempHolder.get().loadingCancelled.set(false);
        hyphensBefore = BookCSS.get().isAutoHypens;
        langBefore = AppSP.get().hypenLang;
        engineBefore = AppState.get().epubEngine;
        BookCSS.get().isAutoHypens = true;
        AppSP.get().hypenLang = "en";
        AppState.get().epubEngine = AppState.EPUB_ENGINE_MUPDF;

        // In the app's internal storage, which deleting the folder in Android/data leaves alone
        book = new File(context.getCacheDir(), "folder-deleted-" + System.nanoTime() + ".epub");
        try (OutputStream out = new FileOutputStream(book)) {
            out.write(epub());
        }
    }

    @After
    public void tearDown() {
        BookCSS.get().isAutoHypens = hyphensBefore;
        AppSP.get().hypenLang = langBefore;
        AppState.get().epubEngine = engineBefore;
        if (book != null) {
            book.delete();
        }
    }

    @Test
    public void aBookOpensAfterTheAppFolderIsDeleted() throws Exception {
        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        final File appFolder = context.getExternalCacheDir().getParentFile();
        shell("rm -rf " + appFolder.getPath());
        assertFalse("the app's folder was deleted: " + appFolder, appFolder.exists());

        final CodecDocument document = new EpubContext().openDocument(book.getPath(), "");
        assertNotNull("the book opened", document);
        final int pages;
        try {
            pages = document.getPageCount(1080, 2200, BookCSS.get().fontSizeSp);
        } finally {
            document.recycle();
        }
        assertTrue("the book has pages: " + pages, pages > 0);

        final File converted = new EpubContext()
                .getCacheFileName(book.getPath() + AbstractCodecContext.getFileNameSalt(book.getPath()));
        assertTrue("the book was converted into the cache again: " + converted, converted.isFile());
        final String[] temp = CacheZipUtils.CACHE_TEMP.list();
        boolean saved = false;
        if (temp != null) {
            for (String name : temp) {
                saved |= name.endsWith("+accel");
            }
        }
        assertTrue("its page counts were saved", saved);
    }

    /** Runs a command as the shell does, and waits for it to end. */
    private static void shell(final String command) throws Exception {
        final ParcelFileDescriptor pfd = InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .executeShellCommand(command);
        try (InputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
            final byte[] buffer = new byte[4096];
            while (in.read(buffer) > 0) {
                // until the command closes its output
            }
        }
    }

    /** A small EPUB with words long enough to be hyphenated, so the book is converted. */
    private static byte[] epub() throws Exception {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final ZipOutputStream zip = new ZipOutputStream(bytes);
        final byte[] mimetype = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
        final ZipEntry entry = new ZipEntry("mimetype");
        entry.setMethod(ZipEntry.STORED);
        entry.setSize(mimetype.length);
        entry.setCompressedSize(mimetype.length);
        final CRC32 crc = new CRC32();
        crc.update(mimetype);
        entry.setCrc(crc.getValue());
        zip.putNextEntry(entry);
        zip.write(mimetype);
        zip.closeEntry();
        write(zip, "META-INF/container.xml", "<?xml version=\"1.0\"?>"
                + "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                + "<rootfiles><rootfile full-path=\"OEBPS/content.opf\""
                + " media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
        write(zip, "OEBPS/content.opf", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\" unique-identifier=\"id\">"
                + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>Folder deleted</dc:title>"
                + "<dc:language>en</dc:language><dc:identifier id=\"id\">folder-deleted</dc:identifier></metadata>"
                + "<manifest><item id=\"c1\" href=\"chapter1.xhtml\" media-type=\"application/xhtml+xml\"/></manifest>"
                + "<spine><itemref idref=\"c1\"/></spine></package>");
        final StringBuilder text = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            text.append("<p>Extraordinarily comprehensive documentation accompanies the international ")
                    .append("collaboration, notwithstanding unquestionably complicated circumstances.</p>");
        }
        write(zip, "OEBPS/chapter1.xhtml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>One</title></head><body>"
                + "<h1>Chapter One</h1>" + text + "</body></html>");
        zip.close();
        return bytes.toByteArray();
    }

    private static void write(final ZipOutputStream zip, final String name, final String content) throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }
}
