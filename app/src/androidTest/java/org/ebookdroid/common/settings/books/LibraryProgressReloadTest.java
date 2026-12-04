package org.ebookdroid.common.settings.books;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppProfile;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class LibraryProgressReloadTest {
    @Test public void returningToTheShelfReadsAnUnchangedProfileOnce() throws Exception {
        var context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppProfile.init(context);
        File oldRoot = AppProfile.SYNC_FOLDER_PROFILE;
        File oldFile = AppProfile.syncProgress;
        AtomicInteger listings = new AtomicInteger();
        File root = new File(context.getCacheDir(), "progress-" + System.nanoTime()) {
            @Override public File[] listFiles() {
                listings.incrementAndGet();
                return super.listFiles();
            }
        };
        File device = new File(root, AppProfile.DEVICE_PREFIX + "test");
        assertTrue(device.mkdirs());
        File profile = new File(device, AppProfile.APP_PROGRESS_JSON);
        try {
            AppProfile.SYNC_FOLDER_PROFILE = root;
            AppProfile.syncProgress = profile;
            List<FileMeta> shelf = new ArrayList<>();
            JSONObject records = new JSONObject();
            for (int i = 0; i < 20; i++) {
                String name = "Book" + i + ".epub";
                String path = "/books/" + name;
                records.put(name, new JSONObject().put("path", path).put("p", 0.5).put("t", 100L));
                shelf.add(new FileMeta(path));
            }
            try (FileOutputStream out = new FileOutputStream(profile)) {
                out.write(records.toString().getBytes(StandardCharsets.UTF_8));
            }
            SharedBooks.preloadAll(true);
            SharedBooks.clearCache();
            listings.set(0);
            SharedBooks.updateProgress(shelf, false, -1);
            assertEquals(1, listings.get());
            for (FileMeta row : shelf) assertEquals(0.5f, row.getIsRecentProgress(), 0.0001f);
        } finally {
            SharedBooks.clearCache();
            AppProfile.SYNC_FOLDER_PROFILE = oldRoot;
            AppProfile.syncProgress = oldFile;
            profile.delete();
            device.delete();
            root.delete();
        }
    }
}
