package com.foobnix.librerax;

import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.net.Uri;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.model.AppProfile;

import org.json.JSONArray;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * PR 1755: the export to LibreraX grants it read access to every file its profile names. The
 * profile lies on shared storage and is synced, so a path in it may name a file of the app's own,
 * and the provider covers the whole file system: those are no books, and are not handed over.
 */
public class LibreraXExportDeviceTest {

    @Test
    public void theExportGrantsTheBooksAndNoFileOfTheAppsOwn() throws Exception {
        final Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppProfile.init(c);

        final File prefs = new File(c.getApplicationInfo().dataDir, "shared_prefs/zz-x-prefs.xml");
        final File files = new File(c.getFilesDir(), "zz-x-files.txt");
        final File cache = new File(c.getCacheDir(), "zz-x-cache.txt");
        final File protectedFile = new File(c.createDeviceProtectedStorageContext().getFilesDir(), "zz-x-de.txt");
        final File book = new File(c.getExternalFilesDir(null), "zz-x-book.txt");
        final File[] all = {prefs, files, cache, protectedFile, book};
        for (File f : all) {
            write(f, "text");
        }

        final JSONArray paths = new JSONArray()
                .put(prefs.getPath())
                // the same file through the link /data/data and through ".."
                .put("/data/data/" + c.getPackageName() + "/shared_prefs/" + prefs.getName())
                .put(c.getExternalFilesDir(null).getPath() + "/../../../../../../../../.." + prefs.getPath())
                .put(files.getPath())
                .put(cache.getPath())
                .put(protectedFile.getPath())
                .put(book.getPath());
        final File device = new File(AppProfile.SYNC_FOLDER_PROFILE, AppProfile.DEVICE_PREFIX + "zzExportTest");
        final File bookmarks = new File(device, AppProfile.APP_BOOKMARKS_JSON);
        write(bookmarks, paths.toString());

        final List<Uri> granted = new ArrayList<>();
        try {
            final Method zip = LibreraX.class.getDeclaredMethod("zipProfile", Context.class, String.class,
                    List.class, List.class);
            zip.setAccessible(true);
            zip.invoke(null, c, "test", Collections.singletonList(AppProfile.APP_BOOKMARKS_JSON), granted);

            final List<String> names = new ArrayList<>();
            for (Uri uri : granted) {
                names.add(uri.getLastPathSegment());
            }
            assertTrue("the book is handed over: " + names, names.contains(book.getName()));
            for (String name : names) {
                assertTrue("a file of the app's own is handed over: " + name,
                        !name.startsWith("zz-x-") || name.equals(book.getName()));
            }
        } finally {
            bookmarks.delete();
            device.delete();
            for (File f : all) {
                f.delete();
            }
        }
    }

    private static void write(File file, String text) throws Exception {
        file.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes("UTF-8"));
        }
    }
}
