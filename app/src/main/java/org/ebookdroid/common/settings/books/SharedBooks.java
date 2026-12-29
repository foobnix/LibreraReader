package org.ebookdroid.common.settings.books;

import android.os.Looper;

import com.foobnix.android.utils.IO;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.Objects;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppProfile;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.ui2.AppDB;

import org.librera.LinkedJSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Set;
import java.util.HashSet;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class SharedBooks {


    public static void updateProgress(List<FileMeta> list1, boolean updateTime, int limit) {
        // The limit is kept in the signature for callers that still pass one, but every book
        // is refreshed now: the files behind it are read once for the whole list rather than
        // once per book, so the cut that used to pay for itself no longer buys anything - and
        // a book below it was left showing whatever the database happened to hold.
        final List<FileMeta> list = list1;

        long a = System.currentTimeMillis();
        preloadAll();

        // Only the books whose bar has actually moved are written back: the whole shelf was
        // being rewritten row by row on every refresh, for a handful of changes at most.
        final List<AppDB.Progress> changed = new ArrayList<>();
        for (FileMeta meta : list) {
            try {
                // Just read from every file: a book with no record in them is not looked for
                // again, file by file, as load() would
                AppBook book = cache.get(ExtUtils.getFileName(meta.getPath()));
                if (book == null) {
                    book = keysOnDisk.contains(ExtUtils.getFileName(meta.getPath())) ? SharedBooks.load(meta.getPath())
                            : new AppBook(meta.getPath());
                }
                final Float was = meta.getIsRecentProgress();
                final Long wasTime = meta.getIsRecentTime();
                if (was == null || was != book.getPercent() || (updateTime && (wasTime == null || wasTime != book.t))) {
                    changed.add(new AppDB.Progress(meta, was, book.getPercent(), book.t));
                }
            } catch (Exception e) {
                LOG.e(e);
            }
        }
        // Only the position goes in: the rest of the row may have changed since it was loaded
        AppDB.get().writeProgress(changed, updateTime);
        long b = System.currentTimeMillis() - a;
        LOG.d("updateProgress-time:", list.size(), changed.size(), b / 1000.0);
    }

    public static Map<String, AppBook> cache = new ConcurrentHashMap<>();

    /**
     * How far ahead of this device's clock another device's timestamp may be before it is
     * treated as wrong. Devices merge by "whose record is newest", so one with its clock set
     * years forward would otherwise win every book for good, and no amount of reading here
     * would ever take a position back.
     */
    public static final long CLOCK_TOLERANCE = 24L * 60 * 60 * 1000;

    /**
     * Which of a book's records across devices carries the position: the newest of them,
     * passing over any stamped further ahead than {@link #CLOCK_TOLERANCE}. Returns -1 when
     * there is nothing to choose from - every record was in the future, or there were none.
     */
    public static int newestRecord(long[] times, long now) {
        int newest = -1;
        for (int i = 0; i < times.length; i++) {
            if (times[i] > now + CLOCK_TOLERANCE) {
                continue;
            }
            if (newest == -1 || times[i] >= times[newest]) {
                newest = i;
            }
        }
        return newest;
    }

    /** The content last written for each book, so an unchanged book is not written again. */
    public static final Map<String, Integer> written = new ConcurrentHashMap<>();

    /**
     * Whether this book has changed since it was last written. One book's write used to be
     * skipped because a different book had just been written with the same content: the last
     * hash was held in a single slot shared by every book, rather than one apiece.
     */
    public static boolean hasChanged(String key, int hash) {
        final Integer previous = written.get(key);
        if (previous != null && previous == hash) {
            return false;
        }
        written.put(key, hash);
        return true;
    }

    /** Every book the progress files had a record of when {@link #preloadAll} last read them. */
    private static volatile Set<String> keysOnDisk = Collections.emptySet();

    /** When each progress file was last read, so an unchanged one is not read again. */
    private static final Map<String, Long> lastRead = new ConcurrentHashMap<>();

    /**
     * Reads every device's progress file once and merges them into the cache.
     *
     * {@link #load(String)} opens and parses all of them for a single book, so refreshing a
     * list of books cost books x devices file reads - which is why callers only ever refreshed
     * the first few, and why a book below that cut kept whatever the database had. Read the
     * other way round the whole library costs one pass over each file.
     *
     * The merge is the same rule {@link #load(String)} applies: the record with the newest
     * time carries the position, and this device's own record carries it if it has one.
     */
    public static void preloadAll() {
        preloadAll(false);
    }

    public static void preloadAll(boolean force) {
        final List<File> files = AppProfile.getAllFiles(AppProfile.APP_PROGRESS_JSON);

        // Nothing has been written since the last pass, so the answer is the one already held.
        if (!force && !hasChangedOnDisk(files)) {
            LOG.d("SharedBooks-preloadAll", "unchanged", cache.size());
            return;
        }

        final Map<String, List<AppBook>> records = new HashMap<>();
        final Map<String, AppBook> ours = new HashMap<>();
        final Set<String> keys = new HashSet<>();

        for (File file : files) {
            final boolean isThisDevice = file.equals(AppProfile.syncProgress);
            final LinkedJSONObject obj = IO.readJsonObject(file);
            for (String key : obj.keySet()) {
                keys.add(key);
                final AppBook book = load(obj, key);
                if (TxtUtils.isEmpty(book.path)) {
                    continue;
                }
                List<AppBook> forKey = records.get(key);
                if (forKey == null) {
                    forKey = new ArrayList<>();
                    records.put(key, forKey);
                }
                forKey.add(book);
                if (isThisDevice) {
                    ours.put(key, book);
                }
            }
            lastRead.put(file.getPath(), file.lastModified());
        }

        for (Map.Entry<String, List<AppBook>> entry : records.entrySet()) {
            final AppBook merged = merge(entry.getValue(), ours.get(entry.getKey()));
            if (merged == null) {
                continue;
            }

            // A book just closed is written to its file on a background thread, so a pass over
            // the files can still be reading the page before it. What is already in hand wins
            // if it is the newer of the two, or the reader would watch the page they just left
            // turn back into the one before it.
            final AppBook held = cache.get(entry.getKey());
            if (held != null && held.t > merged.t) {
                continue;
            }
            cache.put(entry.getKey(), merged);
        }
        keysOnDisk = keys;
        LOG.d("SharedBooks-preloadAll", cache.size());
    }

    /**
     * The record that carries the position, out of every device's record of one book. This
     * device's own record is the one handed back where it has one, so its zoom, crop and lock
     * are kept, but the position and time come from whichever record is newest.
     */
    private static AppBook merge(List<AppBook> forKey, AppBook own) {
        final long[] times = new long[forKey.size()];
        for (int i = 0; i < times.length; i++) {
            times[i] = forKey.get(i).t;
        }
        final int newest = newestRecord(times, System.currentTimeMillis());
        if (newest == -1) {
            return null;
        }
        final AppBook best = forKey.get(newest);
        if (own == null) {
            return best;
        }
        own.p = best.p;
        own.pt = best.pt;
        // The exact place travels with the percentage it belongs to, or a device would show the
        // newest percentage anchored by an older device's place
        own.cfi = best.cfi;
        own.t = Math.max(best.t, own.t);
        return own;
    }

    private static boolean hasChangedOnDisk(List<File> files) {
        if (lastRead.size() != files.size()) {
            return true;
        }
        for (File file : files) {
            final Long seen = lastRead.get(file.getPath());
            if (seen == null || seen != file.lastModified()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Writes one book's progress into the row the lists are drawn from. The files are what the
     * devices agree on, the row is only what the screen reads, and nothing refreshed the row
     * for a book outside the recent and favourite lists - so a book read and closed kept its
     * old bar in the library until the whole shelf was scanned again.
     */
    public static void syncToDb(String path) {
        if (TxtUtils.isEmpty(path)) {
            return;
        }
        try {
            writeRow(path, load(path).getPercent());
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /** The rows' own thread: in the order they were asked for, and behind nothing slower. */
    private static final ExecutorService rows = Executors.newSingleThreadExecutor(r -> new Thread(r, "@T ProgressRows"));

    /**
     * The same, not waited for. The reader asks this on the main thread at every page turn and as
     * it leaves the screen, and there a database busy with a library scan, or storage slow to
     * write, froze the app (ANR in saveCurrentPageAsync, 10.2.51). The position is taken now.
     */
    public static void syncToDbInBackground(AppBook book) {
        if (book == null || TxtUtils.isEmpty(book.path)) {
            return;
        }
        final String path = book.path;
        final float progress = book.getPercent();
        rows.execute(() -> writeRow(path, progress));
    }

    /**
     * Waits a moment for the rows still being written: a shelf read as the reader closes would
     * show the position before. Not on the main thread, which goes on without waiting.
     */
    public static void awaitRows() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return;
        }
        try {
            rows.submit(() -> {
            }).get(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    private static void writeRow(String path, float progress) {
        try {
            final FileMeta meta = AppDB.get().getOrCreate(path);
            meta.setIsRecentProgress(progress);
            AppDB.get().update(meta);
            LOG.d("SharedBooks-syncToDb", path, progress);
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public static void deleteProgress(String path) {
        final String key = ExtUtils.getFileName(path);
        synchronized (fileLock) {
            // A record still waiting to be written would put the book straight back.
            synchronized (pending) {
                pending.remove(key);
            }
            written.remove(key);
            cache.clear();
            for (File fileName : AppProfile.getAllFiles(AppProfile.APP_PROGRESS_JSON)) {
                LinkedJSONObject linkedJsonObject = IO.readJsonObject(fileName);
                if (linkedJsonObject.has(key)) {
                    linkedJsonObject.remove(key);
                    IO.writeObjSync(fileName, linkedJsonObject);
                    LOG.d("deleteProgress", path);
                }
            }
        }
    }

    /**
     * The pages the book was laid out in when last read here, 0 if it never was. Only what is
     * already held: a book card asks on the main thread, and the list loads every record first.
     */
    public static int pagesRead(String path) {
        if (path == null) {
            return 0;
        }
        final AppBook book = cache.get(ExtUtils.getFileName(path));
        return book != null ? book.pc : 0;
    }

    public static AppBook load(String fileName) {
        LOG.d("SharedBooks-load", fileName);

        // Keyed by the name the progress files themselves are keyed by, not by the full path.
        // Saving keys by that name, so a cache keyed by path was never the one a save updated:
        // a book closed at a new page went on being read back at the old one until something
        // else cleared the cache.
        final String key = ExtUtils.getFileName(fileName);
        AppBook cached = cache.get(key);
        if (cached != null) {
            LOG.d("SharedBooks-load-from-cache", fileName);
            // The record is shared by every file of that name; the path is whose it is now.
            cached.path = fileName;
            return cached;
        }

        AppBook res = new AppBook(fileName);
        // No record of it in the files, as they were when all of them were read: a book never
        // opened. The scan asks this for every book in the library, and each one cost a parse of
        // every device's progress file.
        if (!keysOnDisk.contains(key) && !lastRead.isEmpty()
                && !hasChangedOnDisk(AppProfile.getAllFiles(AppProfile.APP_PROGRESS_JSON))) {
            cache.put(key, res);
            return res;
        }
        AppBook original = null;

        for (File file : AppProfile.getAllFiles(AppProfile.APP_PROGRESS_JSON)) {
            final AppBook load = load(IO.readJsonObject(file), fileName);
            if (TxtUtils.isEmpty(load.path)) {
                continue;
            }
            load.path = fileName;

            if (file.equals(AppProfile.syncProgress)) {
                original = load;
            }

            if (load.t >= res.t) {
                res = load;
            }
        }
        if (original != null) {
            original.p = res.p;
            original.pt = res.pt;
            original.cfi = res.cfi;
            original.t = Math.max(res.t, original.t);
            LOG.d("SharedBooks-load1 original", fileName, res.p);
            cache.put(key, original);
            return original;
        }

        LOG.d("SharedBooks-load1 general", fileName, res.p);
        cache.put(key, res);
        return res;

    }

    private static AppBook load(LinkedJSONObject obj, String fileName) {
        AppBook bs = new AppBook(fileName);
        try {

            LOG.d("SharedBooks-load", bs.path);
            final String key = ExtUtils.getFileName(fileName);
            if (!obj.has(key)) {
                return bs;
            }
            final LinkedJSONObject rootObj = obj.getJSONObject(key);
            Objects.loadFromJson(bs, rootObj);
        } catch (Exception e) {
            LOG.e(e);
        }
        return bs;
    }

    public static void save(AppBook bs) {
        save(bs, true);
    }

    /** The same, written before this returns: for a thread of its own that may not live long. */
    public static void saveNow(AppBook bs) {
        save(bs, false);
    }

    /**
     * Each book's newest record not yet in this device's progress file. A save only ever adds
     * to it, and whichever write comes next takes all of it.
     *
     * A save used to read the file, put its book in and hand the whole file to a background
     * write. Two saves close together - the reader's and the read-aloud service's, or two books -
     * each read the file before the other's write had landed, and whichever wrote last put back
     * the position the other had just moved on from. Writes queued in one order and run in
     * another did the same. Now the file is only ever read and written by one write at a time,
     * and a write carries the newest record of every book, so its order no longer matters.
     */
    private static final Map<String, LinkedJSONObject> pending = new LinkedHashMap<>();

    /** Held for the whole read-and-write of this device's progress file. */
    private static final Object fileLock = new Object();

    /**
     * The progress file's own thread. It used to share the app's one worker with page rendering
     * and outline loading, so a page turned just before the phone was locked could wait behind
     * them - and be lost with the process if the system killed it in the background first.
     */
    private static final ExecutorService writer = Executors.newSingleThreadExecutor(r -> new Thread(r, "@T SharedBooks"));

    private static void save(AppBook bs, boolean inBackground) {
        if (bs == null) {
            LOG.d("SharedBooks-Save", "null");
            return;
        }

        if (TxtUtils.isEmpty(bs.path)) {
            LOG.d("Can't save AppBook");
            return;
        }

        if (bs.p < 0 || (bs.p > 1 && !bs.isPageNumber())) {
            bs.p = 0;
        }

        final String fileName = ExtUtils.getFileName(bs.path);
        if (!hasChanged(fileName, bs.hashCode())) {
            LOG.d("SharedBooks-Save", "skip", bs.path);
            return;
        }
        LOG.d("SharedBooks-Save", "inBackground " + inBackground);

        try {
            // Taken now, on the thread that changed it: the write may run later, and must write
            // the record as it is at this save, not as it is by then.
            final LinkedJSONObject value = Objects.toJSONObject(bs);
            cache.put(fileName, bs);
            synchronized (pending) {
                pending.put(fileName, value);
            }
            LOG.d("SharedBooks-Save", value);

            // Our own file is about to change, so the next pass over the files has to read it
            // again rather than trust what it read last time.
            lastRead.remove(AppProfile.syncProgress.getPath());

            if (inBackground) {
                writer.execute(SharedBooks::flush);
            } else {
                flush();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /** Writes every record still waiting into this device's progress file, in one pass. */
    public static void flush() {
        synchronized (fileLock) {
            final Map<String, LinkedJSONObject> batch;
            synchronized (pending) {
                if (pending.isEmpty()) {
                    return;
                }
                batch = new LinkedHashMap<>(pending);
                pending.clear();
            }
            boolean ok = false;
            try {
                final LinkedJSONObject obj = IO.readJsonObject(AppProfile.syncProgress);
                for (Map.Entry<String, LinkedJSONObject> entry : batch.entrySet()) {
                    obj.put(entry.getKey(), entry.getValue());
                }
                ok = IO.writeObjSync(AppProfile.syncProgress, obj);
                LOG.d("SharedBooks-flush", ok ? "written" : "failed", batch.keySet());
            } catch (Exception e) {
                LOG.e(e);
            }
            if (!ok) {
                keepForTheNextWrite(batch);
            }
        }
    }

    /**
     * A write that failed - storage full, the file or its folder not writable for a moment -
     * left the old positions on disk, while each book's content was already marked written. A
     * save of the same page again was then skipped as unchanged, and the old position stayed
     * for good: back to it after a restart, and on every other device. The records go back to
     * wait for the next write, and the books are no longer taken as written.
     */
    private static void keepForTheNextWrite(Map<String, LinkedJSONObject> batch) {
        synchronized (pending) {
            for (Map.Entry<String, LinkedJSONObject> entry : batch.entrySet()) {
                // A save since then has a newer record of the book waiting, and it marked that
                // one as written itself
                if (!pending.containsKey(entry.getKey())) {
                    pending.put(entry.getKey(), entry.getValue());
                    written.remove(entry.getKey());
                }
            }
        }
    }

}
