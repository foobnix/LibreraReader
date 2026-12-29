package com.foobnix.tts;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Process;
import android.os.SystemClock;
import android.support.v4.media.MediaBrowserCompat;
import android.support.v4.media.session.MediaControllerCompat;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.ui2.AppDB;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * PR 1754: TTSService is exported, for the media buttons, the system's media controls and the
 * car, and it answered every app on the phone - with the recent books, and by opening any path it
 * was given. These run against the service as the system starts it, bound the way the app binds.
 */
public class TTSServiceCallersDeviceTest {

    private static final String[] SYSTEM_CALLERS = {"com.android.systemui", "com.android.bluetooth",
            "com.google.android.bluetooth", "com.google.android.projection.gearhead",
            "com.google.android.googlequicksearchbox"};

    private Context c;
    private MediaBrowserCompat browser;
    private TTSService service;
    private File privateFile;
    private String pathBefore;

    @Before
    public void setUp() throws Exception {
        c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppProfile.init(c);
        pathBefore = AppSP.get().lastBookPath;
        privateFile = new File(c.getApplicationInfo().dataDir, "shared_prefs/zz-tts-test.xml");
        privateFile.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(privateFile)) {
            out.write("<map/>".getBytes("UTF-8"));
        }

        final CountDownLatch connected = new CountDownLatch(1);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            browser = new MediaBrowserCompat(c, new ComponentName(c, TTSService.class),
                    new MediaBrowserCompat.ConnectionCallback() {
                        @Override public void onConnected() {
                            connected.countDown();
                        }
                    }, null);
            browser.connect();
        });
        assertTrue("the app connects to its own service", connected.await(20, TimeUnit.SECONDS));
        final Field ref = TTSService.class.getDeclaredField("serviceRef");
        ref.setAccessible(true);
        service = (TTSService) ref.get(null);
        assertNotNull(service);
    }

    @After
    public void tearDown() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            if (browser != null) {
                browser.disconnect();
            }
        });
        AppSP.get().lastBookPath = pathBefore;
        privateFile.delete();
    }

    @Test
    public void anotherAppGetsNoRecentBooks() throws Exception {
        final String other = InstrumentationRegistry.getInstrumentation().getContext().getPackageName();
        final int uid = c.getPackageManager().getApplicationInfo(other, 0).uid;
        assertTrue(uid != Process.myUid());
        assertNull("root for " + other, service.onGetRoot(other, uid, null));
        // Named as Android Auto, which it is not
        assertNull(service.onGetRoot("com.google.android.projection.gearhead", uid, null));
    }

    @Test
    public void theAppTheSystemAndTheCarGetThem() {
        assertNotNull(service.onGetRoot(c.getPackageName(), Process.myUid(), null));
        assertNotNull(service.onGetRoot("android", Process.SYSTEM_UID, null));
        final PackageManager pm = c.getPackageManager();
        int found = 0;
        for (String name : SYSTEM_CALLERS) {
            final int uid;
            try {
                uid = pm.getApplicationInfo(name, 0).uid;
            } catch (PackageManager.NameNotFoundException e) {
                continue;
            }
            found++;
            assertNotNull("root for " + name + " uid " + uid, service.onGetRoot(name, uid, null));
        }
        assertTrue("no system caller to check", found > 0);
    }

    @Test
    public void playFromMediaIdOpensNoFileOfTheAppsOwn() throws Exception {
        final MediaControllerCompat controller = new MediaControllerCompat(c, browser.getSessionToken());
        controller.getTransportControls().playFromMediaId(privateFile.getPath(), null);
        SystemClock.sleep(3000);
        assertNotEquals(privateFile.getPath(), AppSP.get().lastBookPath);
    }

    @Test
    public void aStartFromOutsideTheAppOpensNoPath() {
        final Intent intent = new Intent(c, TTSService.class)
                .setAction(TTSService.ACTION_PLAY_CURRENT_PAGE)
                .putExtra(TTSService.EXTRA_INT, 0)
                .putExtra(TTSService.EXTRA_PATH, privateFile.getPath());
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> service.onStartCommand(intent, 0, 9999));
        SystemClock.sleep(3000);
        assertNotEquals(privateFile.getPath(), AppSP.get().lastBookPath);
    }

    /** What the car and the watch play: a book of the library, by the path the browse list gives. */
    @Test
    public void playFromMediaIdStillPlaysALibraryBook() throws Exception {
        final File book = new File(c.getExternalFilesDir(null), "zz-tts-book.txt");
        try (FileOutputStream out = new FileOutputStream(book)) {
            out.write("A book.".getBytes("UTF-8"));
        }
        final FileMeta meta = AppDB.get().getOrCreate(book.getPath());
        meta.setIsSearchBook(true);
        AppDB.get().update(meta);
        try {
            final MediaControllerCompat controller = new MediaControllerCompat(c, browser.getSessionToken());
            controller.getTransportControls().playFromMediaId(book.getPath(), null);
            SystemClock.sleep(3000);
            assertEquals(book.getPath(), AppSP.get().lastBookPath);
        } finally {
            stopReading();
            AppDB.get().deleteBy(book.getPath());
            book.delete();
        }
    }

    /** What the reader's read-aloud button sends: the app's own start still opens its book. */
    @Test
    public void theAppsOwnStartStillOpensTheBook() throws Exception {
        final File book = new File(c.getExternalFilesDir(null), "zz-tts-own.txt");
        try (FileOutputStream out = new FileOutputStream(book)) {
            out.write("A book.".getBytes("UTF-8"));
        }
        try {
            final Method make = TTSService.class.getDeclaredMethod("playBookIntent", int.class, String.class,
                    String.class);
            make.setAccessible(true);
            final Intent intent = (Intent) make.invoke(null, 0, book.getPath(), null);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> service.onStartCommand(intent, 0, 9998));
            SystemClock.sleep(3000);
            assertEquals(book.getPath(), AppSP.get().lastBookPath);
        } finally {
            stopReading();
            book.delete();
        }
    }

    /**
     * Android Auto and the Assistant installed from the store, by their certificate. A copy that
     * came with the system is let in by that; the emulators' google_apis images carry one signed
     * with the test key, where only the system flag can tell.
     */
    @Test
    public void googlesAppsFromTheStoreAreKnownByTheirCertificates() throws Exception {
        final PackageManager pm = c.getPackageManager();
        for (String name : new String[]{"com.google.android.projection.gearhead",
                "com.google.android.googlequicksearchbox"}) {
            final android.content.pm.ApplicationInfo info;
            try {
                info = pm.getApplicationInfo(name, 0);
            } catch (PackageManager.NameNotFoundException e) {
                continue;
            }
            if ((info.flags & android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) {
                continue;
            }
            assertTrue(name, MediaBrowserCallers.isSignedByGoogle(pm, name));
        }
        assertTrue(!MediaBrowserCallers.isSignedByGoogle(pm, c.getPackageName()));
    }

    private void stopReading() {
        final Intent stop = new Intent(c, TTSService.class).setAction(TTSNotification.TTS_STOP_DESTROY);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> service.onStartCommand(stop, 0, 9997));
    }

    private static void assertNotEquals(String unexpected, String actual) {
        assertTrue("opened " + actual, !unexpected.equals(actual));
    }
}
