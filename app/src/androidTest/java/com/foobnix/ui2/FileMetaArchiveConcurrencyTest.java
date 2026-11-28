package com.foobnix.ui2;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.ext.CacheZipUtils;
import com.foobnix.ext.Fb2Extractor;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class FileMetaArchiveConcurrencyTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    private final ReentrantLock lock = (ReentrantLock) CacheZipUtils.cacheLock;

    @Test public void overviewCannotReplaceTheBookBeingReadForMetadata() throws Exception {
        CacheZipUtils.init(context);
        File alpha = File.createTempFile("alpha", ".zip", context.getCacheDir());
        File beta = File.createTempFile("beta", ".zip", context.getCacheDir());
        FutureTask<String> synopsis = new FutureTask<>(() -> FileMetaCore.getBookOverview(alpha.getPath()));
        Thread overview = new Thread(synopsis);
        try {
            zipFb2(alpha, "Alpha", "Alpha synopsis");
            zipFb2(beta, "Beta", "Beta synopsis");

            String title;
            lock.lock();
            try {
                // Pause at the same point as getEbookMeta: the file has been extracted
                // into ZipApp, and the metadata reader still owns the lock.
                String path = CacheZipUtils.extracIfNeed(beta.getPath(), CacheZipUtils.CacheDir.ZipApp).unZipPath;
                overview.start();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
                while (!synopsis.isDone() && !lock.hasQueuedThread(overview)) {
                    assertTrue("Overview did not reach the shared directory", System.nanoTime() < deadline);
                    Thread.sleep(5);
                }
                title = Fb2Extractor.get().getBookMetaInformation(path).getTitle();
            } finally {
                lock.unlock();
            }

            assertTrue(synopsis.get(10, TimeUnit.SECONDS).contains("Alpha synopsis"));
            assertEquals("Title read from Beta's extracted file", "Beta", title);
        } finally {
            overview.join(10_000);
            alpha.delete();
            beta.delete();
        }
    }

    @Test public void unreadableZipReleasesTheOverviewLock() throws Exception {
        CacheZipUtils.init(context);
        File broken = File.createTempFile("truncated", ".zip", context.getCacheDir());
        try {
            // A ZIP signature enters the archive path, but there is no directory to read.
            try (FileOutputStream output = new FileOutputStream(broken)) {
                output.write(new byte[] {'P', 'K'});
            }
            FileMetaCore.getBookOverview(broken.getPath());
            assertFalse(lock.isHeldByCurrentThread());
        } finally {
            broken.delete();
        }
    }

    private static void zipFb2(File output, String title, String synopsis) throws Exception {
        String fb2 = "<?xml version='1.0' encoding='UTF-8'?>"
                + "<FictionBook xmlns='http://www.gribuser.ru/xml/fictionbook/2.0'>"
                + "<description><title-info><genre>fiction</genre><author><first-name>A</first-name>"
                + "<last-name>Writer</last-name></author><book-title>" + title + "</book-title>"
                + "<annotation><p>" + synopsis + "</p></annotation><lang>en</lang>"
                + "</title-info></description><body><section><p>Chapter</p></section></body>"
                + "</FictionBook>";
        try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(output))) {
            zip.putNextEntry(new ZipEntry("book.fb2"));
            zip.write(fb2.getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
    }
}
