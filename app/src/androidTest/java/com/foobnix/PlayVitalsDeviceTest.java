package com.foobnix;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.RectF;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.dao2.FileMeta;
import com.foobnix.ext.CacheZipUtils;
import com.foobnix.model.AppProfile;
import com.foobnix.pdf.info.R;
import com.foobnix.sys.TempHolder;
import com.foobnix.ui2.AppDB;

import org.ebookdroid.common.bitmaps.BitmapRef;
import org.ebookdroid.core.codec.CodecDocument;
import org.ebookdroid.core.codec.CodecPage;
import org.ebookdroid.droids.djvu.codec.DjvuContext;
import org.ebookdroid.droids.mupdf.codec.PdfContext;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** What crashed or froze 10.2.51 on Google Play, each brought down to its cause. */
public class PlayVitalsDeviceTest {

    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private Context context;

    @Before
    public void setUp() {
        context = instrumentation.getTargetContext();
        CacheZipUtils.init(context);
        CacheZipUtils.createAllCacheDirs();
        AppProfile.init(context);
        TempHolder.get().loadingCancelled.set(false);
    }

    /** InflateException on a long press, Android 7: AppCompat's tooltip needs colours of the theme. */
    @Test
    public void theThemesHaveTheTooltipsColours() {
        instrumentation.runOnMainSync(() -> {
            for (int theme : new int[]{R.style.StyledIndicatorsWhite, R.style.StyledIndicatorsBlack}) {
                assertNotNull(LayoutInflater.from(new ContextThemeWrapper(context, theme))
                        .inflate(androidx.appcompat.R.layout.abc_tooltip, null));
            }
        });
    }

    /** SIGSEGV in fz_find_color_converter: a DeviceN shade in a soft mask made of alpha. */
    @Test
    public void aDeviceNShadeInAnAlphaMaskIsDrawn() throws Exception {
        Assume.assumeTrue(com.foobnix.pdf.info.Engines.IS_MUPDF);
        File pdf = new File(context.getCacheDir(), "alpha-mask-devicen-shade.pdf");
        try (InputStream in = instrumentation.getContext().getAssets().open("crash/" + pdf.getName());
             FileOutputStream out = new FileOutputStream(pdf)) {
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0; ) {
                out.write(buffer, 0, n);
            }
        }
        CodecDocument document = new PdfContext().openDocument(pdf.getPath(), "");
        assertNotNull(document);
        CodecPage page = document.getPage(0);
        BitmapRef drawn = page.renderBitmap(100, 100, new RectF(0, 0, 1, 1), false);
        Bitmap bitmap = drawn.getBitmap();
        // The red fill shows through the mask where the shade is, and only there
        assertEquals(Color.WHITE, bitmap.getPixel(10, 50));
        assertEquals(Color.RED, bitmap.getPixel(50, 50));
        page.recycle();
        document.recycle();
        pdf.delete();
    }

    /** ANR in VerticalViewActivity.onCreate: a DjVu's context waited for the page being drawn. */
    @Test
    public void aDjvuContextDoesNotWaitForThePageBeingDrawn() throws Exception {
        CountDownLatch held = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread drawing = new Thread(() -> {
            TempHolder.lock.lock();
            try {
                held.countDown();
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                TempHolder.lock.unlock();
            }
        });
        drawing.start();
        assertTrue(held.await(5, TimeUnit.SECONDS));
        try {
            long start = SystemClock.uptimeMillis();
            DjvuContext djvu = new DjvuContext();
            assertTrue(SystemClock.uptimeMillis() - start < 1000);
            assertTrue(djvu.getContextHandle() != 0);
            release.countDown();
            djvu.recycle();
        } finally {
            release.countDown();
        }
    }

    /** ANR reading a title or a star while a scan saves its books in one long transaction. */
    @Test
    public void aBookIsReadWhileTheDatabaseIsWritten() throws Exception {
        String path = "/books/" + UUID.randomUUID() + ".epub";
        AppDB db = AppDB.get();
        db.getOrCreate(path);
        db.getDao().detachAll();
        CountDownLatch held = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread scan = new Thread(() -> db.getDao().getSession().runInTx(() -> {
            db.getDao().insertOrReplace(new FileMeta(path + ".other"));
            held.countDown();
            try {
                release.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        scan.start();
        try {
            assertTrue(held.await(5, TimeUnit.SECONDS));
            long start = SystemClock.uptimeMillis();
            FileMeta read = db.load(path);
            long took = SystemClock.uptimeMillis() - start;
            assertNotNull(read);
            assertTrue("took " + took, took < 1000);
        } finally {
            release.countDown();
            scan.join(5000);
            db.deleteBy(path);
            db.deleteBy(path + ".other");
        }
    }
}
