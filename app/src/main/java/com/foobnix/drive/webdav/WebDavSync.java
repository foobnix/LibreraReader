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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.text.DateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Mirrors the local Librera folder (books, progress, bookmarks, settings) with a "Librera" folder
 * on a WebDAV server, the same folder layout the Google Drive sync uses.
 *
 * Unlike the Drive sync it is a three-way sync: for every file it remembers what both sides looked
 * like after the last sync (ETag and size on the server, size and modification time here). A side
 * that differs from that record changed; a file missing on one side but in the record was deleted
 * there. So it needs neither a server trash nor the server keeping file times, and works on any
 * WebDAV server. When both sides changed, the newer file wins, as on Drive.
 *
 * The record lives in the app's private files, never in the synced folder.
 */
public class WebDavSync {

    public static final String TAG = "WebDavSync";
    public static final String REMOTE_FOLDER = "Librera";
    private static final String STATE_FILE = "webdav-sync-state.json";
    private static final int DOWNLOAD_THREADS = 4;

    /** What a file looked like on both sides right after it was last synced. */
    static final class Synced {
        String etag;
        long remoteSize;
        long remoteModified;
        long localSize;
        long localModified;

        JSONObject toJson() throws Exception {
            final JSONObject o = new JSONObject();
            if (etag != null) o.put("e", etag);
            o.put("rs", remoteSize);
            o.put("rm", remoteModified);
            o.put("ls", localSize);
            o.put("lm", localModified);
            return o;
        }

        static Synced fromJson(JSONObject o) {
            final Synced s = new Synced();
            s.etag = o.has("e") ? o.optString("e") : null;
            s.remoteSize = o.optLong("rs");
            s.remoteModified = o.optLong("rm");
            s.localSize = o.optLong("ls");
            s.localModified = o.optLong("lm");
            return s;
        }
    }

    static final class State {
        String account = "";
        String rootEtag;
        long localSignature;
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

        if (!localRoot.exists()) {
            localRoot.mkdirs();
            hooks.log("\n Create local [Librera]");
        }

        final State state = loadState(stateFile, accountKey);

        WebDavClient.Entry folder;
        try {
            folder = root.stat(REMOTE_FOLDER);
        } catch (WebDavClient.HttpException e) {
            if (e.code != 404) {
                throw e;
            }
            root.mkcol(REMOTE_FOLDER);
            hooks.log("\n Create remote [Librera]");
            folder = root.stat(REMOTE_FOLDER);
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

        // A side that is suddenly empty while the record knows many files was most likely reset
        // (the server folder deleted, the storage not mounted) rather than emptied on purpose:
        // start over and merge instead of deleting everything on the other side.
        if (state.files.size() > 3 && (remote.isEmpty() || local.isEmpty())) {
            hooks.log("\nOne side is empty - merging without deletions");
            state.files.clear();
        }

        final List<String> downloads = new ArrayList<>();
        final List<String> uploads = new ArrayList<>();

        final Set<String> paths = new TreeSet<>();
        paths.addAll(local.keySet());
        paths.addAll(remote.keySet());
        paths.addAll(state.files.keySet());

        boolean changedLocally = false;
        try {
            for (String path : paths) {
                final File l = local.get(path);
                final WebDavClient.Entry r = remote.get(path);
                final Synced s = state.files.get(path);

                if (l == null && r == null) {
                    state.files.remove(path);
                    continue;
                }
                final boolean localChanged = l != null && (s == null || l.length() != s.localSize || l.lastModified() != s.localModified);
                final boolean remoteChanged = r != null && (s == null || remoteDiffers(r, s));

                if (l != null && r != null) {
                    if (s == null) {
                        if (l.length() == r.size && !path.endsWith(".json")) {
                            record(state, path, r, l); // the same book added on both sides
                        } else if (newer(r, l) > 0) {
                            downloads.add(path);
                        } else if (newer(r, l) < 0) {
                            uploads.add(path);
                        } else {
                            record(state, path, r, l);
                        }
                    } else if (localChanged && remoteChanged) {
                        hooks.log("\nChanged on both sides, newer wins: " + path);
                        if (newer(r, l) >= 0) {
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
                    if (s == null || localChanged) {
                        uploads.add(path);
                    } else {
                        hooks.log("\nDelete local: " + path);
                        l.delete();
                        state.files.remove(path);
                        changedLocally = true;
                    }
                } else {
                    if (s == null || remoteChanged) {
                        downloads.add(path);
                    } else {
                        hooks.log("\nDelete remote: " + path);
                        dav.delete(path);
                        state.files.remove(path);
                    }
                }
            }

            final List<File> fetched = Collections.synchronizedList(new ArrayList<File>());
            try {
                downloadAll(dav, localRoot, remote, downloads, state, fetched, hooks);
            } finally {
                for (File file : fetched) {
                    hooks.downloaded(file);
                }
                changedLocally |= !fetched.isEmpty();
            }

            for (String path : uploads) {
                upload(dav, path, local.get(path), remote.get(path), remoteFolders, state, hooks);
            }
        } finally {
            state.rootEtag = rootEtag;
            state.localSignature = localSignature(localRoot);
            saveState(stateFile, state);
            if (changedLocally) {
                hooks.localChanged();
            }
        }
        hooks.log("\nWebDAV end: " + DateFormat.getTimeInstance().format(new Date()));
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

    private static void record(State state, String path, WebDavClient.Entry r, File l) {
        final Synced s = new Synced();
        s.etag = r.etag;
        s.remoteSize = r.size;
        s.remoteModified = r.modified;
        s.localSize = l.length();
        s.localModified = l.lastModified();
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
                    folders.add(e.path);
                    todo.push(e.path);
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

    private static void downloadAll(final WebDavClient dav, final File localRoot,
                                    final Map<String, WebDavClient.Entry> remote, List<String> paths,
                                    final State state, final List<File> fetched, final Hooks hooks) throws IOException {
        if (paths.isEmpty()) {
            return;
        }
        final ExecutorService pool = Executors.newFixedThreadPool(Math.min(DOWNLOAD_THREADS, paths.size()));
        final AtomicReference<Exception> failure = new AtomicReference<>();
        for (final String path : paths) {
            pool.submit(() -> {
                if (failure.get() != null) {
                    return;
                }
                try {
                    final WebDavClient.Entry r = remote.get(path);
                    final File file = new File(localRoot, path);
                    hooks.log("\nDownload: " + path);
                    download(dav, path, r, file);
                    record(state, path, r, file);
                    fetched.add(file);
                } catch (Exception e) {
                    WebDavLog.e(e);
                    failure.compareAndSet(null, e);
                }
            });
        }
        pool.shutdown();
        try {
            if (!pool.awaitTermination(30, TimeUnit.MINUTES)) {
                pool.shutdownNow();
                failure.compareAndSet(null, new IOException("Download timed out"));
            }
        } catch (InterruptedException e) {
            pool.shutdownNow();
            Thread.currentThread().interrupt();
            failure.compareAndSet(null, e);
        }
        final Exception e = failure.get();
        if (e != null) {
            throw e instanceof IOException ? (IOException) e : new IOException(e);
        }
    }

    private static void download(WebDavClient dav, String path, WebDavClient.Entry r, File file) throws IOException {
        final File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        final File temp = new File(file.getPath() + GFile.TEMP_SUFFIX);
        try (InputStream is = dav.get(path)) {
            Files.copy(is, temp.toPath(), StandardCopyOption.REPLACE_EXISTING);
            // All at once: the list may be drawing this book's cover from it right now
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
            if (r.modified > 0) {
                // Best effort, shared storage often refuses; the record holds whatever time it got
                file.setLastModified(r.modified);
            }
        } finally {
            temp.delete();
        }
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
        s.etag = after != null && after.etag != null ? after.etag : etag;
        s.remoteSize = after != null ? after.size : size;
        s.remoteModified = after != null ? after.modified : modified;
        s.localSize = size;
        s.localModified = modified;
        synchronized (state.files) {
            state.files.put(path, s);
        }
    }

    /** Cheap local fingerprint (paths, sizes, mtimes) used to notice local edits. */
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
                }
            }
        }
        return hash;
    }
}
