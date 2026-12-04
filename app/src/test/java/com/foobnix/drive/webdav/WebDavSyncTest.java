package com.foobnix.drive.webdav;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Assume;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Two devices syncing their Librera folders through a real Nextcloud.
 *
 * Needs a server, so it is skipped when none answers. Start a throwaway one with:
 *
 * <pre>
 * docker run -d --name librera-nc-test -p 8089:80 -e SQLITE_DATABASE=nc \
 *   -e NEXTCLOUD_ADMIN_USER=librera -e NEXTCLOUD_ADMIN_PASSWORD=librera-test-pass nextcloud:stable
 * </pre>
 *
 * Address and account can be changed with -Dwebdav.url / -Dwebdav.user / -Dwebdav.password.
 */
public class WebDavSyncTest {

    private static final String URL = System.getProperty("webdav.url", "http://localhost:8089/");
    private static final String USER = System.getProperty("webdav.user", "librera");
    private static final String PASSWORD = System.getProperty("webdav.password", "librera-test-pass");

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private WebDavAccount account;
    private WebDavClient root;
    private WebDavClient dav;
    private Device a;
    private Device b;

    /** One phone: its Librera folder and its record of the last sync. */
    class Device implements WebDavSync.Hooks {
        final File state;
        final List<String> downloaded = new ArrayList<>();
        final StringBuilder log = new StringBuilder();

        Device(String name) throws IOException {
            folder = tmp.newFolder(name, "Librera");
            state = new File(tmp.getRoot(), name + "/state.json");
        }

        File folder;

        boolean sync() throws Exception {
            downloaded.clear();
            return WebDavSync.sync(root, dav, account.isNextcloud, state, "test|" + folder.getAbsolutePath(), folder, this);
        }

        File file(String path) {
            return new File(folder, path);
        }

        void write(String path, String text, long modified) throws IOException {
            final File f = file(path);
            f.getParentFile().mkdirs();
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
            }
            assertTrue(f.setLastModified(modified));
        }

        String read(String path) throws IOException {
            return new String(Files.readAllBytes(file(path).toPath()), StandardCharsets.UTF_8);
        }

        @Override public void log(String text) {
            log.append(text);
        }

        @Override public void downloaded(File file) {
            downloaded.add(file.getPath().substring(folder.getPath().length() + 1));
        }

        @Override public void localChanged() {
        }
    }

    @BeforeClass
    public static void serverIsThere() {
        NextcloudLogin.baseForTests = new OkHttpClient();
        WebDavLog.toStdout = true;
        boolean up;
        try (Response r = new OkHttpClient().newCall(new Request.Builder().url(URL + "status.php").build()).execute()) {
            up = r.isSuccessful();
        } catch (IOException e) {
            up = false;
        }
        Assume.assumeTrue("No WebDAV test server at " + URL, up);
    }

    @Before
    public void setUp() throws Exception {
        account = NextcloudLogin.connect(URL, USER, PASSWORD);
        // Each test in its own folder on the server, so runs do not see each other
        final String sandbox = "librera-test-" + System.nanoTime();
        account.rootClient().mkcol(sandbox);
        account.davRoot = account.davRoot + sandbox + "/";
        root = account.rootClient();
        dav = account.libreraClient();
        a = new Device("a");
        b = new Device("b");
    }

    private static final long T0 = 1_700_000_000_000L;
    private static final long MIN = 60_000L;

    @Test
    public void recognisesNextcloudAndFindsTheFilesFolder() throws Exception {
        assertTrue(account.isNextcloud);
        assertNotNull(NextcloudLogin.findNextcloud(URL));
        assertTrue(account.davRoot, account.davRoot.contains("/remote.php/dav/files/" + USER + "/"));
        assertEquals(USER + " @ localhost", account.display);
    }

    @Test
    public void wrongPasswordIsRefused() {
        try {
            NextcloudLogin.connect(URL, USER, "wrong");
            fail();
        } catch (WebDavClient.HttpException e) {
            assertEquals(401, e.code);
        } catch (IOException e) {
            fail(e.toString());
        }
    }

    @Test
    public void browserLoginHandsOutAPageAndWaits() throws Exception {
        final NextcloudLogin.Flow flow = NextcloudLogin.startFlow(NextcloudLogin.findNextcloud(URL));
        assertTrue(flow.loginUrl, flow.loginUrl.contains("/login/v2/flow/"));
        // Nobody signed in in the browser yet
        assertNull(NextcloudLogin.pollFlow(flow));
    }

    @Test
    public void booksAndProgressReachTheOtherDevice() throws Exception {
        a.write("Books/War and Peace (1).epub", "book-bytes", T0);
        a.write("Books/Война и мир #2.fb2", "книга", T0);
        a.write("profile.Librera/device.A/app-Progress.json", "{\"page\":1}", T0);
        assertTrue(a.sync());

        assertTrue(b.sync());
        assertEquals("book-bytes", b.read("Books/War and Peace (1).epub"));
        assertEquals("книга", b.read("Books/Война и мир #2.fb2"));
        assertEquals("{\"page\":1}", b.read("profile.Librera/device.A/app-Progress.json"));
        assertEquals(3, b.downloaded.size());

        // X-OC-MTime kept the file's own time on the server
        assertEquals(T0, dav.stat("Books/War and Peace (1).epub").modified);
    }

    @Test
    public void editsGoBothWays() throws Exception {
        a.write("profile.Librera/device.A/app-Progress.json", "{\"page\":1}", T0);
        a.sync();
        b.sync();

        b.write("profile.Librera/device.A/app-Progress.json", "{\"page\":42}", T0 + MIN);
        b.sync();
        a.sync();
        assertEquals("{\"page\":42}", a.read("profile.Librera/device.A/app-Progress.json"));
    }

    @Test
    public void nothingChangedIsOneRequest() throws Exception {
        a.write("Books/a.epub", "x", T0);
        a.write("Books/b.epub", "y", T0);
        a.write("Books/c.epub", "z", T0);
        a.write("Books/d.epub", "w", T0);
        assertTrue(a.sync());
        // The uploads changed the folder's ETag after it was read: one more full pass, then quiet
        a.sync();
        assertFalse(a.sync());

        b.sync();
        b.sync();
        b.write("Books/e.epub", "new", T0);
        b.sync();
        assertTrue("another device's upload is noticed", a.sync());
        assertTrue(a.file("Books/e.epub").exists());
    }

    @Test
    public void deletionsGoBothWays() throws Exception {
        a.write("Books/keep.epub", "k", T0);
        a.write("Books/gone.epub", "g", T0);
        a.write("Books/gone-too.epub", "g2", T0);
        a.sync();
        b.sync();

        assertTrue(a.file("Books/gone.epub").delete());
        a.sync();
        b.sync();
        assertFalse(b.file("Books/gone.epub").exists());
        assertTrue(b.file("Books/keep.epub").exists());

        assertTrue(b.file("Books/gone-too.epub").delete());
        b.sync();
        a.sync();
        assertFalse(a.file("Books/gone-too.epub").exists());
        assertNull(stat("Books/gone.epub"));
        assertNull(stat("Books/gone-too.epub"));
    }

    @Test
    public void anEditBeatsADeletion() throws Exception {
        a.write("Books/note.txt", "v1", T0);
        a.sync();
        b.sync();

        assertTrue(a.file("Books/note.txt").delete());
        a.sync();
        b.write("Books/note.txt", "v2", T0 + MIN); // edited on B before it heard of the deletion
        b.sync();
        a.sync();
        assertEquals("v2", a.read("Books/note.txt"));
    }

    @Test
    public void bothChangedTheNewerWins() throws Exception {
        a.write("profile.Librera/app-State.json", "{\"v\":0}", T0);
        a.sync();
        b.sync();

        a.write("profile.Librera/app-State.json", "{\"v\":\"A\"}", T0 + 2 * MIN);
        b.write("profile.Librera/app-State.json", "{\"v\":\"B\"}", T0 + MIN);
        b.sync(); // B first: its older edit reaches the server
        a.sync(); // A changed too, and is newer: it wins
        b.sync();
        assertEquals("{\"v\":\"A\"}", a.read("profile.Librera/app-State.json"));
        assertEquals("{\"v\":\"A\"}", b.read("profile.Librera/app-State.json"));
    }

    @Test
    public void aServerFolderDeletedByHandIsRefilledNotMirrored() throws Exception {
        for (int i = 0; i < 5; i++) {
            a.write("Books/" + i + ".epub", "b" + i, T0);
        }
        a.sync();

        root.delete(WebDavSync.REMOTE_FOLDER);
        a.sync();
        for (int i = 0; i < 5; i++) {
            assertTrue(a.file("Books/" + i + ".epub").exists());
            assertNotNull(stat("Books/" + i + ".epub"));
        }
    }

    @Test
    public void uploadOverAChangedFileIsRefused() throws Exception {
        a.write("x.json", "1", T0);
        a.sync();
        final String etag = dav.stat("x.json").etag;
        // Nextcloud keeps the ETag when neither the bytes nor X-OC-MTime change, so change both
        a.write("x.json", "2", T0 + MIN);
        dav.put("x.json", a.file("x.json"), etag, false); // fine: still that version
        try {
            dav.put("x.json", a.file("x.json"), etag, false); // the ETag moved on
            fail();
        } catch (WebDavClient.HttpException e) {
            assertEquals(412, e.code);
        }
        try {
            dav.put("x.json", a.file("x.json"), null, true); // "must be new", but it exists
            fail();
        } catch (WebDavClient.HttpException e) {
            assertEquals(412, e.code);
        }
    }

    @Test
    public void aMovedLocalFolderMergesInsteadOfDeleting() throws Exception {
        a.write("profile.Demo/device.x/app-State.json", "{}", T0);
        a.write("profile.Demo/device.x/app-CSS.json", "{}", T0);
        a.write("profile.Demo/device.x/app-Recent.json", "{}", T0);
        a.write("profile.Demo/device.x/app-Progress.json", "{}", T0);
        a.sync();

        // The app's Librera folder moves (all-files access granted): the new one lacks those files
        a.folder = tmp.newFolder("a-moved", "Librera");
        a.write("profile.BETA/device.x/app-State.json", "{\"v\":1}", T0);
        a.sync();
        assertNotNull(stat("profile.Demo/device.x/app-State.json"));
        assertNotNull(stat("profile.Demo/device.x/app-Progress.json"));
        assertTrue(a.file("profile.Demo/device.x/app-Progress.json").exists());
    }

    private WebDavClient.Entry stat(String path) throws IOException {
        try {
            return dav.stat(path);
        } catch (WebDavClient.HttpException e) {
            if (e.code == 404) {
                return null;
            }
            throw e;
        }
    }
}
