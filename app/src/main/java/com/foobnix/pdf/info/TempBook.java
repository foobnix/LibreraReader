package com.foobnix.pdf.info;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.foobnix.android.utils.IO;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.MyMath;
import com.foobnix.android.utils.Objects;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.dao2.FileMeta;
import com.foobnix.ext.CacheZipUtils.CacheDir;
import com.foobnix.ext.EbookMeta;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppBookmark;
import com.foobnix.model.AppSP;
import com.foobnix.model.MyPath;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.pdf.search.activity.msg.NotifyAllFragments;
import com.foobnix.sys.TempHolder;
import com.foobnix.tts.TTSEngine;
import com.foobnix.ui2.AppDB;
import com.foobnix.ui2.FileMetaCore;

import com.foobnix.LibreraApp;
import org.ebookdroid.common.settings.books.SharedBooks;
import org.greenrobot.eventbus.EventBus;

import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A book another app hands over as content - a browser's download, a mail attachment - is read
 * from a copy of its own, and that copy is not the reader's to keep: it is no book of the
 * Library or of Recent, and it goes when the book is closed. Only when the reader says so is it
 * saved to the download folder, and from then on it is a book like any other there.
 *
 * Progress and bookmarks are kept by the book's file name, so a copy saved under the same name
 * takes along where it was read to; one under another name is given them.
 */
public class TempBook {
    private static final String TAG = "TempBook";
    private static final String DIR = "Opened";

    /** A copy younger than this is not swept: it may be one being opened right now. */
    private static final long SWEEP_MIN_AGE = 60 * 1000;

    /** How long a closed copy waits: a reader opened again for a setting opens before then. */
    private static final long CLOSE_DELAY = 3000;

    private static final Map<String, Integer> readers = new ConcurrentHashMap<>();
    private static final Map<String, String> saved = new ConcurrentHashMap<>();
    private static final Handler handler = new Handler(Looper.getMainLooper());
    private static volatile String dirPath;

    public static File dir(Context c) {
        File root = c.getExternalFilesDir(null);
        if (root == null) {
            root = c.getFilesDir();
        }
        File dir = new File(root, DIR);
        dir.mkdirs();
        dirPath = dir.getPath() + "/";
        return dir;
    }

    /**
     * Whether this is a copy of a book handed over by another app. The copies lie directly in
     * their folder, and the path is resolved first: with ".." in it, a path can start with that
     * folder and still be a file somewhere else, which is not ours to delete.
     */
    public static boolean is(String path) {
        if (path == null) {
            return false;
        }
        if (dirPath == null && LibreraApp.context != null) {
            dir(LibreraApp.context);
        }
        if (dirPath == null || !path.startsWith(dirPath)) {
            return false;
        }
        try {
            final File dir = new File(dirPath).getCanonicalFile();
            return dir.equals(new File(path).getCanonicalFile().getParentFile());
        } catch (Exception e) {
            LOG.e(e);
            return false;
        }
    }

    /** A copy not saved yet: what the notice in the reader offers to keep. */
    public static boolean isUnsaved(String path) {
        return is(path) && !saved.containsKey(path);
    }

    /**
     * The book already in the download folder, the same name and size, as when it is opened from
     * the same mail a second time after it was saved: that one is read, and no copy is made.
     */
    public static File findSaved(String name, String size) {
        try {
            if (TxtUtils.isEmpty(name)) {
                return null;
            }
            long length = MyMath.longValueOfNoException(size);
            if (length <= 0) {
                return null;
            }
            File file = new File(BookCSS.get().downlodsPath, name);
            if (file.isFile() && file.canRead() && file.length() == length) {
                return file;
            }
            // A book of the Library, handed over by a file manager from its own folder
            FileMeta meta = AppDB.get().findLibraryBook(name, length, null, null);
            if (meta != null) {
                LOG.d(TAG, "findSaved", "in the Library", meta.getPath());
                return new File(meta.getPath());
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return null;
    }

    /**
     * The Library book this copy is, though the sending app named it otherwise: the same size and
     * the same title and author. That book is read, and the copy goes at once.
     */
    public static File findLibraryBook(File copy) {
        try {
            if (copy == null || !copy.isFile() || !is(copy.getPath())) {
                return null;
            }
            FileMeta meta = AppDB.get().findLibraryBook(copy.getName(), copy.length(), null, null);
            if (meta == null && AppDB.get().hasLibraryBookOfSize(copy.length())) {
                EbookMeta ebookMeta = FileMetaCore.get().getEbookMeta(copy.getPath(), CacheDir.ZipApp, true);
                if (ebookMeta != null && TxtUtils.isNotEmpty(ebookMeta.getTitle())) {
                    meta = AppDB.get().findLibraryBook(copy.getName(), copy.length(), ebookMeta.getTitle(), ebookMeta.getAuthor());
                }
            }
            if (meta == null) {
                return null;
            }
            LOG.d(TAG, "findLibraryBook", copy, meta.getPath());
            copy.delete();
            return new File(meta.getPath());
        } catch (Exception e) {
            LOG.e(e);
            return null;
        }
    }

    public static void readerOpened(String path) {
        if (!is(path)) {
            return;
        }
        synchronized (readers) {
            Integer count = readers.get(path);
            readers.put(path, count == null ? 1 : count + 1);
        }
        LOG.d(TAG, "readerOpened", path, readers.get(path));
    }

    public static void readerClosed(final String path) {
        if (!is(path)) {
            return;
        }
        synchronized (readers) {
            Integer count = readers.get(path);
            if (count == null || count <= 1) {
                readers.remove(path);
            } else {
                readers.put(path, count - 1);
            }
        }
        LOG.d(TAG, "readerClosed", path, readers.get(path));
        handler.postDelayed(() -> AppsConfig.executorService.execute(() -> {
            if (!readers.containsKey(path) && !isRead(path)) {
                discard(new File(path));
            }
        }), CLOSE_DELAY);
    }

    /** Read aloud with the reader closed: the copy is left for the next sweep. */
    private static boolean isRead(String path) {
        try {
            return path.equals(AppSP.get().lastBookPath) && TTSEngine.get().isPlaying();
        } catch (Exception e) {
            return false;
        }
    }

    /** Copies left behind by a process that went down with a book open. */
    public static void sweep(final Context c) {
        AppsConfig.executorService.execute(() -> {
            try {
                File[] files = dir(c).listFiles();
                if (files == null) {
                    return;
                }
                long now = System.currentTimeMillis();
                for (File file : files) {
                    if (readers.containsKey(file.getPath()) || isRead(file.getPath())) {
                        continue;
                    }
                    if (now - file.lastModified() < SWEEP_MIN_AGE) {
                        continue;
                    }
                    discard(file);
                }
            } catch (Exception e) {
                LOG.e(e);
            }
        });
    }

    private static synchronized void discard(File file) {
        final String path = file.getPath();
        LOG.d(TAG, "discard", path);
        try {
            SharedBooks.flush();
            final String to = saved.remove(path);
            if (to != null) {
                carryOver(path, to);
                if (path.equals(AppSP.get().lastBookPath)) {
                    AppSP.get().lastBookPath = to;
                }
            }
            // Kept by name: what was read here is the saved book's under the same name, or the
            // Library book's of that name, if it has one; else it goes with the copy.
            boolean keepRecords = to != null && ExtUtils.getFileName(to).equals(file.getName());
            if (!keepRecords && !AppDB.get().isNameUsedElsewhere(path)) {
                SharedBooks.deleteProgress(path);
                for (AppBookmark bookmark : BookmarksData.get().getBookmarksByBook(path)) {
                    BookmarksData.get().remove(bookmark);
                }
            }
            AppDB.get().deleteBy(path);
        } catch (Exception e) {
            LOG.e(e);
        }
        if (file.isFile() && !file.delete()) {
            LOG.d(TAG, "discard", "not deleted", path);
        }
    }

    /**
     * Saves the copy to the download folder and makes it a book of the Library: the same name,
     * unless another book has it. Run off the main thread. Returns where it went, null if not.
     */
    public static File save(String path) {
        File from = new File(path);
        if (!from.isFile()) {
            return null;
        }
        File dir = new File(BookCSS.get().downlodsPath);
        dir.mkdirs();

        File to = new File(dir, from.getName());
        if (!(to.isFile() && to.length() == from.length())) {
            String base = ExtUtils.getFileNameWithoutExt(from.getName());
            String ext = ExtUtils.getFileExtension(from.getName());
            for (int i = 1; to.exists(); i++) {
                to = new File(dir, base + " (" + i + ")" + (TxtUtils.isEmpty(ext) ? "" : "." + ext));
            }
            if (!IO.copyFile(from, to) || !to.isFile()) {
                LOG.d(TAG, "save", "copy failed", to);
                to.delete();
                return null;
            }
        }
        LOG.d(TAG, "save", path, to);

        saved.put(path, to.getPath());
        carryOver(path, to.getPath());

        FileMeta meta = FileMetaCore.createMetaIfNeed(to.getPath(), true);
        if (meta != null && (meta.getIsSearchBook() == null || !meta.getIsSearchBook())) {
            meta.setIsSearchBook(true);
            AppDB.get().update(meta);
        }
        AppDB.get().addRecent(to.getPath());
        TempHolder.listHash++;
        EventBus.getDefault().post(new NotifyAllFragments());
        return to;
    }

    /** Where it was read to, and its bookmarks, for a saved copy of another name. */
    private static void carryOver(String from, String to) {
        if (ExtUtils.getFileName(from).equals(ExtUtils.getFileName(to))) {
            return;
        }
        try {
            AppBook book = SharedBooks.load(from);
            AppBook copy = new AppBook(to);
            Objects.loadFromJson(copy, Objects.toJSONObject(book));
            copy.path = to;
            SharedBooks.saveNow(copy);

            for (AppBookmark bookmark : BookmarksData.get().getBookmarksByBook(from)) {
                bookmark.path = MyPath.toRelative(to);
                BookmarksData.get().add(bookmark);
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }
}
