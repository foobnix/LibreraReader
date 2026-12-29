package com.foobnix.pdf.info;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.Context;

import androidx.test.platform.app.InstrumentationRegistry;

import com.foobnix.android.utils.IO;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppState;

import org.ebookdroid.common.settings.books.SharedBooks;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.librera.JSONArray;
import org.librera.LinkedJSONObject;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.HashMap;
import java.util.Map;

/** Bringing in a backup, old or new, whole or damaged; what was in the profile is put back after. */
public class ProfileImportDeviceTest {

    private Context c;
    private File dir;
    private final Map<File, String> before = new HashMap<>();

    @Before
    public void setUp() {
        c = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppProfile.init(c);
        AppProfile.save(c);
        dir = new File(c.getCacheDir(), "profile-import");
        dir.mkdirs();
        for (File f : new File[]{AppProfile.syncState, AppProfile.syncCSS, AppProfile.syncProgress, AppProfile.syncBookmarks,
                AppProfile.syncRecent, AppProfile.syncFavorite}) {
            before.put(f, f.exists() ? IO.readString(f) : null);
        }
    }

    @After
    public void tearDown() {
        for (Map.Entry<File, String> e : before.entrySet()) {
            if (e.getValue() == null) {
                e.getKey().delete();
            } else {
                IO.writeString(e.getKey(), e.getValue());
            }
        }
        SharedBooks.cache.clear();
        ExtUtils.deleteRecursive(dir);
        ExtUtils.deleteRecursive(new File(AppProfile.SYNC_FOLDER_ROOT, "profile.ImportTest"));
        ExtUtils.deleteRecursive(new File(AppProfile.SYNC_FOLDER_ROOT, "profile.ImportTestB"));
    }

    private static String book(String name, int pages, int docIndex) throws Exception {
        return new LinkedJSONObject().put("fileName", name).put("zoom", 100).put("splitPages", false).put("cropPages", false)
                .put("doublePages", false).put("doublePagesCover", false).put("isLocked", false).put("speed", 10)
                .put("currentPage", new LinkedJSONObject().put("docIndex", docIndex).put("viewIndex", docIndex))
                .put("pages", pages).put("offsetX", 0).put("offsetY", 0).toString();
    }

    private void importJson(LinkedJSONObject backup) throws Exception {
        final File file = new File(dir, "backup-" + System.nanoTime() + ".json");
        IO.writeString(file, backup.toString());
        ExportConverter.covertJSONtoNew(c, file);
    }

    @Test
    public void oldPositionsAndNamesWithQuotes() throws Exception {
        final String quoted = "/books/War \"and\" Peace.epub";
        importJson(new LinkedJSONObject().put("BOOKS", new LinkedJSONObject()
                .put("1", book("/books/import-old.epub", 0, 15)).put("2", book(quoted, 200, 49)).put("3", book("/books/import-control.epub", 100, 24))));
        final LinkedJSONObject progress = IO.readJsonObject(AppProfile.syncProgress);
        assertEquals(0.25, progress.getJSONObject("War \"and\" Peace.epub").getDouble("p"), 0.0001);
        assertEquals(0.25, progress.getJSONObject("import-control.epub").getDouble("p"), 0.0001);
        assertEquals(16, progress.getJSONObject("import-old.epub").getDouble("p"), 0);

        // The page is found once the pages are known, survives a save before that, and shows no
        // nonsense in the library meanwhile
        final AppBook old = SharedBooks.load("/books/import-old.epub");
        assertEquals(15, old.getCurrentPage(300).viewIndex);
        assertEquals(9, old.getCurrentPage(10).viewIndex);
        assertEquals(0, old.getPercent(), 0);
        old.z = 120;
        SharedBooks.saveNow(old);
        SharedBooks.cache.clear();
        assertEquals(15, SharedBooks.load("/books/import-old.epub").getCurrentPage(300).viewIndex);
        old.currentPageChanged(30, 300);
        assertEquals(0.1f, old.getPercent(), 0.0001f);
    }

    @Test
    public void bookmarksWithTheSeparatorInThem() throws Exception {
        final LinkedJSONObject marks = new LinkedJSONObject();
        final String[] values = {"/books/a.epub~Approx ~50% note~10~0~1700000410001~0.50", "/books/b.epub~Second ~note~20~0~1700000410002~0.80",
                "/books/c.epub~Plain~3~Title~1700000410003~0.25", "/books/d.epub~No percent~50~Title~1700000410004",
                "/books/e~1.epub~Path~5~A ~ title~1700000410005~0.1", "/books/f.epub~Same moment~1~0~1700000410001~0.9", "/books/g.epub~broken"};
        for (int i = 0; i < values.length; i++) {
            marks.put("k" + i, values[i]);
        }
        final LinkedJSONObject backup = new LinkedJSONObject().put("ViewerPreferences", marks)
                .put("BOOKS", new LinkedJSONObject().put("d", book("/books/d.epub", 200, 1)).put("e", book("/books/e~1.epub", 10, 1)));
        AppProfile.syncBookmarks.delete();
        importJson(backup);
        importJson(backup); // once more: nothing doubles
        final LinkedJSONObject res = IO.readJsonObject(AppProfile.syncBookmarks);
        check(res, "1700000410001", "/books/a.epub", "Approx ~50% note", 0.5);
        check(res, "1700000410002", "/books/b.epub", "Second ~note", 0.8);
        check(res, "1700000410003", "/books/c.epub", "Plain", 0.25);
        check(res, "1700000410004", "/books/d.epub", "No percent", 0.25);
        check(res, "1700000410005", "/books/e~1.epub", "Path", 0.1);
        boolean f = false;
        boolean g = false;
        for (String key : res.keySet()) {
            f |= "Same moment".equals(res.getJSONObject(key).optString("text"));
            g |= "broken".equals(res.getJSONObject(key).optString("text"));
        }
        assertTrue("a bookmark of the same moment is kept too", f);
        assertTrue("one that can't be read whole is kept with its text", g);
    }

    private static void check(LinkedJSONObject all, String key, String path, String text, double p) throws Exception {
        assertNotNull(key, all.optJSONObject(key));
        assertEquals(path, all.getJSONObject(key).getString("path"));
        assertEquals(text, all.getJSONObject(key).getString("text"));
        assertEquals(p, all.getJSONObject(key).getDouble("p"), 0.0001);
    }

    @Test
    public void aDamagedOldBackupChangesNothing() throws Exception {
        AppState.get().autoScrollSpeed = 777;
        AppProfile.save(c);
        IO.writeObjSync(AppProfile.syncState, AppState.get());
        final String state = IO.readString(AppProfile.syncState);
        final String recent = IO.readString(AppProfile.syncRecent);
        try {
            importJson(new LinkedJSONObject().put("pdf", new LinkedJSONObject().put("autoScrollSpeed", 1))
                    .put("Recent", new JSONArray().put("/books/import-recent.epub")).put("BOOKS", new LinkedJSONObject().put("1", "not a book")));
            fail();
        } catch (Exception e) {
            // refused
        }
        assertEquals(state, IO.readString(AppProfile.syncState));
        assertEquals(recent, IO.readString(AppProfile.syncRecent));
    }

    @Test
    public void aDamagedZipBackupChangesNothing() throws Exception {
        final File root = AppProfile.SYNC_FOLDER_ROOT;
        final File source = new File(dir, "source");
        for (String name : new String[]{"profile.ImportTest/device.x/app-Annotations.json", "profile.ImportTest/device.x/app-Bookmarks.json",
                "profile.ImportTestB/device.x/app-State.json", "profile.ImportTestB/device.x/app-Zoo.json"}) {
            IO.writeString(new File(source, name), "{\"new\": \"" + name + " and enough text here to be compressed, compressed, compressed\"}");
        }
        final File zip = new File(dir, "backup.zip");
        ExportConverter.zipFolder(source, zip);
        final File there = new File(root, "profile.ImportTest/device.x/app-Annotations.json");
        IO.writeString(there, "{\"old\": 1}");

        final File damaged = new File(dir, "damaged.zip");
        IO.copyFile(zip, damaged);
        final net.lingala.zip4j.model.FileHeader last = new net.lingala.zip4j.ZipFile(damaged).getFileHeader("profile.ImportTestB/device.x/app-Zoo.json");
        assertNotNull(last);
        try (RandomAccessFile f = new RandomAccessFile(damaged, "rw")) {
            final long at = last.getOffsetLocalHeader();
            f.seek(at + 26);
            final int name = f.read() | f.read() << 8;
            final int extra = f.read() | f.read() << 8;
            f.seek(at + 30 + name + extra);
            f.write(new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF});
        }
        try {
            ExportConverter.unZipFolder(damaged, root);
            fail();
        } catch (Exception e) {
            // refused
        }
        assertEquals("{\"old\": 1}", IO.readString(there));
        assertFalse(new File(root, "profile.ImportTest/device.x/app-Bookmarks.json").exists());
        assertFalse(new File(root, "profile.ImportTestB").exists());

        // Nor when putting it in place fails half way: a folder stands where a file goes
        final File blocked = new File(root, "profile.ImportTestB/device.x/app-Zoo.json/x");
        blocked.mkdirs();
        try {
            ExportConverter.unZipFolder(zip, root);
            fail();
        } catch (Exception e) {
            // refused
        }
        assertEquals("{\"old\": 1}", IO.readString(there));
        assertFalse(new File(root, "profile.ImportTest/device.x/app-Bookmarks.json").exists());
        assertFalse(new File(root, "profile.ImportTestB/device.x/app-State.json").exists());
        ExtUtils.deleteRecursive(new File(root, "profile.ImportTestB"));

        ExportConverter.unZipFolder(zip, root);
        for (String name : new String[]{"profile.ImportTest/device.x/app-Annotations.json", "profile.ImportTest/device.x/app-Bookmarks.json",
                "profile.ImportTestB/device.x/app-State.json", "profile.ImportTestB/device.x/app-Zoo.json"}) {
            assertEquals(IO.readString(new File(source, name)), IO.readString(new File(root, name)));
        }
    }

    @Test
    public void aZipThatIsNoBackupIsRefused() throws Exception {
        final File zip = new File(dir, "test-librera-backup.zip");
        try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(zip))) {
            for (String name : new String[]{"import-test-hello.txt", "import-test-notes/readme.txt", "profile.notes.txt"}) {
                out.putNextEntry(new java.util.zip.ZipEntry(name));
                out.write("hello".getBytes());
            }
        }
        try {
            ExportConverter.unZipFolder(zip, AppProfile.SYNC_FOLDER_ROOT);
            fail();
        } catch (java.io.IOException e) {
            // refused
        }
        assertFalse(new File(AppProfile.SYNC_FOLDER_ROOT, "import-test-hello.txt").exists());
        assertFalse(new File(AppProfile.SYNC_FOLDER_ROOT, "import-test-notes").exists());
    }

    @Test
    public void anExportOverAnOldBackupHoldsOnlyWhatIsThereNow() throws Exception {
        final File source = new File(dir, "source");
        final File first = new File(source, "profile.First/device.x/app-State.json");
        final File second = new File(source, "profile.Second/device.x/app-State.json");
        IO.writeString(first, "{}");
        IO.writeString(second, "{}");
        final File zip = new File(dir, "over.zip");
        ExportConverter.zipFolder(source, zip);
        ExtUtils.deleteRecursive(new File(source, "profile.Second"));
        ExportConverter.zipFolder(source, zip);
        final net.lingala.zip4j.ZipFile res = new net.lingala.zip4j.ZipFile(zip);
        assertNotNull(res.getFileHeader("profile.First/device.x/app-State.json"));
        for (net.lingala.zip4j.model.FileHeader h : res.getFileHeaders()) {
            assertFalse(h.getFileName(), h.getFileName().startsWith("profile.Second"));
        }
        assertEquals(1, dir.listFiles((d, n) -> n.startsWith("over.zip")).length);
    }

    @Test
    public void aProfileIsNotMadeOverOneInOtherLetters() {
        AppProfile.ceateProfiles(c, "ImportTest");
        final File state = new File(AppProfile.SYNC_FOLDER_ROOT, "profile.ImportTest/" + AppProfile.DEVICE_MODEL + "/app-State.json");
        assertTrue(state.exists());
        IO.writeString(state, "{\"mine\": 1}");
        assertTrue(AppProfile.hasProfile("importTEST"));
        assertFalse(AppProfile.hasProfile("ImportTes"));
        AppProfile.ceateProfiles(c, "importtest");
        AppProfile.ceateProfiles(c, "ImportTest");
        assertEquals("{\"mine\": 1}", IO.readString(state));
        AppProfile.ceateProfiles(c, "ImportTestB");
        assertTrue(new File(AppProfile.SYNC_FOLDER_ROOT, "profile.ImportTestB/" + AppProfile.DEVICE_MODEL + "/app-State.json").exists());
    }

    @Test
    public void defaultSettingsLeaveTheLibraryAndTheCatalogs() throws Exception {
        final com.foobnix.pdf.info.model.BookCSS css = com.foobnix.pdf.info.model.BookCSS.get();
        final String folders = css.searchPathsJson;
        final String catalogs = AppState.get().allOPDSLinks;
        final int size = css.fontSizeSp;
        try {
            css.searchPathsJson = "[\"/sdcard/my books\"]";
            css.fontSizeSp = 51;
            AppState.get().allOPDSLinks = catalogs + "https://example.invalid/opds,Mine,,;";
            AppState.get().fastReadSpeed = 777;
            AppProfile.resetSettings(c);
            // On the way to the new start the settings in use, still the old ones, are saved
            AppProfile.save(c);
            Thread.sleep(300);
            final com.foobnix.pdf.info.model.BookCSS css2 = new com.foobnix.pdf.info.model.BookCSS();
            IO.readObj(AppProfile.syncCSS, css2);
            final AppState state = new AppState();
            IO.readObj(AppProfile.syncState, state);
            assertEquals("[\"/sdcard/my books\"]", css2.searchPathsJson);
            assertTrue(css2.fontSizeSp != 51);
            assertTrue(state.allOPDSLinks.contains("https://example.invalid/opds"));
            assertTrue(state.fastReadSpeed != 777);
        } finally {
            css.searchPathsJson = folders;
            css.fontSizeSp = size;
            AppState.get().allOPDSLinks = catalogs;
            AppState.get().fastReadSpeed = new AppState().fastReadSpeed;
        }
    }

    @Test
    public void ownPageTurnKeysSurviveARestart() {
        final AppState saved = new AppState();
        saved.nextKeys = AppState.stringToKyes("92,62");
        saved.prevKeys = AppState.stringToKyes("93,66");
        final File file = new File(dir, "app-State.json");
        IO.writeObjSync(file, saved);
        final AppState loaded = new AppState();
        IO.readObj(file, loaded);
        assertEquals("62,92,", AppState.keyToString(loaded.nextKeys));
        assertEquals("66,93,", AppState.keyToString(loaded.prevKeys));
    }
}
