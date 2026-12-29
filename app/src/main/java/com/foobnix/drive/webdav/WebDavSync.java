package com.foobnix.drive.webdav;

import android.content.Context;

import com.foobnix.drive.GFile;
import com.foobnix.model.AppProfile;
import com.foobnix.model.TagData;

import org.ebookdroid.common.settings.books.SharedBooks;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLException;

/**
 * Mirrors the local Librera folder (books, progress, bookmarks, settings) with a "Librera" folder
 * on a WebDAV server, the same folder layout the Google Drive sync uses.
 *
 * Unlike the Drive sync it is a three-way sync: for every file it remembers what both sides looked
 * like after the last sync (ETag and size on the server, size and modification time here). A side
 * that differs from that record changed; a file missing on one side but in the record was deleted
 * there. So it needs neither a server trash nor the server keeping file times, and works on any
 * WebDAV server. When both sides changed, the newer file wins, as on Drive - but the server's time
 * can be that of the upload rather than of the edit, so for a book the other version is kept
 * beside it as a "conflicted copy". Settings and progress files just take the newer one.
 *
 * The record lives in the app's private files, never in the synced folder.
 */
public class WebDavSync {

    public static final String TAG = "WebDavSync";
    public static final String REMOTE_FOLDER = "Librera";
    private static final String STATE_FILE = "webdav-sync-state.json";
    private static final int DOWNLOAD_THREADS = 4;
    private static final int COMPARE_PART = 256 * 1024;

    /** What a file looked like on both sides right after it was last synced. */
    static final class Synced {
        String etag;
        long remoteSize;
        long remoteModified;
        long localSize;
        long localModified;
        /** When the system last saw the local file change; 0 when not known. See {@link #changeTime}. */
        long localChange;
        /** SHA-256 of the local file; null in records of versions that did not keep it. */
        String localHash;

        JSONObject toJson() throws Exception {
            final JSONObject o = new JSONObject();
            if (etag != null) o.put("e", etag);
            o.put("rs", remoteSize);
            o.put("rm", remoteModified);
            o.put("ls", localSize);
            o.put("lm", localModified);
            if (localChange != 0) o.put("lc", localChange);
            if (localHash != null) o.put("lh", localHash);
            return o;
        }

        static Synced fromJson(JSONObject o) {
            final Synced s = new Synced();
            s.etag = o.has("e") ? o.optString("e") : null;
            s.remoteSize = o.optLong("rs");
            s.remoteModified = o.optLong("rm");
            s.localSize = o.optLong("ls");
            s.localModified = o.optLong("lm");
            s.localChange = o.optLong("lc");
            s.localHash = o.has("lh") ? o.optString("lh") : null;
            return s;
        }
    }

    static final class State {
        String account = "";
        String rootEtag;
        long localSignature;
        /** Which folder on the disk this is about: another one can stand at the same path. */
        String localFolder;
        final Map<String, Synced> files = new HashMap<>();
    }

    // ---- state file ----

    private static File stateFile(Context c) {
        return new File(c.getFilesDir(), STATE_FILE);
    }

    public static void clearState(Context c) {
        stateFile(c).delete();
    }

    static State loadState(File f, String account) {
        final State state = new State();
        state.account = account;
        if (!f.exists()) {
            return state;
        }
        try {
            final JSONObject json = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            if (!account.equals(json.optString("account"))) {
                return state;
            }
            state.rootEtag = json.has("rootEtag") ? json.optString("rootEtag") : null;
            state.localSignature = json.optLong("localSignature");
            state.localFolder = json.has("localFolder") ? json.optString("localFolder") : null;
            if (state.localFolder == null) {
                // From a version that also noted the folder as seen after a sync with errors:
                // look at everything once
                state.rootEtag = null;
            }
            final JSONObject files = json.getJSONObject("files");
            final Iterator<String> keys = files.keys();
            while (keys.hasNext()) {
                final String key = keys.next();
                state.files.put(key, Synced.fromJson(files.getJSONObject(key)));
            }
        } catch (Exception e) {
            WebDavLog.e(e);
            state.files.clear();
        }
        return state;
    }

    static void saveState(File f, State state) {
        try {
            final JSONObject json = new JSONObject();
            json.put("account", state.account);
            if (state.rootEtag != null) json.put("rootEtag", state.rootEtag);
            json.put("localSignature", state.localSignature);
            json.put("localFolder", state.localFolder == null ? "" : state.localFolder);
            final JSONObject files = new JSONObject();
            synchronized (state.files) {
                for (Map.Entry<String, Synced> e : state.files.entrySet()) {
                    files.put(e.getKey(), e.getValue().toJson());
                }
            }
            json.put("files", files);
            final File tmp = new File(f.getPath() + ".tmp");
            Files.write(tmp.toPath(), json.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            WebDavLog.e(e);
        }
    }

    // ---- sync ----

    /** What the sync tells the rest of the app; tests replace it. */
    interface Hooks {
        void log(String text);

        /** A file arrived or was replaced: covers, library entry, metadata. */
        void downloaded(File file);

        /** Called once at the end when anything changed on this device. */
        void localChanged();
    }

    static final Hooks APP = new Hooks() {
        @Override public void log(String text) {
            GFile.debug(text);
        }

        @Override public void downloaded(File file) {
            GFile.afterDownload(file);
        }

        @Override public void localChanged() {
            GFile.isNeedUpdate = true;
            SharedBooks.cache.clear();
            TagData.restoreTags();
        }
    };

    public static synchronized void syncAll(Context c) throws Exception {
        final WebDavAccount account = WebDavAccount.get(c);
        if (account == null) {
            return;
        }
        // The record belongs to this account AND this local folder. The app's Librera folder can
        // move (all-files access granted or taken away switches between /sdcard/Librera and the
        // app's own copy); a record of the old folder would read every file missing from the new
        // one as deleted here, and delete it on the server. A new folder starts with no record:
        // a merge, nothing deleted.
        final File localRoot = AppProfile.SYNC_FOLDER_ROOT;
        sync(account.rootClient(), account.libreraClient(), account.isNextcloud,
                stateFile(c), account.davRoot + "|" + account.user + "|" + localRoot.getAbsolutePath(), localRoot, APP);
    }

    /** @return true when the sync ran, false when it was skipped as nothing changed */
    static boolean sync(WebDavClient root, WebDavClient dav, boolean folderEtagsPropagate,
                        File stateFile, String accountKey, File localRoot, Hooks hooks) throws Exception {
        hooks.log("\n ----------------------------------");
        hooks.log("\nWebDAV begin: " + DateFormat.getTimeInstance().format(new Date()));

        final boolean localCreated = !localRoot.exists();
        if (localCreated) {
            localRoot.mkdirs();
            hooks.log("\n Create local [Librera]");
        }

        final State state = loadState(stateFile, accountKey);

        WebDavClient.Entry folder;
        boolean remoteCreated = false;
        try {
            folder = root.statFolder(REMOTE_FOLDER);
        } catch (WebDavClient.HttpException e) {
            if (e.code != 404) {
                throw e;
            }
            root.mkcol(REMOTE_FOLDER);
            remoteCreated = true;
            hooks.log("\n Create remote [Librera]");
            folder = root.statFolder(REMOTE_FOLDER);
        }

        // Nextcloud and ownCloud change a folder's ETag whenever anything inside it changes, so
        // one request tells whether there is anything to fetch. Taken before the listing: a change
        // made by another device while this sync runs then shows up next time.
        final String rootEtag = folder == null ? null : folder.etag;
        final long signature = localSignature(localRoot);
        if (folderEtagsPropagate && rootEtag != null && rootEtag.equals(state.rootEtag)
                && signature == state.localSignature && !state.files.isEmpty()) {
            hooks.log("\nNothing changed - skipped");
            return false;
        }

        final Map<String, WebDavClient.Entry> remote = new HashMap<>();
        final Set<String> remoteFolders = new HashSet<>();
        listRemote(dav, "", remote, remoteFolders);
        hooks.log("\nRemote files: " + remote.size());

        final Map<String, File> local = new HashMap<>();
        listLocal(localRoot, "", local);
        hooks.log("\nLocal files: " + local.size());

        // A side that is suddenly empty was most likely reset (the server folder deleted, the
        // storage not mounted, the folder made anew) rather than emptied on purpose: start over
        // and merge instead of deleting everything on the other side. Only one known file, gone
        // from the very same folder, is still taken as deleted.
        final String localFolder = folderKey(localRoot);
        if (!state.files.isEmpty() && (remote.isEmpty() || local.isEmpty())) {
            final boolean sameLocal = !localCreated && !localFolder.isEmpty() && localFolder.equals(state.localFolder);
            final boolean onlyFileDeleted = state.files.size() == 1 && (local.isEmpty() ? sameLocal : !remoteCreated);
            if (!onlyFileDeleted) {
                hooks.log("\nOne side is empty - merging without deletions");
                state.files.clear();
            }
        }

        final List<String> downloads = Collections.synchronizedList(new ArrayList<String>());
        final List<String> uploads = Collections.synchronizedList(new ArrayList<String>());
        final List<String> conflicts = Collections.synchronizedList(new ArrayList<String>());
        final List<String> unknown = new ArrayList<>();

        final Set<String> paths = new TreeSet<>();
        paths.addAll(local.keySet());
        paths.addAll(remote.keySet());
        paths.addAll(state.files.keySet());

        final Failures failures = new Failures(hooks);
        boolean changedLocally = false;
        boolean finished = false;
        try {
            for (String path : paths) {
                if (failures.stop) {
                    break;
                }
                final File l = local.get(path);
                final WebDavClient.Entry r = remote.get(path);
                final Synced s = state.files.get(path);
                try {
                    if (l == null && r == null) {
                        state.files.remove(path);
                    } else if (s == null) {
                        if (r == null) {
                            uploads.add(path);
                        } else if (l == null) {
                            downloads.add(path);
                        } else {
                            unknown.add(path);
                        }
                    } else if (l != null && r != null) {
                        final boolean localChanged = localEdited(l, s);
                        final boolean remoteChanged = remoteDiffers(r, s);
                        if (localChanged && remoteChanged) {
                            hooks.log("\nChanged on both sides, newer wins: " + path);
                            if (!isAppFile(path)) {
                                conflicts.add(path);
                            } else if (newer(r, l) >= 0) {
                                downloads.add(path);
                            } else {
                                uploads.add(path);
                            }
                        } else if (localChanged) {
                            uploads.add(path);
                        } else if (remoteChanged) {
                            downloads.add(path);
                        }
                    } else if (l != null) {
                        // By the time too: the same bytes put here again are a book added again
                        if (l.length() != s.localSize || l.lastModified() != s.localModified || replacedInPlace(l, s)) {
                            uploads.add(path);
                        } else {
                            hooks.log("\nDelete local: " + path);
                            if (!l.delete() && l.exists()) {
                                throw new IOException("Can't delete " + path);
                            }
                            state.files.remove(path);
                            changedLocally = true;
                        }
                    } else if (remoteDiffers(r, s) || addedAgain(r, s)) {
                        downloads.add(path);
                    } else {
                        hooks.log("\nDelete remote: " + path);
                        dav.delete(path);
                        state.files.remove(path);
                    }
                } catch (IOException e) {
                    failures.add(path, e);
                }
            }

            // On both sides and never synced: the same book put on both, or two versions of it
            parallel(unknown, failures, path -> {
                final File l = local.get(path);
                final WebDavClient.Entry r = remote.get(path);
                if (l.length() == r.size && sameContent(dav, path, l, false)) {
                    record(state, path, r, l, hash(l));
                } else if (newer(r, l) > 0) {
                    downloads.add(path);
                } else if (newer(r, l) < 0) {
                    uploads.add(path);
                } else if (isAppFile(path)) {
                    downloads.add(path);
                } else {
                    conflicts.add(path);
                }
            });

            final List<File> fetched = Collections.synchronizedList(new ArrayList<File>());
            try {
                parallel(downloads, failures, path -> {
                    final WebDavClient.Entry r = remote.get(path);
                    final File file = localFile(localRoot, path);
                    hooks.log("\nDownload: " + path);
                    final String hash = download(dav, path, r, file);
                    record(state, path, r, file, hash);
                    fetched.add(file);
                });
                for (String path : new ArrayList<>(conflicts)) {
                    if (failures.stop) {
                        break;
                    }
                    try {
                        keepBoth(dav, localRoot, path, remote, local, uploads, state, fetched, hooks);
                    } catch (IOException e) {
                        failures.add(path, e);
                    }
                }
            } finally {
                for (File file : fetched) {
                    hooks.downloaded(file);
                }
                changedLocally |= !fetched.isEmpty();
            }

            for (String path : uploads) {
                if (failures.stop) {
                    break;
                }
                try {
                    upload(dav, path, local.get(path), remote.get(path), remoteFolders, state, hooks);
                } catch (IOException e) {
                    failures.add(path, e);
                }
            }
            finished = failures.first == null;
        } finally {
            // Only a sync that left nothing out may let the next one be skipped
            state.rootEtag = finished && allSynced(localRoot, state) ? rootEtag : null;
            state.localSignature = localSignature(localRoot);
            state.localFolder = localFolder;
            saveState(stateFile, state);
            if (changedLocally) {
                hooks.localChanged();
            }
        }
        if (failures.first != null) {
            hooks.log("\nWebDAV not synced: " + failures.count);
            throw failures.first;
        }
        hooks.log("\nWebDAV end: " + DateFormat.getTimeInstance().format(new Date()));
        return true;
    }

    /**
     * What went wrong with single files. One file the server will not hand out or take must not
     * hold up the others, so the sync goes on and reports the first error at its end - unless it
     * is one every other file would run into as well.
     */
    private static final class Failures {
        private static final int GIVE_UP_AFTER = 3;
        private final Hooks hooks;
        volatile IOException first;
        volatile boolean stop;
        int count;
        private int serious;

        Failures(Hooks hooks) {
            this.hooks = hooks;
        }

        synchronized void add(String path, Exception e) {
            WebDavLog.e(e);
            hooks.log("\nError: " + path + " " + e.getMessage());
            count++;
            if (first == null) {
                first = e instanceof IOException ? (IOException) e : new IOException(e);
            }
            if (e instanceof WebDavClient.HttpException) {
                final int code = ((WebDavClient.HttpException) e).code;
                // Signed out, slow down, server full
                stop |= code == 401 || code == 429 || code == 507;
                serious += code >= 500 ? 1 : 0;
            } else if (e instanceof SocketException || e instanceof SocketTimeoutException
                    || e instanceof UnknownHostException || e instanceof SSLException) {
                serious++;
            }
            stop |= serious >= GIVE_UP_AFTER;
        }
    }

    private interface Job {
        void run(String path) throws IOException;
    }

    /** Runs the job for every path, a few at a time; what fails goes to {@code failures}. */
    private static void parallel(List<String> paths, final Failures failures, final Job job) {
        if (paths.isEmpty() || failures.stop) {
            return;
        }
        final ExecutorService pool = Executors.newFixedThreadPool(Math.min(DOWNLOAD_THREADS, paths.size()));
        for (final String path : new ArrayList<>(paths)) {
            pool.submit(() -> {
                if (failures.stop) {
                    return;
                }
                try {
                    job.run(path);
                } catch (Exception e) {
                    failures.add(path, e);
                }
            });
        }
        pool.shutdown();
        try {
            if (!pool.awaitTermination(30, TimeUnit.MINUTES)) {
                pool.shutdownNow();
                failures.add("", new IOException("Timed out"));
                failures.stop = true;
            }
        } catch (InterruptedException e) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
            failures.add("", e);
            failures.stop = true;
        }
    }

    /** The app's own settings, progress and marks, saved all the time: no copies of these. */
    private static boolean isAppFile(String path) {
        return path.startsWith(AppProfile.PROFILE_PREFIX);
    }

    /** The file for a path the server gave. Such paths are checked when parsed; this makes sure. */
    private static File localFile(File root, String path) throws IOException {
        if (!path.equals(WebDavClient.safePath(path))) {
            throw new IOException("Outside the folder: " + path);
        }
        return new File(root, path);
    }

    /** Tells a folder from another one made later at the same path; "" when the system can't. */
    private static String folderKey(File folder) {
        try {
            final Object key = Files.readAttributes(folder.toPath(), BasicFileAttributes.class).fileKey();
            return key == null ? "" : key.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Whether the file has other bytes than when it was synced. Its time alone does not say so: a
     * copy or restore tool gives a new one to old bytes, which then went over another device's edit.
     */
    private static boolean localEdited(File l, Synced s) throws IOException {
        if (l.length() != s.localSize) {
            return true;
        }
        final long modified = l.lastModified();
        if (modified == s.localModified) {
            return replacedInPlace(l, s);
        }
        if (s.localHash == null || !s.localHash.equals(hash(l))) {
            return true;
        }
        s.localModified = modified;
        s.localChange = changeTime(l);
        return false;
    }

    /**
     * Whether a file with the size and the time it was synced with has other bytes: an earlier
     * version unpacked from an archive that keeps file times. The system's own time of the change
     * tells which files to look into, as it can't be set; it moves for less than new content too.
     */
    private static boolean replacedInPlace(File l, Synced s) throws IOException {
        final long change = changeTime(l);
        if (change == 0 || change == s.localChange) {
            return false;
        }
        if (s.localChange != 0 && s.localHash != null && !s.localHash.equals(hash(l))) {
            return true;
        }
        s.localChange = change; // also for a record made before this was kept
        return false;
    }

    /** When the file, or anything the system keeps about it, last changed; 0 when it can't tell. */
    private static long changeTime(File file) {
        try {
            return ((FileTime) Files.getAttribute(file.toPath(), "unix:ctime")).toMillis();
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * The same bytes, but uploaded again since. Where the ETag is made of the content, only the
     * time shows that someone deleted the file and put it back.
     */
    private static boolean addedAgain(WebDavClient.Entry r, Synced s) {
        return r.modified != 0 && s.remoteModified != 0 && r.modified != s.remoteModified;
    }

    /** Whether every file here is as it was last synced: nothing was added or changed meanwhile. */
    private static boolean allSynced(File localRoot, State state) {
        final Map<String, File> now = new HashMap<>();
        listLocal(localRoot, "", now);
        if (!now.keySet().equals(state.files.keySet())) {
            return false;
        }
        for (Map.Entry<String, File> e : now.entrySet()) {
            final Synced s = state.files.get(e.getKey());
            if (s.localSize != e.getValue().length() || s.localModified != e.getValue().lastModified()) {
                return false;
            }
        }
        return true;
    }

    private static boolean remoteDiffers(WebDavClient.Entry r, Synced s) {
        if (r.etag != null && s.etag != null) {
            return !r.etag.equals(s.etag);
        }
        return r.size != s.remoteSize || r.modified != s.remoteModified;
    }

    /** &gt;0 when the server copy is newer, &lt;0 when the local one is, 0 within a second. */
    private static long newer(WebDavClient.Entry r, File l) {
        final long diff = r.modified - l.lastModified();
        return Math.abs(diff) < 1000 ? 0 : diff;
    }

    private static void record(State state, String path, WebDavClient.Entry r, File l, String hash) {
        final Synced s = new Synced();
        s.etag = r.etag;
        s.remoteSize = r.size;
        s.remoteModified = r.modified;
        s.localSize = l.length();
        s.localModified = l.lastModified();
        s.localChange = changeTime(l);
        s.localHash = hash;
        synchronized (state.files) {
            state.files.put(path, s);
        }
    }

    private static void listRemote(WebDavClient dav, String folder, Map<String, WebDavClient.Entry> files,
                                   Set<String> folders) throws IOException {
        final Deque<String> todo = new ArrayDeque<>();
        todo.push(folder);
        while (!todo.isEmpty()) {
            final String current = todo.pop();
            for (WebDavClient.Entry e : dav.list(current)) {
                if (e.path == null || e.path.isEmpty()) {
                    continue;
                }
                if (e.isFolder) {
                    if (folders.add(e.path)) {
                        todo.push(e.path);
                    }
                } else if (!e.path.endsWith(GFile.TEMP_SUFFIX)) {
                    files.put(e.path, e);
                }
            }
        }
    }

    private static void listLocal(File dir, String prefix, Map<String, File> files) {
        final File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            final String path = prefix.isEmpty() ? child.getName() : prefix + "/" + child.getName();
            if (child.isDirectory()) {
                listLocal(child, path, files);
            } else if (child.getName().endsWith(GFile.TEMP_SUFFIX)) {
                // Scratch file of an interrupted download
                child.delete();
            } else {
                files.put(path, child);
            }
        }
    }

    /** @return the SHA-256 of what was downloaded */
    private static String download(WebDavClient dav, String path, WebDavClient.Entry r, File file) throws IOException {
        final File temp = new File(file.getPath() + GFile.TEMP_SUFFIX);
        try {
            final String hash = fetch(dav, path, temp);
            moveInto(temp, file, r.modified);
            return hash;
        } finally {
            temp.delete();
        }
    }

    private static String fetch(WebDavClient dav, String path, File temp) throws IOException {
        final File parent = temp.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        final MessageDigest digest = sha256();
        try (InputStream is = new DigestInputStream(dav.get(path), digest)) {
            Files.copy(is, temp.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        return hex(digest);
    }

    private static void moveInto(File temp, File file, long modified) throws IOException {
        // All at once: the list may be drawing this book's cover from it right now
        Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        if (modified > 0) {
            // Best effort, shared storage often refuses; the record holds whatever time it got
            file.setLastModified(modified);
        }
    }

    /**
     * A book changed here and on the server: the newer version keeps the name, the other one goes
     * beside it under a name of its own, here and on the server. Which one is newer is a guess - a
     * server may show when a file was uploaded, not when it was edited - so neither is dropped.
     */
    private static void keepBoth(WebDavClient dav, File localRoot, String path, Map<String, WebDavClient.Entry> remote,
                                 Map<String, File> local, List<String> uploads, State state, List<File> fetched,
                                 Hooks hooks) throws IOException {
        final WebDavClient.Entry r = remote.get(path);
        final File l = local.get(path);
        final File temp = new File(l.getPath() + GFile.TEMP_SUFFIX);
        try {
            final String remoteHash = fetch(dav, path, temp);
            if (remoteHash.equals(hash(l))) {
                record(state, path, r, l, remoteHash); // the same edit on both sides
                return;
            }
            final boolean serverWins = newer(r, l) >= 0;
            final String copyPath = conflictPath(path, serverWins ? l.lastModified() : r.modified, local, remote);
            final File copy = localFile(localRoot, copyPath);
            hooks.log("\nKeep the other version: " + copyPath);
            if (serverWins) {
                Files.move(l.toPath(), copy.toPath());
                moveInto(temp, l, r.modified);
                record(state, path, r, l, remoteHash);
                fetched.add(l);
            } else {
                moveInto(temp, copy, r.modified);
                uploads.add(path);
            }
            fetched.add(copy);
            local.put(copyPath, copy);
            uploads.add(copyPath);
        } finally {
            temp.delete();
        }
    }

    /** "Book.epub" to "Book (conflicted copy 2026-12-22 101500).epub", a name neither side has yet. */
    static String conflictPath(String path, long time, Map<String, File> local, Map<String, WebDavClient.Entry> remote) {
        final int slash = path.lastIndexOf('/');
        int dot = path.lastIndexOf('.');
        if (path.toLowerCase(Locale.US).endsWith(".fb2.zip")) {
            dot = path.length() - ".fb2.zip".length();
        }
        final String base = dot > slash + 1 ? path.substring(0, dot) : path;
        final String ext = path.substring(base.length());
        final String mark = " (conflicted copy " + new SimpleDateFormat("yyyy-MM-dd HHmmss", Locale.US).format(new Date(time));
        String res = base + mark + ")" + ext;
        for (int n = 2; local.containsKey(res) || remote.containsKey(res); n++) {
            res = base + mark + " " + n + ")" + ext;
        }
        return res;
    }

    /**
     * Whether the server's file, of the same size, has the same bytes. Read only as far as they are
     * the same; of a big ZIP book (EPUB, CBZ, DOCX...) just the two ends: the list at its end holds
     * the checksums of everything in it, so a first sync does not download the library again.
     *
     * @param endsOnly the two ends will do for any big file
     */
    private static boolean sameContent(WebDavClient dav, String path, File l, boolean endsOnly) throws IOException {
        final long size = l.length();
        if (size > 4 * COMPARE_PART && (endsOnly || isZip(l))) {
            return samePart(dav.getRange(path, size - COMPARE_PART, COMPARE_PART), l, size - COMPARE_PART, COMPARE_PART)
                    && samePart(dav.getRange(path, 0, COMPARE_PART), l, 0, COMPARE_PART);
        }
        return samePart(dav.get(path), l, 0, size);
    }

    private static boolean isZip(File f) throws IOException {
        try (InputStream is = Files.newInputStream(f.toPath())) {
            return is.read() == 'P' && is.read() == 'K' && is.read() == 3 && is.read() == 4;
        }
    }

    private static boolean samePart(InputStream remote, File l, long from, long length) throws IOException {
        try (InputStream is = remote; RandomAccessFile file = new RandomAccessFile(l, "r")) {
            file.seek(from);
            final byte[] a = new byte[64 * 1024];
            final byte[] b = new byte[a.length];
            for (long left = length; left > 0; ) {
                final int n = is.read(a, 0, (int) Math.min(a.length, left));
                if (n < 0) {
                    return false;
                }
                file.readFully(b, 0, n);
                for (int i = 0; i < n; i++) {
                    if (a[i] != b[i]) {
                        return false;
                    }
                }
                left -= n;
            }
            return true;
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hash(File f) throws IOException {
        final MessageDigest digest = sha256();
        try (InputStream is = Files.newInputStream(f.toPath())) {
            final byte[] buffer = new byte[64 * 1024];
            for (int n = is.read(buffer); n >= 0; n = is.read(buffer)) {
                digest.update(buffer, 0, n);
            }
        }
        return hex(digest);
    }

    private static String hex(MessageDigest digest) {
        final StringBuilder b = new StringBuilder(64);
        for (byte x : digest.digest()) {
            b.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
        }
        return b.toString();
    }

    private static void upload(WebDavClient dav, String path, File l, WebDavClient.Entry r,
                               Set<String> remoteFolders, State state, Hooks hooks) throws IOException {
        hooks.log("\nUpload: " + path);
        final int slash = path.lastIndexOf('/');
        if (slash > 0) {
            final String parent = path.substring(0, slash);
            if (!remoteFolders.contains(parent)) {
                dav.mkdirs(parent);
                String p = parent;
                while (true) {
                    remoteFolders.add(p);
                    final int s = p.lastIndexOf('/');
                    if (s <= 0) break;
                    p = p.substring(0, s);
                }
            }
        }
        // Taken before the transfer: a book written while it uploads is uploaded again next time
        final long size = l.length();
        final long modified = l.lastModified();
        final long change = changeTime(l);
        final String hash = hash(l);
        String etag;
        try {
            etag = dav.put(path, l, r == null ? null : r.etag, r == null);
        } catch (WebDavClient.HttpException e) {
            if (e.code == 412) {
                // Another device changed or created it after the listing. The next sync sees
                // both changes and lets the newer one win.
                hooks.log("\nSkip upload (remote changed): " + path);
                return;
            }
            throw e;
        }
        WebDavClient.Entry after = null;
        try {
            after = dav.stat(path);
        } catch (IOException e) {
            WebDavLog.e(e);
        }
        final Synced s = new Synced();
        if (after != null && !isOurs(dav, path, l, size, etag, after, hooks)) {
            // The record is of the version that was uploaded: the next sync sees the server's differs
            hooks.log("\nChanged by another client meanwhile: " + path);
            s.etag = etag != null && !etag.equals(after.etag) ? etag : "replaced";
            s.remoteSize = -1;
        } else {
            s.etag = after != null && after.etag != null ? after.etag : etag;
            s.remoteSize = after != null ? after.size : size;
            s.remoteModified = after != null ? after.modified : 0; // unknown
        }
        s.localSize = size;
        s.localModified = modified;
        s.localChange = change;
        s.localHash = hash;
        synchronized (state.files) {
            state.files.put(path, s);
        }
    }

    /**
     * Whether what the server has right after an upload is what was uploaded, not what another
     * client has put over it in between. The ETag the upload was answered with says so; many
     * servers send none, and then the content is looked at.
     */
    private static boolean isOurs(WebDavClient dav, String path, File l, long size, String uploadEtag,
                                  WebDavClient.Entry after, Hooks hooks) {
        if (uploadEtag != null && uploadEtag.equals(after.etag)) {
            return true;
        }
        if (after.size != size) {
            return false;
        }
        try {
            return sameContent(dav, path, l, true);
        } catch (IOException e) {
            WebDavLog.e(e);
            return false; // the next sync finds out
        }
    }

    /** Cheap local fingerprint (paths, sizes, times) used to notice local edits. */
    static long localSignature(File root) {
        long hash = 1125899906842597L;
        final Deque<File> stack = new ArrayDeque<>();
        stack.push(root);
        while (!stack.isEmpty()) {
            final File[] children = stack.pop().listFiles();
            if (children == null) {
                continue;
            }
            for (File child : children) {
                hash = 31 * hash + child.getPath().hashCode();
                if (child.isDirectory()) {
                    stack.push(child);
                } else {
                    hash = 31 * hash + child.lastModified();
                    hash = 31 * hash + child.length();
                    hash = 31 * hash + changeTime(child);
                }
            }
        }
        return hash;
    }
}
