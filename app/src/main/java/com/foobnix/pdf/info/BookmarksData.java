package com.foobnix.pdf.info;

import android.content.Context;

import com.foobnix.android.utils.IO;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.Objects;
import com.foobnix.ext.CacheZipUtils;
import com.foobnix.model.AppAnnotation;
import com.foobnix.model.AppBookmark;
import com.foobnix.model.AppData;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppState;
import com.foobnix.model.MyPath;
import com.foobnix.pdf.info.presentation.BookmarksAdapter;

import org.librera.LinkedJSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;


public class BookmarksData {


    final static BookmarksData instance = new BookmarksData();

    public static BookmarksData get() {
        return instance;
    }


    public void add(AppBookmark bookmark) {
        LOG.d("BookmarksData", "add", bookmark.p, bookmark.text, bookmark.path);


        if (bookmark.p > 1) {
            bookmark.p = 0;
        }
        try {
            LinkedJSONObject obj = IO.readJsonObject(AppProfile.syncBookmarks);
            obj.put("" + bookmark.t, Objects.toJSONObject(bookmark));
            IO.writeObjSync(AppProfile.syncBookmarks, obj);
        } catch (Exception e) {
            LOG.e(e);
        }
    }


    public void remove(AppBookmark bookmark) {
        LOG.d("BookmarksData", "remove", bookmark.t, bookmark.file);

        // A mark shown beside the bookmarks is still a mark: it is taken out of the marks, not
        // looked for among the bookmarks, where it was never written.
        if (bookmark instanceof BookmarksAdapter.Mark) {
            AnnotationsData.get()
                           .remove(((BookmarksAdapter.Mark) bookmark).mark);
            return;
        }

        removeEverywhere(AppProfile.APP_BOOKMARKS_JSON, bookmark.file, bookmark.t, bookmark.path);
    }

    /**
     * Takes a mark out of the file it was read from, and out of every other device's file that
     * holds the same one: the lists are read from all of them, so a copy left in one came back.
     */
    static void removeEverywhere(String name, File readFrom, long time, String path) {
        final String key = "" + time;
        final String book = ExtUtils.getFileName(MyPath.toAbsolute(path));
        final Set<File> files = new LinkedHashSet<>();
        if (readFrom != null) {
            files.add(readFrom);
        }
        files.addAll(AppProfile.getAllFiles(name));
        for (File file : files) {
            try {
                final LinkedJSONObject obj = IO.readJsonObject(file);
                final LinkedJSONObject mark = obj.optJSONObject(key);
                if (mark == null) {
                    continue;
                }
                // Two devices can have made different marks at the same moment
                if (!file.equals(readFrom) && !book.equals(ExtUtils.getFileName(MyPath.toAbsolute(mark.optString("path"))))) {
                    continue;
                }
                obj.remove(key);
                IO.writeObjSync(file, obj);
            } catch (Exception e) {
                LOG.e(e);
            }
        }
    }

    /** The files of every device, this one's first: of a bookmark in two of them it has the newer text. */
    private static List<File> files() {
        final List<File> files = AppProfile.getAllFiles(AppProfile.APP_BOOKMARKS_JSON);
        if (files.remove(AppProfile.syncBookmarks)) {
            files.add(0, AppProfile.syncBookmarks);
        }
        return files;
    }

    /** One bookmark: the same moment in the same book, whichever devices' files it is in. */
    private static String identity(AppBookmark bookmark) {
        return bookmark.t + "|" + ExtUtils.getFileName(MyPath.toAbsolute(bookmark.path));
    }

    public List<AppBookmark> getBookmarksByBook(File file) {
        if (file == null) {
            return new ArrayList<>();
        }
        return getBookmarksByBook(file.getPath());
    }

    public List<AppBookmark> getAll(Context c) {
        return getAll(c, new MovedBooks());
    }

    private synchronized List<AppBookmark> getAll(Context c, MovedBooks moved) {
        LOG.d("AppBookmark-get","getAll");

        final List<AppBookmark> all = getAll();
        final Iterator<AppBookmark> iterator = all.iterator();
        String fast = c.getString(R.string.fast_bookmark);
        while (iterator.hasNext()) {
            final AppBookmark next = iterator.next();
            moved.follow(next);

            if (AppState.get().isShowOnlyAvailabeBooks && !isBookAvailable(next.getPath())) {
                iterator.remove();
                continue;
            }

            if (!AppState.get().isShowFastBookmarks) {
                if (fast.equals(next.text)) {
                    iterator.remove();
                }

            }

        }
        return all;
    }


    /**
     * Whether the book a mark was made in is still to be had.
     *
     * A book on added storage is read from a copy of itself, and the copy is only kept while
     * there is room for it. The book is still there on the storage, so a mark in it is not a mark
     * in a book that has gone.
     */
    private static boolean isBookAvailable(String path) {
        if (path == null) {
            return false;
        }
        if (CacheZipUtils.isSafBookCopy(path) || ExtUtils.isExteralSD(path)) {
            return true;
        }
        return new File(path).isFile();
    }

    /**
     * What the bookmarks screen shows: the bookmarks, and the reader's own marks beside them.
     *
     * A passage marked by selecting it is a bookmark to the reader who made it, and in a book
     * read by an engine that works in locations rather than pages - foliate-js and its CFIs - it
     * is the only kind of mark that names an exact place. The dialog inside the book has always
     * shown the two together; the screen outside it now does too.
     */
    public List<AppBookmark> getAllWithMarks(Context c) {
        final MovedBooks moved = new MovedBooks();
        final List<AppBookmark> all = getAll(c, moved);
        try {
            for (AppAnnotation mark : AnnotationsData.get()
                                                     .all()) {
                final AppBookmark item = new BookmarksAdapter.Mark(mark, mark.getPath());
                moved.follow(item);
                if (AppState.get().isShowOnlyAvailabeBooks && !isBookAvailable(item.getPath())) {
                    continue;
                }
                all.add(item);
            }
            Collections.sort(all, BY_TIME);
        } catch (Exception e) {
            LOG.e(e);
        }
        return all;
    }

    public List<AppBookmark> getAll() {

        List<AppBookmark> all = new ArrayList<>();

        try {

            final Set<String> seen = new HashSet<>();
            for (File file : files()) {
                LinkedJSONObject obj = IO.readJsonObject(file);


                final Iterator<String> keys = obj.keys();
                while (keys.hasNext()) {
                    final String next = keys.next();

                    final LinkedJSONObject local = obj.optJSONObject(next);
                    if (local == null) {
                        continue; // not a bookmark: those after it still are
                    }
                    AppBookmark appBookmark = new AppBookmark();
                    appBookmark.file = file;
                    Objects.loadFromJson(appBookmark, local);
                    if (seen.add(identity(appBookmark))) {
                        all.add(appBookmark);
                    }
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }


//        Iterator<AppBookmark> iterator = all.iterator();
//        while (iterator.hasNext()) {
//            AppBookmark next = iterator.next();
//            if (next.getText().equals(quick)) {
//                iterator.remove();
//            }
//        }

        LOG.d("getAll-size", all.size());
        Collections.sort(all, BY_TIME);
        return all;
    }


    public List<AppBookmark> getBookmarksByBook(String path) {

        List<AppBookmark> all = new ArrayList<>();
        final String name = ExtUtils.getFileName(path);


        final Set<Long> seen = new HashSet<>();
        for (File file : files()) {
            LinkedJSONObject obj = IO.readJsonObject(file);
            try {
                final Iterator<String> keys = obj.keys();
                while (keys.hasNext()) {
                    final String next = keys.next();

                    final LinkedJSONObject local = obj.optJSONObject(next);
                    if (local == null) {
                        continue; // not a bookmark: those after it still are
                    }
                    AppBookmark appBookmark = new AppBookmark();
                    appBookmark.file = file;
                    Objects.loadFromJson(appBookmark, local);
                    // By the name as it was saved, not getPath(): that looks for the synced copy
                    // on disk, which has the same name, and every bookmark of every book is read
                    // here each time the bookmarks of one are shown
                    if (name.equals(ExtUtils.getFileName(MyPath.toAbsolute(appBookmark.path))) && seen.add(appBookmark.t)) {
                        appBookmark.path = path;//update path
                        all.add(appBookmark);
                    }
                }
            } catch (Exception e) {
                LOG.e(e);
            }
        }


        LOG.d("getBookmarksByBook", path, all.size());
        Collections.sort(all, BY_PERCENT);
        return all;
    }

    public boolean hasBookmark(String lastBookPath, int page, int pages) {
        final List<AppBookmark> bookmarksByBook = getBookmarksByBook(lastBookPath);
        for (AppBookmark appBookmark : bookmarksByBook) {
            if (appBookmark.getPercent() * pages == page) {
                return true;
            }
        }
        return false;
    }

    static final Comparator<AppBookmark> BY_PERCENT = new Comparator<AppBookmark>() {

        @Override
        public int compare(AppBookmark o1, AppBookmark o2) {
            return Float.compare(o1.getPercent(), o2.getPercent());
        }
    };

    static final Comparator<AppBookmark> BY_TIME = new Comparator<AppBookmark>() {

        @Override
        public int compare(AppBookmark o1, AppBookmark o2) {
            return Float.compare(o2.getTime(), o1.getTime());
        }
    };


    public Map<String, List<AppBookmark>> getBookmarksMap() {
        return null;
    }


    public void cleanBookmarks() {
        //IO.writeObj(AppProfile.syncBookmarks.getPath(), "{}");
        AppData.get().clearAll(AppProfile.APP_BOOKMARKS_JSON);
    }


}
