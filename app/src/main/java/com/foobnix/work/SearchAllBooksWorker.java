package com.foobnix.work;

import static com.foobnix.pdf.info.AppsConfig.SEARCH_FRAGMENT_WORKER_NAME;
import static com.foobnix.pdf.info.AppsConfig.WORKER_POLICY;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.core.util.Pair;
import androidx.work.Data;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.WorkerParameters;

import com.foobnix.android.utils.JsonDB;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.dao2.FileMeta;
import com.foobnix.ext.CacheZipUtils;
import com.foobnix.ext.EbookMeta;
import com.foobnix.mobi.parser.IOUtils;
import com.foobnix.model.AppData;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.model.SimpleMeta;
import com.foobnix.model.Tags2;
import com.foobnix.pdf.info.Clouds;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.IMG;
import com.foobnix.pdf.info.Prefs;
import com.foobnix.pdf.info.io.SearchCore;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.sys.ImageExtractor;
import com.foobnix.sys.TempHolder;
import com.foobnix.ui2.AppDB;
import com.foobnix.ui2.FileMetaCore;

import org.ebookdroid.BookType;
import org.ebookdroid.common.settings.books.SharedBooks;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Map;


public class SearchAllBooksWorker extends MessageWorker {

    Handler handler;
    List<FileMeta> itemsMeta;
    private volatile int metaDone;
    private volatile int metaTotal;

    /** Books read since the last save: saved in batches, so a killed scan keeps what it read. */
    private static final int SAVE_EVERY_BOOKS = 50;
    private static final long SAVE_EVERY_MS = 2000;
    private static final String KEY_RESUME = "resume";

    public SearchAllBooksWorker(@NonNull Context context, @NonNull WorkerParameters workerParams) {
        super(context, workerParams);
        handler = new Handler(Looper.getMainLooper());

    }

    /** A scan was started in this process: what the resume file says is about that one. */
    private static volatile boolean startedInThisProcess;

    public static void run(Context context) {
        startedInThisProcess = true;

        OneTimeWorkRequest workRequest = new OneTimeWorkRequest
                .Builder(SearchAllBooksWorker.class).build();

        WorkManager.getInstance(context)
                .enqueueUniqueWork(SEARCH_FRAGMENT_WORKER_NAME, WORKER_POLICY, workRequest);
    }


    /**
     * The last scan of this profile, started before the app was last killed, did not finish. Not
     * the "search was not complete" flag: when the system stops the work before it kills the app -
     * the app swiped away on Samsung - the scan ends as cancelled and clears that flag.
     */
    public static boolean canResume(Context context) {
        return !startedInThisProcess && LibraryScanResume.read(context).isFor(AppProfile.getCurrent());
    }

    /** Carries on with the stopped scan: the books it had read are not read again. */
    public static void resume(Context context) {
        startedInThisProcess = true;
        OneTimeWorkRequest workRequest = new OneTimeWorkRequest.Builder(SearchAllBooksWorker.class)
                .setInputData(new Data.Builder().putBoolean(KEY_RESUME, true).build())
                .build();
        WorkManager.getInstance(context).enqueueUniqueWork(SEARCH_FRAGMENT_WORKER_NAME, WORKER_POLICY, workRequest);
    }

    /** Takes out of the paths to remove every book of a folder that was not listed in full. */
    private static void removeUnlisted(Set<String> paths, List<String> unlisted) {
        if (unlisted.isEmpty()) {
            return;
        }
        for (java.util.Iterator<String> it = paths.iterator(); it.hasNext(); ) {
            final String path = it.next();
            for (String folder : unlisted) {
                if (SearchCore.isInSafFolder(path, folder)) {
                    it.remove();
                    break;
                }
            }
        }
    }

    public boolean doWorkInner() {
        LOG.d("worker-starts","SearchAllBooksWorker");
        String errorID = AppProfile.getCurrent();
        Prefs.get().put(errorID, 0);
        final LibraryScanResume resume = LibraryScanResume.read(getApplicationContext());
        final String workId = getId().toString();
        // Run again by WorkManager after the system stopped it, or resumed by the library screen
        final boolean isResume = resume.isFor(errorID)
                && (workId.equals(resume.workId) || getInputData().getBoolean(KEY_RESUME, false));
        // The books the stopped run of this scan had already read, by path
        final Map<String, FileMeta> alreadyRead = new HashMap<>();
        // Every book in the library when this scan carries on, by path
        final Set<String> inLibrary = new java.util.HashSet<>();
        Set<String> skip = Collections.emptySet();
        try {
            // First: in a process WorkManager started with no screen open the profile is not
            // read yet, and Tags2.migration() failed on its null folders
            AppProfile.init(getApplicationContext());
            Tags2.migration();
            final ListedBooks listed = new ListedBooks(AppDB.get().getAllPaths(), AppData.get().getAllExcluded());
            itemsMeta = listed;

            if (isResume) {
                for (FileMeta m : AppDB.get().getAll()) {
                    inLibrary.add(m.getPath());
                    final Integer state = m.getState();
                    if (state != null && state == FileMetaCore.STATE_FULL) {
                        alreadyRead.put(m.getPath(), m);
                    }
                }
                LOG.d("SearchAllBooksWorker", "resume", alreadyRead.size(), "stopped on", resume.current);
                skip = resume.carryOn(workId);
                LOG.d("SearchAllBooksWorker", "resume skip", skip);
            }

            ImageExtractor.clearErrors();
            if (!isResume) {
                // Covers of the books already read stay right: kept when the scan carries on
                IMG.clearDiscCache();
            }

            handler.post(new Runnable() {
                @Override
                public void run() {
                    IMG.clearMemoryCache();
                }
            });


            // A scan that carries on keeps the library: WorkManager starts a killed scan again
            // when the app starts, and the app cancels it at once - a run that emptied the table
            // first lost every book read so far. A scan from the beginning empties it only once
            // every folder is listed, below, and keeps the books of a folder it could not list
            if (!isResume) {
                resume.start(workId, errorID);
            }
            // Added folders whose provider did not list them in full: offline, the permission
            // lost, or still fetching. Their books are not gone, and stay in the library.
            final List<String> unlisted = new ArrayList<>();


            itemsMeta.clear();

            handler.post(timer);
            LOG.d("SearchAllBooksWorker","searchPaths-all", 3, BookCSS.get().searchPathsJson);
            listed.walking = true;
            for (final String path : AppProfile.libraryFolders()) {
                if (path == null) {
                    continue;
                }
                if (ExtUtils.isExteralSD(path)) {
                    LOG.d("Search in storage: " + path);
                    if (!SearchCore.searchSaf(itemsMeta, getApplicationContext(), path, ExtUtils.seachExts, this::isStopped)) {
                        LOG.d("SearchAllBooksWorker", "not listed in full, its books are kept", path);
                        unlisted.add(path);
                    }
                    if (isStopped()) {
                        return false;
                    }
                    continue;
                }
                final File root = new File(path);
                if (root.isDirectory()) {
                    LOG.d("Search in: " + root.getPath());
                    SearchCore.search(itemsMeta, root, ExtUtils.seachExts);
                    if (isStopped()) {
                        return false;
                    }
                }
            }
            listed.walking = false;
            if (itemsMeta.isEmpty() && unlisted.isEmpty()) {
                File downloadsDir = AppSP.get().getTempDownloadBooks(getApplicationContext());
                downloadsDir.mkdirs();

                try {
                    String[] books = getApplicationContext().getAssets().list("books");
                    for(String book:books) {
                        File outFile = new File(downloadsDir, book);
                        FileOutputStream out = new FileOutputStream(outFile);
                        IOUtils.copyClose(getApplicationContext().getAssets().open("books/"+book), out);
                        LOG.d("copyBook", book,outFile );
                    }
                }catch (Exception e){
                    LOG.e(e);
                }

                SearchCore.search(itemsMeta, downloadsDir, ExtUtils.seachExts);
            }

            for (FileMeta meta : itemsMeta) {
                meta.setIsSearchBook(true);
            }

            final List<SimpleMeta> allExcluded = AppData.get().getAllExcluded();

            if (TxtUtils.isListNotEmpty(allExcluded)) {
                for (FileMeta meta : itemsMeta) {
                    if (isStopped()) {
                        return false;
                    }
                    if (allExcluded.contains(SimpleMeta.SyncSimpleMeta(meta.getPath()))) {
                        meta.setIsSearchBook(false);
                    }
                }
            }

            final List<FileMeta> allSyncBooks = AppData.get().getAllSyncBooks();
            if (TxtUtils.isListNotEmpty(allSyncBooks)) {
                for (FileMeta meta : itemsMeta) {
                    for (FileMeta sync : allSyncBooks) {
                        if (isStopped()) {
                            return false;
                        }
                        if (meta.getTitle().equals(sync.getTitle()) && !meta.getPath().equals(sync.getPath())) {
                            meta.setIsSearchBook(false);
                            LOG.d("Worker", "remove-dublicate", meta.getPath());
                        }
                    }

                }
            }


            itemsMeta.addAll(AppData.get().getAllFavoriteFiles(false));
            itemsMeta.addAll(AppData.get().getAllFavoriteFolders());


            boolean replaced = false;
            if (isResume) {
                // A book the stopped run read, and that has not changed since, is not read again
                int kept = 0;
                for (ListIterator<FileMeta> it = itemsMeta.listIterator(); it.hasNext(); ) {
                    final FileMeta meta = it.next();
                    final FileMeta read = alreadyRead.get(meta.getPath());
                    if (read == null) {
                        continue;
                    }
                    final long size;
                    final long date;
                    if (ExtUtils.isExteralSD(meta.getPath())) {
                        // The walk that found it filled these in from the provider's answer
                        size = meta.getSize() != null ? meta.getSize() : -1;
                        date = meta.getDate() != null ? meta.getDate() : -1;
                    } else {
                        final File file = new File(meta.getPath());
                        size = file.length();
                        date = file.lastModified();
                    }
                    if (read.getSize() != null && read.getSize() == size && read.getDate() != null && read.getDate() == date) {
                        read.setIsSearchBook(meta.getIsSearchBook());
                        it.set(read);
                        kept++;
                    }
                }
                alreadyRead.clear();
                // What the walk no longer finds goes, as a scan from the beginning drops it
                for (FileMeta meta : itemsMeta) {
                    inLibrary.remove(meta.getPath());
                }
                removeUnlisted(inLibrary, unlisted);
                AppDB.get().deleteByPaths(inLibrary);
                LOG.d("SearchAllBooksWorker", "resume kept", kept, "of", itemsMeta.size(), "gone", inLibrary.size());
                inLibrary.clear();
            } else if (unlisted.isEmpty()) {
                // In one go: the library screen, refreshed as the scan goes, never finds it empty
                AppDB.get().replaceAll(itemsMeta);
                replaced = true;
            } else {
                final Set<String> gone = new java.util.HashSet<>();
                for (FileMeta m : AppDB.get().getAll()) {
                    gone.add(m.getPath());
                }
                for (FileMeta found : itemsMeta) gone.remove(found.getPath());
                removeUnlisted(gone, unlisted);
                AppDB.get().deleteByPaths(gone);
                LOG.d("SearchAllBooksWorker", "kept the books of", unlisted);
            }

            if (!replaced) {
                AppDB.get().saveScanned(itemsMeta);
            }

            handler.removeCallbacks(timer);

            sendFinishMessage();

            metaDone = 0;
            metaTotal = itemsMeta.size();
            handler.post(refreshTimer);

            for (FileMeta meta : itemsMeta) {
                if (isStopped()) {
                    return false;
                }
                // A book on added storage has no file to measure; the walk that found it filled
                // these in from the provider's own answer.
                if (ExtUtils.isExteralSD(meta.getPath())) {
                    continue;
                }
                final Integer state = meta.getState();
                if (state != null && state == FileMetaCore.STATE_FULL) {
                    continue;
                }
                File file = new File(meta.getPath());
                FileMetaCore.get().upadteBasicMeta(meta, file);
            }

            AppDB.get().updateScanned(itemsMeta);
            sendFinishMessage();


            if (!readFullMeta(resume, skip)) {
                return false;
            }
            // Every book is read: the library is shown as it is while the rest finishes
            handler.removeCallbacks(refreshTimer);
            sendFinishMessage();

            // Writes the positions alone: the books themselves were saved as they were read, and
            // writing them whole again here undid a star set while the scan ran (PR 1705)
            SharedBooks.updateProgress(itemsMeta, true, -1);


            itemsMeta.clear();

            handler.removeCallbacks(refreshTimer);
            sendFinishMessage();
            CacheZipUtils.CacheDir.ZipService.removeCacheContent();

            if (isStopped()) {
                return false;
            }

            Clouds.get().syncronizeGet();

            if (isStopped()) {
                return false;
            }

            //TagData.restoreTags();
            Tags2.updateTagsDB();


            List<FileMeta> allNone = AppDB.get().getAllByState(FileMetaCore.STATE_NONE);
            for (FileMeta m : allNone) {
                if (isStopped()) {
                    return false;
                }
                LOG.d("BooksService-createMetaIfNeedSafe-service", m.getTitle(), m.getPath(), m.getTitle());
                FileMetaCore.createMetaIfNeedSafe(m.getPath(), false);
            }

            if (isStopped()) {
                return false;
            }
            updateBookAnnotations();
            resume.delete();
        } finally {
            Prefs.get().remove(errorID, 0);
            handler.removeCallbacksAndMessages(null);
        }
        return true;


    }

    /**
     * The books the walk finds, put into the library as they are found, so the library screen
     * shows them while the walk goes on rather than once every folder is listed: a big library,
     * or a walk the system stops and starts again, left it empty for a minute or more. Only books
     * not in the library yet are saved, by their file name; a book already there keeps what was
     * read of it until the walk is done.
     */
    private final class ListedBooks extends LinkedList<FileMeta> {
        private static final int SAVE_EVERY_BOOKS = 500;
        private static final long SAVE_EVERY_MS = 1000;
        /** Paths in the library, with the ones saved by this walk */
        private final Set<String> known;
        private final Set<Uri> listedDocuments = new HashSet<>();
        private final Map<Uri, List<String>> previousDocuments = new HashMap<>();
        private final List<SimpleMeta> excluded;
        /** Set while the folders are walked: books added after it, the favourites, are not saved here */
        volatile boolean walking;
        /** How many of the found books were looked at */
        private int looked;
        private long savedAt = System.currentTimeMillis();

        ListedBooks(Set<String> known, List<SimpleMeta> excluded) {
            this.known = known;
            for (String path : known) {
                Uri document = ExtUtils.providerDocument(path);
                if (document != null) previousDocuments.computeIfAbsent(document, k -> new ArrayList<>()).add(path);
            }
            this.excluded = excluded;
        }

        @Override public boolean add(FileMeta meta) {
            Uri document = ExtUtils.providerDocument(meta.getPath());
            if (document != null) {
                if (!listedDocuments.add(document)) return false;
                List<String> previous = previousDocuments.remove(document);
                if (previous != null && (previous.size() > 1 || !previous.contains(meta.getPath()))) {
                    AppDB.get().mergeProviderPaths(previous, meta.getPath());
                }
            }
            final boolean added = super.add(meta);
            saveIfDue();
            return added;
        }

        @Override public boolean addAll(java.util.Collection<? extends FileMeta> metas) {
            boolean added = false;
            for (FileMeta meta : metas) added |= add(meta);
            return added;
        }

        private void saveIfDue() {
            if (!walking) {
                return;
            }
            final int fresh = size() - looked;
            if (fresh >= SAVE_EVERY_BOOKS || (fresh > 0 && System.currentTimeMillis() - savedAt >= SAVE_EVERY_MS)) {
                save();
            }
        }

        private void save() {
            final List<FileMeta> batch = new ArrayList<>();
            for (ListIterator<FileMeta> it = listIterator(looked); it.hasNext(); ) {
                final FileMeta meta = it.next();
                final String path = meta.getPath();
                if (path == null || !known.add(path)) {
                    continue;
                }
                // A book on added storage has its name, size and date from the walk already
                if (!ExtUtils.isExteralSD(path)) {
                    FileMetaCore.get().upadteBasicMeta(meta, new File(path));
                }
                meta.setIsSearchBook(excluded == null || !excluded.contains(SimpleMeta.SyncSimpleMeta(path)));
                batch.add(meta);
            }
            looked = size();
            savedAt = System.currentTimeMillis();
            if (!batch.isEmpty()) {
                try {
                    AppDB.get().saveScanned(batch);
                    sendBooksSaved();
                } catch (Exception e) {
                    LOG.e(e);
                }
            }
        }
    }

    /** Native readers one at a time, as before the scan read in more than one thread. */
    private static final Object NATIVE_LOCK = new Object();

    /**
     * Reads every book not read yet, in more than one thread: the formats read by native code in
     * one thread of their own, the formats read in Java - EPUB, FB2, MOBI... and the archives
     * that hold them - in the others. What is read is saved as it goes.
     * <p>
     * Safe beside the reader: native books are read one at a time, the archives are unpacked into
     * a folder for each thread and not the reader's, a book that fails is left with its file name
     * and the rest go on, and while a book is open on screen only one Java thread reads.
     *
     * @return false when the work was stopped
     */
    private boolean readFullMeta(LibraryScanResume resume, Set<String> skip) {
        final int threads = scanThreads(getApplicationContext());
        final File unzipRoot = new File(CacheZipUtils.CacheDir.parent, "ZipScan");
        final ExecutorService serial = Executors.newSingleThreadExecutor(scanThreadFactory("scan-native", 0));
        final ExecutorService parallel = Executors.newFixedThreadPool(threads - 1, scanThreadFactory("scan-java", 1));
        // Both lanes hand what they read to the one queue, taken as it comes
        final BlockingQueue<Future<FileMeta>> finished = new LinkedBlockingQueue<>();
        final CompletionService<FileMeta> serialLane = new ExecutorCompletionService<>(serial, finished);
        final CompletionService<FileMeta> parallelLane = new ExecutorCompletionService<>(parallel, finished);
        LOG.d("SearchAllBooksWorker", "threads", threads);
        long start = System.currentTimeMillis();
        int submitted = 0;
        try {
            for (final FileMeta meta : itemsMeta) {
                final Integer state = meta.getState();
                if (state != null && state == FileMetaCore.STATE_FULL) {
                    metaDone++;
                    continue;
                }
                if (skip.contains(meta.getPath())) {
                    LOG.d("SearchAllBooksWorker", "skip, the scan stopped on it twice", meta.getPath());
                    metaDone++;
                    continue;
                }
                final Callable<FileMeta> read = () -> {
                    final int index = scanThreadIndex();
                    // While a book is open on screen one Java thread reads; the native one waits,
                    // as MuPDF takes turns with the pages being drawn
                    while (index != 1 && TempHolder.isReaderOnScreen && !isStopped()) {
                        Thread.sleep(300);
                    }
                    if (isStopped()) {
                        return null;
                    }
                    resume.begin(meta.getPath());
                    try {
                        readFullMeta(meta, new File(unzipRoot, Thread.currentThread().getName()));
                    } catch (Throwable e) {
                        // OutOfMemoryError included: this book keeps its file name, the rest go on
                        LOG.e(e, meta.getPath());
                    } finally {
                        resume.end(meta.getPath());
                    }
                    return meta;
                };
                (isNativeFormat(meta.getPath()) ? serialLane : parallelLane).submit(read);
                submitted++;
            }

            final List<FileMeta> unsaved = new ArrayList<>();
            long savedAt = System.currentTimeMillis();
            while (submitted > 0) {
                if (isStopped()) {
                    AppDB.get().updateScanned(unsaved);
                    return false;
                }
                final Future<FileMeta> next = finished.poll(200, TimeUnit.MILLISECONDS);
                if (next == null) {
                    continue;
                }
                submitted--;
                metaDone++;
                try {
                    final FileMeta meta = next.get();
                    if (meta != null) {
                        unsaved.add(meta);
                    }
                } catch (ExecutionException e) {
                    LOG.e(e);
                }
                final long now = System.currentTimeMillis();
                if (unsaved.size() >= SAVE_EVERY_BOOKS || now - savedAt >= SAVE_EVERY_MS) {
                    AppDB.get().updateScanned(unsaved);
                    unsaved.clear();
                    savedAt = now;
                    sendBooksSaved();
                }
            }
            AppDB.get().updateScanned(unsaved);
            LOG.d("SearchAllBooksWorker", "read full meta", System.currentTimeMillis() - start, "ms");
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        } finally {
            serial.shutdownNow();
            parallel.shutdownNow();
            try {
                serial.awaitTermination(5, TimeUnit.SECONDS);
                parallel.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            CacheZipUtils.deleteDir(unzipRoot);
        }
    }

    private void readFullMeta(FileMeta meta, File unzipDir) {
        final String path = meta.getPath();
        if (ExtUtils.isExteralSD(path)) {
            synchronized (NATIVE_LOCK) {
                FileMetaCore.get().udpateFullMetaSaf(getApplicationContext(), meta);
            }
            return;
        }
        final EbookMeta ebookMeta;
        if (isNativeFormat(path) || isNativeInArchive(path)) {
            synchronized (NATIVE_LOCK) {
                ebookMeta = FileMetaCore.get().getEbookMetaIn(path, unzipDir);
            }
        } else {
            ebookMeta = FileMetaCore.get().getEbookMetaIn(path, unzipDir);
        }
        FileMetaCore.get().udpateFullMeta(meta, ebookMeta);
    }

    /**
     * Read by native code - MuPDF, DjVu, TIFF, the comics - or a book on added storage, copied out
     * through its provider: one at a time, in a thread of their own. Everything else is read in
     * Java with nothing shared between books, several at a time: an archive goes with them, and
     * takes its turn with the native ones only if what it holds is one of theirs.
     */
    static boolean isNativeFormat(String path) {
        if (ExtUtils.isExteralSD(path)) {
            return true;
        }
        if (ExtUtils.isZip(path)) {
            return false;
        }
        return !isJavaFormat(path);
    }

    private static boolean isNativeInArchive(String path) {
        if (!ExtUtils.isZip(path)) {
            return false;
        }
        final Pair<Boolean, String> entry = CacheZipUtils.isSingleAndSupportEntry(path);
        return entry.first && !isJavaFormat(entry.second);
    }

    private static boolean isJavaFormat(String path) {
        return BookType.EPUB.is(path) || BookType.FB2.is(path) || BookType.MOBI.is(path) || BookType.LIT.is(path)
                || BookType.CHM.is(path) || BookType.TXT.is(path) || BookType.JSON.is(path) || BookType.HTML.is(path)
                || BookType.MHT.is(path) || BookType.DOCX.is(path) || BookType.DOC.is(path) || BookType.MD.is(path)
                || BookType.RTF.is(path) || BookType.ODT.is(path);
    }

    /** 2 to 4 in all: one for the native formats, the rest for the others. */
    static int scanThreads(Context c) {
        final android.app.ActivityManager am = (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am != null && am.isLowRamDevice()) {
            return 2;
        }
        return Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
    }

    /** "scan-native-0", "scan-java-1", "scan-java-2"...: the number after the last dash. */
    private static int scanThreadIndex() {
        final String name = Thread.currentThread().getName();
        try {
            return Integer.parseInt(name.substring(name.lastIndexOf('-') + 1));
        } catch (Exception e) {
            return 0;
        }
    }

    private static ThreadFactory scanThreadFactory(String name, int first) {
        final java.util.concurrent.atomic.AtomicInteger next = new java.util.concurrent.atomic.AtomicInteger(first);
        return r -> {
            Thread t = new Thread(() -> {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                r.run();
            }, name + "-" + next.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
    }

    public void updateBookAnnotations() {

        if (AppState.get().isDisplayAnnotation) {
            sendBuildingLibrary();
            LOG.d("updateBookAnnotations begin");
            List<FileMeta> itemsMeta = AppDB.get().getAll();
            for (FileMeta meta : itemsMeta) {
                if (TxtUtils.isEmpty(meta.getAnnotation())) {
                    String bookOverview = FileMetaCore.getBookOverview(meta.getPath());
                    meta.setAnnotation(bookOverview);
                }
            }
            AppDB.get().updateScanned(itemsMeta);
            sendFinishMessage();
            LOG.d("updateBookAnnotations end");
        }

    }

    Runnable timer = new Runnable() {

        @Override
        public void run() {
            LOG.d("timer 2");
            sendProggressMessage(itemsMeta);
            handler.postDelayed(timer, 250);
        }
    };


    Runnable refreshTimer = new Runnable() {

        @Override
        public void run() {
            LOG.d("timer2");
            final int total = metaTotal;
            sendBuildingLibrary(total > 0 ? Math.min(100, metaDone * 100 / total) : -1);
            handler.postDelayed(refreshTimer, 500);
        }
    };


}
