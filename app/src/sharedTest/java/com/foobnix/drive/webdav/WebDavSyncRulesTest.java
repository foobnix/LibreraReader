package com.foobnix.drive.webdav;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import okhttp3.OkHttpClient;

/**
 * What the sync does on servers with other habits than Nextcloud's, and when something goes wrong.
 * Runs against {@link FakeDavServer}, on the JVM and on a device.
 */
public class WebDavSyncRulesTest {

    private static final long T0 = 1_700_000_000_000L;
    private static final long MIN = 60_000L;

    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private FakeDavServer server;
    private boolean nextcloud;
    private Device a;
    private Device b;

    class Device implements WebDavSync.Hooks {
        final String name;
        final File folder;
        final File state;

        Device(String name) throws IOException {
            this.name = name;
            folder = new File(tmp.newFolder(name), "Librera");
            assertTrue(folder.mkdirs());
            state = new File(tmp.getRoot(), name + "/state.json");
        }

        boolean sync() throws Exception {
            final OkHttpClient base = new OkHttpClient();
            return WebDavSync.sync(new WebDavClient(server.url(), "u", "p", base),
                    new WebDavClient(server.url() + "Librera/", "u", "p", base),
                    nextcloud, state, name, folder, this);
        }

        void syncFails() {
            try {
                sync();
            } catch (Exception e) {
                return;
            }
            fail("a sync that left something out must say so");
        }

        File file(String path) {
            return new File(folder, path);
        }

        void write(String path, String text, long modified) throws IOException {
            final File f = file(path);
            f.getParentFile().mkdirs();
            Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
            assertTrue(f.setLastModified(modified));
        }

        String read(String path) throws IOException {
            return file(path).exists() ? new String(Files.readAllBytes(file(path).toPath()), StandardCharsets.UTF_8) : null;
        }

        /** Every file's text, sorted: which versions are left, whatever they are called. */
        List<String> texts() throws IOException {
            final List<String> res = new ArrayList<>();
            for (File f : folder.listFiles()) {
                if (f.isFile()) res.add(read(f.getName()));
            }
            java.util.Collections.sort(res);
            return res;
        }

        @Override public void log(String text) {
        }

        @Override public void downloaded(File file) {
        }

        @Override public void localChanged() {
        }
    }

    @Before
    public void setUp() throws Exception {
        WebDavLog.toStdout = true;
        NextcloudLogin.baseForTests = new OkHttpClient();
        server = new FakeDavServer();
        server.put("Librera", (byte[]) null);
        a = new Device("a");
        b = new Device("b");
    }

    @After
    public void tearDown() throws Exception {
        server.close();
    }

    // ---- LQA-0772 ----

    @Test
    public void aServerCannotNameAFileOutsideTheFolder() throws Exception {
        final String[] hrefs = {"/dav/Librera/%2e%2e/%2e%2e/out1.txt", "/dav/Librera/../../out2.txt",
                "/dav/Librera/Books/%2E%2E/../../out3.txt", "/dav/Librera/Books/..%2F..%2Fout4.txt"};
        final StringBuilder xml = new StringBuilder();
        for (String href : hrefs) {
            xml.append("<d:response><d:href>").append(href).append("</d:href><d:propstat><d:prop><d:getcontentlength>4</d:getcontentlength>"
                    + "<d:getlastmodified>Tue, 14 Nov 2023 22:13:20 GMT</d:getlastmodified><d:getetag>\"x\"</d:getetag></d:prop>"
                    + "<d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>");
        }
        server.extraResponses = xml.toString();
        server.put("Librera/control.txt", "control");
        server.put("out1.txt", "evil");
        server.put("out2.txt", "evil");
        server.put("out3.txt", "evil");
        server.put("out4.txt", "evil");
        try {
            a.sync();
        } catch (IOException e) {
            // also fine, as long as nothing is written
        }
        final List<String> names = new ArrayList<>();
        collect(tmp.getRoot(), names);
        for (String name : names) {
            assertFalse(name, name.startsWith("out"));
        }
        assertEquals("control", a.read("control.txt"));

        final WebDavClient dav = new WebDavClient(server.url() + "Librera/", "u", "p", new OkHttpClient());
        for (String href : hrefs) {
            assertNull(href, dav.relative(href));
        }
        assertEquals("Books/..a..b/c.txt", dav.relative("/dav/Librera/Books/..a..b/c.txt"));
    }

    private static void collect(File dir, List<String> names) {
        for (File f : dir.listFiles()) {
            names.add(f.getName());
            if (f.isDirectory()) collect(f, names);
        }
    }

    // ---- LQA-0340 ----

    @Test
    public void theLaterOfTwoOfflineEditsIsNotLost() throws Exception {
        a.write("book.txt", "first", T0);
        a.sync();
        b.sync();

        a.write("book.txt", "edit of A", T0 + 10 * MIN);
        b.write("book.txt", "later edit of B", T0 + 130 * MIN);
        server.now = T0 + 200 * MIN; // the upload time, later than both edits
        a.sync();
        server.now += MIN;
        b.sync();
        server.now += MIN;
        a.sync();

        assertEquals(Arrays.asList("edit of A", "later edit of B"), a.texts());
        assertEquals(Arrays.asList("edit of A", "later edit of B"), b.texts());
        assertEquals(2, server.files().size());
        // and it stays that way
        a.sync();
        b.sync();
        assertEquals(2, a.texts().size());
        assertEquals(2, server.files().size());
    }

    @Test
    public void theLocalEditWinsAndTheServersIsKept() throws Exception {
        server.keepsTimes = true;
        a.write("book.txt", "first", T0);
        a.sync();
        b.sync();
        a.write("book.txt", "edit of A", T0 + 10 * MIN);
        b.write("book.txt", "later edit of B", T0 + 130 * MIN);
        a.sync();
        b.sync();
        a.sync();
        assertEquals("later edit of B", a.read("book.txt"));
        assertEquals("later edit of B", b.read("book.txt"));
        assertEquals("later edit of B", server.read("Librera/book.txt"));
        assertEquals(Arrays.asList("edit of A", "later edit of B"), a.texts());
        assertEquals(Arrays.asList("edit of A", "later edit of B"), b.texts());
    }

    @Test
    public void settingsChangedOnBothSidesMakeNoCopies() throws Exception {
        server.keepsTimes = true;
        a.write("profile.Librera/app-State.json", "{\"v\":0}", T0);
        a.sync();
        b.sync();
        a.write("profile.Librera/app-State.json", "{\"v\":\"A\"}", T0 + MIN);
        b.write("profile.Librera/app-State.json", "{\"v\":\"B\"}", T0 + 2 * MIN);
        a.sync();
        b.sync();
        a.sync();
        assertEquals("{\"v\":\"B\"}", a.read("profile.Librera/app-State.json"));
        assertEquals(1, server.files().size());
    }

    @Test
    public void theSameEditOnBothSidesIsNoConflict() throws Exception {
        a.write("book.txt", "first", T0);
        a.sync();
        b.sync();
        a.write("book.txt", "same edit", T0 + MIN);
        b.write("book.txt", "same edit", T0 + 2 * MIN);
        server.now += 5 * MIN;
        a.sync();
        b.sync();
        a.sync();
        assertEquals(Arrays.asList("same edit"), a.texts());
        assertEquals(Arrays.asList("same edit"), b.texts());
        assertEquals(1, server.files().size());
    }

    @Test
    public void aSingleEditReachesTheOtherDevice() throws Exception {
        a.write("book.txt", "first", T0);
        a.sync();
        b.sync();
        a.write("book.txt", "edit of A", T0 + 10 * MIN);
        server.now += 20 * MIN;
        a.sync();
        b.sync();
        assertEquals(Arrays.asList("edit of A"), b.texts());
    }

    // ---- LQA-0345 ----

    @Test
    public void anEmptiedFolderDeletesNothingElsewhere() throws Exception {
        for (int count = 1; count <= 4; count++) {
            server.nodes.clear();
            server.put("", (byte[]) null);
            server.put("Librera", (byte[]) null);
            final Device one = new Device("one" + count);
            final Device two = new Device("two" + count);
            for (int i = 0; i < count; i++) {
                one.write(i + ".txt", "book " + i, T0);
            }
            one.sync();
            two.sync();

            assertTrue(one.folder.renameTo(new File(one.folder.getPath() + "-aside")));
            assertTrue(one.folder.mkdirs());
            one.sync();
            two.sync();
            assertEquals(count, server.files().size());
            assertEquals(count, two.texts().size());
            assertEquals(count, one.texts().size());
        }
    }

    @Test
    public void aServerFolderDeletedByHandIsRefilled() throws Exception {
        a.write("only.txt", "book", T0);
        a.sync();
        server.nodes.remove("Librera/only.txt");
        server.nodes.remove("Librera");
        a.sync();
        assertEquals("book", a.read("only.txt"));
        assertEquals("book", server.read("Librera/only.txt"));
    }

    @Test
    public void deletingTheOnlyBookStillDeletesIt() throws Exception {
        a.write("only.txt", "book", T0);
        a.sync();
        b.sync();
        assertTrue(a.file("only.txt").delete());
        a.sync();
        b.sync();
        assertEquals(0, server.files().size());
        assertNull(b.read("only.txt"));
    }

    // ---- LQA-0385 ----

    @Test
    public void aNewerTimeOnTheSameBytesIsNoEdit() throws Exception {
        a.write("book.txt", "old text", T0);
        a.sync();
        b.sync();
        a.write("book.txt", "new text", T0 + 10 * MIN);
        server.now = T0 + 20 * MIN;
        a.sync();
        assertTrue(b.file("book.txt").setLastModified(T0 + 60 * MIN));
        b.sync();
        a.sync();
        assertEquals("new text", server.read("Librera/book.txt"));
        assertEquals(Arrays.asList("new text"), a.texts());
        assertEquals(Arrays.asList("new text"), b.texts());
    }

    @Test
    public void aNewerTimeAloneIsNotUploaded() throws Exception {
        a.write("book.txt", "text", T0);
        a.sync();
        assertTrue(a.file("book.txt").setLastModified(T0 + 60 * MIN));
        server.requests.clear();
        a.sync();
        a.sync();
        for (String r : server.requests) {
            assertFalse(r, r.startsWith("PUT"));
        }
    }

    // ---- LQA: a restored version with the same size and time ----

    @Test
    public void aReplacedFileOfTheSameSizeAndTimeIsUploaded() throws Exception {
        for (boolean nc : new boolean[]{false, true}) {
            nextcloud = nc;
            server.keepsTimes = nc;
            final Device one = new Device("one" + nc);
            final Device two = new Device("two" + nc);
            final String name = "book" + nc + ".txt";
            one.write(name, "version 1", T0);
            one.sync();
            two.sync();
            one.sync();
            Thread.sleep(20); // the system's clock for changes ticks a few times a second
            one.write(name, "version 2", T0);
            server.now += MIN;
            one.sync();
            two.sync();
            assertEquals("version 2", server.read("Librera/" + name));
            assertEquals("version 2", two.read(name));
            assertEquals("version 2", one.read(name));
        }
    }

    @Test
    public void aTouchedFileOfTheSameBytesIsNotUploaded() throws Exception {
        a.write("book.txt", "text", T0);
        a.sync();
        Thread.sleep(20);
        a.write("book.txt", "text", T0);
        server.requests.clear();
        a.sync();
        for (String r : server.requests) {
            assertFalse(r, r.startsWith("PUT"));
        }
    }

    // ---- LQA: a write by another client right after an upload ----

    @Test
    public void anotherClientsWriteRightAfterAnUploadIsNotTakenForOurs() throws Exception {
        for (int round = 0; round < 8; round++) {
            server.noPutEtags = (round & 1) != 0;
            server.contentEtags = (round & 2) != 0;
            final String theirs = (round & 4) != 0 ? "edit of B" : "a longer edit of B";
            server.afterPut = null;
            final Device one = new Device("one" + round);
            final Device two = new Device("two" + round);
            final String name = "book" + round + ".txt";
            one.write(name, "first", T0);
            one.sync();
            two.sync();

            one.write(name, "edit of A", T0 + MIN);
            server.now += 10 * MIN;
            server.afterPut = path -> {
                server.afterPut = null;
                server.put(path, theirs);
            };
            one.sync();
            two.sync();
            one.sync();
            assertEquals("round " + round, theirs, server.read("Librera/" + name));
            assertEquals("round " + round, theirs, two.read(name));
            assertEquals("round " + round, theirs, one.read(name));
        }
    }

    // ---- LQA-0344 ----

    @Test
    public void anOldDeletionSparesABookAddedAgain() throws Exception {
        server.contentEtags = true;
        final Device c = new Device("c");
        a.write("book.txt", "book", T0);
        a.sync();
        b.sync();
        c.sync();

        assertTrue(a.file("book.txt").delete()); // offline, not synced yet
        assertTrue(b.file("book.txt").delete());
        server.now += 10 * MIN;
        b.sync();
        c.sync();
        assertNull(c.read("book.txt"));
        c.write("book.txt", "book", T0);
        server.now += 10 * MIN;
        c.sync();
        assertEquals("book", server.read("Librera/book.txt"));

        a.sync();
        b.sync();
        c.sync();
        assertEquals("book", server.read("Librera/book.txt"));
        assertEquals("book", a.read("book.txt"));
        assertEquals("book", b.read("book.txt"));
        assertEquals("book", c.read("book.txt"));
    }

    // ---- LQA: after one failed upload Nextcloud sync skips the pending book ----

    @Test
    public void aFailedUploadIsTriedAgain() throws Exception {
        nextcloud = true;
        server.keepsTimes = true;
        a.write("book.txt", "book", T0);
        a.sync();
        b.sync();
        b.sync();
        b.write("new.txt", "new", T0);
        server.failOnce.put("PUT Librera/new.txt", new ArrayList<>(Arrays.asList(503)));
        b.syncFails();
        b.sync();
        assertEquals("new", server.read("Librera/new.txt"));
    }

    @Test
    public void aFailedDownloadIsTriedAgain() throws Exception {
        nextcloud = true;
        server.keepsTimes = true;
        a.write("book.txt", "book", T0);
        a.sync();
        b.sync();
        a.write("new.txt", "new", T0);
        a.sync();
        server.failOnce.put("GET Librera/new.txt", new ArrayList<>(Arrays.asList(503)));
        b.syncFails();
        b.sync();
        assertEquals("new", b.read("new.txt"));
    }

    @Test
    public void nothingChangedIsStillSkipped() throws Exception {
        nextcloud = true;
        server.keepsTimes = true;
        a.write("book.txt", "book", T0);
        a.sync();
        a.sync();
        assertFalse(a.sync());
    }

    // ---- LQA: first sync keeps two different versions ----

    @Test
    public void aFirstSyncLeavesOneVersionOnBothSides() throws Exception {
        for (long diff : new long[]{0, 1, 999, 1000, 1001, 30_000, -1, -999, -1000, -30_000}) {
            for (boolean sameSize : new boolean[]{true, false}) {
                final String name = "d" + diff + sameSize;
                server.nodes.clear();
                server.put("", (byte[]) null);
                server.put("Librera", (byte[]) null);
                final Device d = new Device(name);
                server.now = T0;
                server.put("Librera/notes.txt", "server text");
                d.write("notes.txt", sameSize ? "device text" : "a longer device text", T0 + diff);
                // Some systems keep whole seconds only
                final long kept = d.file("notes.txt").lastModified() - T0;
                d.sync();
                d.sync();
                assertEquals(name, server.read("Librera/notes.txt"), d.read("notes.txt"));
                if (kept >= 1000) {
                    assertEquals(name, sameSize ? "device text" : "a longer device text", d.read("notes.txt"));
                } else if (kept <= -1000) {
                    assertEquals(name, "server text", d.read("notes.txt"));
                } else {
                    // Neither is newer: both are kept
                    assertEquals(name, 2, d.texts().size());
                    assertEquals(name, 2, server.files().size());
                }
            }
        }
    }

    @Test
    public void aFirstSyncOfTheSameBooksMovesNothing() throws Exception {
        final StringBuilder big = new StringBuilder("PK\3\4"); // a ZIP: only its ends are compared
        while (big.length() < 6_000_000) big.append("0123456789 a big book ");
        for (boolean noRanges : new boolean[]{false, true}) {
            server.noRanges = noRanges;
            final Device d = new Device("same" + noRanges);
            server.put("Librera/small.txt", "the same");
            server.put("Librera/big.txt", big.toString());
            d.write("small.txt", "the same", T0 + 7 * MIN);
            d.write("big.txt", big.toString(), T0 + 9 * MIN);
            server.requests.clear();
            d.sync();
            for (String r : server.requests) {
                assertFalse(r, r.startsWith("PUT"));
            }
            assertEquals(2, d.texts().size());
            assertEquals(T0 + 9 * MIN, d.file("big.txt").lastModified());
        }
    }

    @Test
    public void aFirstSyncOfTwoBigBooksOfOneSizeKeepsBoth() throws Exception {
        final StringBuilder big = new StringBuilder("PK\3\4");
        while (big.length() < 2_000_000) big.append("0123456789 a big book ");
        server.put("Librera/big.zip", big + "crc 1");
        a.write("big.zip", big + "crc 2", T0);
        a.sync();
        assertEquals(2, a.texts().size());
        assertEquals(2, server.files().size());
    }

    // ---- LQA: one unreadable server file ----

    @Test
    public void oneUnreadableServerFileStopsNoOther() throws Exception {
        server.put("Librera/book.txt", "book");
        server.put("Librera/locked.txt", "locked");
        server.failAlways.put("GET Librera/locked.txt", 403);
        a.write("new.txt", "new", T0);
        a.syncFails();
        assertEquals("new", server.read("Librera/new.txt"));
        assertEquals("book", a.read("book.txt"));
        a.syncFails();
        assertEquals("locked", server.read("Librera/locked.txt"));
    }

    @Test
    public void oneRefusedUploadStopsNoOther() throws Exception {
        a.write("a.txt", "a", T0);
        a.write("b.txt", "b", T0);
        server.failAlways.put("PUT Librera/a.txt", 403);
        a.syncFails();
        assertEquals("b", server.read("Librera/b.txt"));
        assertEquals("a", a.read("a.txt"));
    }

    @Test
    public void aWrongPasswordStopsAtOnce() throws Exception {
        for (int i = 0; i < 20; i++) {
            a.write(i + ".txt", "x" + i, T0);
            server.failAlways.put("PUT Librera/" + i + ".txt", 401);
        }
        a.syncFails();
        int puts = 0;
        for (String r : server.requests) {
            if (r.startsWith("PUT")) puts++;
        }
        assertEquals(1, puts);
    }

    // ---- LQA: redirect without a slash ----

    @Test
    public void aRedirectToTheSlashIsFollowed() throws Exception {
        for (int code : new int[]{301, 302, 307, 308}) {
            server.redirectFoldersWithoutSlash = code;
            server.put("Librera/book.txt", "book");
            server.put("Librera/Sub", (byte[]) null);
            server.put("Librera/Sub/two.txt", "two");
            final Device d = new Device("r" + code);
            d.sync();
            assertEquals("book", d.read("book.txt"));
            assertEquals("two", d.read("Sub/two.txt"));
        }
    }

    @Test
    public void theAccountIsNotSentToAnotherServer() throws Exception {
        try (FakeDavServer other = new FakeDavServer()) {
            other.put("Librera", (byte[]) null);
            server.redirectFoldersWithoutSlash = 308;
            server.redirectHost = other.url().substring(0, other.url().length() - "/dav/".length());
            try {
                new WebDavClient(server.url(), "u", "p", new OkHttpClient()).stat("Librera");
                fail();
            } catch (IOException e) {
                // refused
            }
            assertEquals(0, other.requests.size());
        }
    }
}
