package com.foobnix.pdf.info;

import net.lingala.zip4j.model.FileHeader;
import android.content.Context;

import com.foobnix.LibreraApp;
import com.foobnix.android.utils.IO;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.Objects;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppBookmark;
import com.foobnix.model.AppData;
import com.foobnix.model.AppProfile;
import com.foobnix.model.SimpleMeta;
import com.foobnix.model.Tags2;
import com.foobnix.sys.ImageExtractor;

import net.lingala.zip4j.ZipFile;
import net.lingala.zip4j.exception.ZipException;
import net.lingala.zip4j.model.ZipParameters;
import net.lingala.zip4j.model.enums.CompressionLevel;
import net.lingala.zip4j.model.enums.CompressionMethod;

import org.ebookdroid.BookType;
import org.ebookdroid.common.settings.books.SharedBooks;
import org.ebookdroid.core.codec.CodecDocument;
import org.librera.JSONArray;
import org.librera.JSONException;
import org.librera.LinkedJSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ExportConverter {


    public static void copyPlaylists() {
        File oldDir = new File(AppProfile.DOWNLOADS_DIR, "Librera/Playlist");
        File[] list = oldDir.listFiles();

        if (list != null) {
            AppProfile.syncPlaylist.mkdirs();
            for (File file : list) {
                LOG.d("copyPlaylists", file.getPath());
                IO.copyFile(file, new File(AppProfile.syncPlaylist, file.getName()));
            }
        }
    }

    private static JSONArray optArray(LinkedJSONObject obj, String key) {
        final JSONArray array = obj.optJSONArray(key);
        return array != null ? array : new JSONArray();
    }

    private static LinkedJSONObject optObject(LinkedJSONObject obj, String key) {
        final LinkedJSONObject value = obj.optJSONObject(key);
        return value != null ? value : new LinkedJSONObject();
    }

    /**
     * Brings in a backup of the old format, one JSON file.
     *
     * The whole backup is read first and written after, so one with something unreadable in it is
     * refused with everything here as it was: the settings and the recent list used to be replaced
     * already when a later part turned out to be damaged.
     */
    public static void covertJSONtoNew(Context c, File file) throws Exception {
        LOG.d("covertJSONtoNew", file);


        String st = IO.readString(file);
        LinkedJSONObject obj = new LinkedJSONObject(st);


        // A part the backup does not have is passed over: it stopped the whole import, and
        // everything after it - tags, reading positions, bookmarks - was lost
        final LinkedJSONObject pdf = obj.optJSONObject("pdf");
        final LinkedJSONObject css = obj.optJSONObject("BookCSS");
        final List<String> recent = strings(optArray(obj, "Recent"));
        final List<String> favorites = strings(optArray(obj, "StarsBook"));
        final List<String> folders = strings(optArray(obj, "StarsFolder"));

        LinkedJSONObject books = optObject(obj, "BOOKS");
        Iterator<String> keys = books.keys();
        Map<String, Integer> cache = new HashMap<>();
        final Map<String, LinkedJSONObject> progress = new LinkedHashMap<>();

        while (keys.hasNext()) {

            LinkedJSONObject value = oldBook(books.getString(keys.next()));


            AppBook appBook = new AppBook(value.getString("fileName"));
            appBook.z = value.getInt("zoom");
            appBook.sp = value.getBoolean("splitPages");
            appBook.cp = value.getBoolean("cropPages");
            appBook.dp = value.getBoolean("doublePages");
            appBook.dc = value.getBoolean("doublePagesCover");
            appBook.setLock(value.getBoolean("isLocked"));
            appBook.s = value.getInt("speed");
            appBook.d = value.optInt("pageDelta", 0);

            LinkedJSONObject currentPage = value.getJSONObject("currentPage");
            int pages = value.optInt("pages", 0);
            final int docIndex = currentPage.getInt("docIndex") + 1;
            if (pages > 0) {
                cache.put(appBook.path, pages);
            } else if (docIndex >= 2) {
                pages = countPages(appBook.path, cache);
            }
            if (pages > 0) {
                appBook.p = Math.min(1, (float) docIndex / pages);
            } else if (docIndex >= 2) {//old import support, see AppBook.isPageNumber
                appBook.p = docIndex;
            }
            appBook.x = value.getInt("offsetX");
            appBook.y = value.getInt("offsetY");

            LOG.d("Export-PUT", appBook.path, pages);

            progress.put(ExtUtils.getFileName(appBook.path), Objects.toJSONObject(appBook));
        }

        LinkedJSONObject bookmarks = optObject(obj, "ViewerPreferences");
        Iterator<String> bKeys = bookmarks.keys();
        final List<AppBookmark> marks = new ArrayList<>();

        while (bKeys.hasNext()) {
            String value = bookmarks.getString(bKeys.next());
            LOG.d(value);
            final OldBookmark old = OldBookmark.parse(value, cache.keySet());

            AppBookmark bookmark = new AppBookmark();
            bookmark.setPath(old.path);
            bookmark.text = old.text;
            bookmark.t = old.time;
            bookmark.p = old.percent;
            if (old.percent < 0) {
                final int pages = countPages(old.path, cache);
                bookmark.p = pages > 0 && old.page > 0 ? (float) old.page / pages : 0;
            }
            if (bookmark.p > 1) {
                bookmark.p = 0;
            }
            marks.add(bookmark);
        }

        // Everything is read: from here on it is written

        if (pdf != null) {
            IO.writeString(AppProfile.syncState, pdf.toString());
        }
        if (css != null) {
            IO.writeString(AppProfile.syncCSS, css.toString());
        }

        long t = System.currentTimeMillis();
        for (int i = 0; i < recent.size(); i++) {
            AppData.get().addRecent(new SimpleMeta(recent.get(i), t - i));
        }
        for (int i = 0; i < favorites.size(); i++) {
            AppData.get().addFavorite(new SimpleMeta(favorites.get(i), i));
        }
        for (int i = 0; i < folders.size(); i++) {
            AppData.get().addFavorite(new SimpleMeta(folders.get(i), i));
        }

        // Into the tag store, and the library shows them at once (issue 1707)
        Tags2.importLegacyTags(obj.optJSONArray("TAGS"));
        Tags2.updateTagsDB();

        LinkedJSONObject resObj = IO.readJsonObject(AppProfile.syncProgress);
        for (Map.Entry<String, LinkedJSONObject> book : progress.entrySet()) {
            resObj.put(book.getKey(), book.getValue());
        }
        IO.writeObjSync(AppProfile.syncProgress, resObj);

        LinkedJSONObject resObj2 = IO.readJsonObject(AppProfile.syncBookmarks);
        for (AppBookmark bookmark : marks) {
            if (bookmark.t <= 0) {
                bookmark.t = t;
            }
            // Bookmarks are kept by their time: another one of the same moment stays, the same one
            // of an earlier import is replaced
            for (LinkedJSONObject there = resObj2.optJSONObject("" + bookmark.t); there != null
                    && !(bookmark.path.equals(there.optString("path")) && bookmark.text.equals(there.optString("text")));
                 there = resObj2.optJSONObject("" + bookmark.t)) {
                bookmark.t++;
            }
            resObj2.put("" + bookmark.t, Objects.toJSONObject(bookmark));
        }
        IO.writeObjSync(AppProfile.syncBookmarks, resObj2);

        SharedBooks.cache.clear();

    }

    private static List<String> strings(JSONArray array) throws JSONException {
        final List<String> res = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            res.add(array.getString(i));
        }
        return res;
    }

    /**
     * A book's entry, JSON inside a string. Quotes and backslashes in it used to be dropped before
     * it was read, and with them those in the book's file name.
     */
    static LinkedJSONObject oldBook(String entry) throws JSONException {
        LOG.d(entry);
        try {
            return new LinkedJSONObject(entry);
        } catch (JSONException e) {
            return new LinkedJSONObject(entry.replace("\\\"", "").replace("\\", ""));
        }
    }

    /** The pages of a book whose pages are fixed and which is still there, else 0. */
    private static int countPages(String path, Map<String, Integer> cache) {
        final Integer known = cache.get(path);
        if (known != null) {
            return known;
        }
        int pages = 0;
        if (new File(path).isFile() && (BookType.PDF.is(path) || BookType.DJVU.is(path))) {
            try {
                final CodecDocument doc = ImageExtractor.singleCodecContext(path, "");
                if (doc != null) {
                    pages = doc.getPageCount();
                    doc.recycle();
                }
            } catch (Exception e) {
                LOG.e(e);
            }
        }
        cache.put(path, pages);
        LOG.d("Page-counts", path, pages);
        return pages;
    }

    /**
     * A bookmark of the old format: path~text~page~title~time, and in later versions ~percent.
     * The separator can be in the text (and the path, and the title) too, so the numbers are looked
     * for from the end, where they always are.
     */
    static class OldBookmark {
        String path = "";
        String text = "";
        int page;
        long time;
        /** -1 when the bookmark has none. */
        float percent = -1;

        static OldBookmark parse(String value, Collection<String> books) {
            final String[] it = value.split("~", -1);
            final OldBookmark res = new OldBookmark();
            int end = -1; // where the time is
            if (it.length == 6 && isInt(it[2]) && isInt(it[4]) && isFloat(it[5])) {
                end = 4;
            } else if (it.length == 5 && isInt(it[2]) && isInt(it[4])) {
                end = 4;
            } else if (it.length > 5 && isInt(it[it.length - 2]) && isFloat(it[it.length - 1]) && !isTime(it[it.length - 1])) {
                end = it.length - 2;
            } else if (it.length > 5 && isInt(it[it.length - 1])) {
                end = it.length - 1;
            }
            int page = end - 2;
            while (page >= 2 && !isInt(it[page])) {
                page--; // a title with the separator in it
            }
            int textEnd = it.length;
            if (page >= 2) {
                textEnd = page;
                res.page = (int) Long.parseLong(it[page]);
                res.time = Long.parseLong(it[end]);
                if (end < it.length - 1) {
                    res.percent = Float.parseFloat(it[end + 1].replace(',', '.'));
                }
            }
            final int pathEnd = pathEnd(it, textEnd, books);
            res.path = join(it, 0, pathEnd);
            res.text = join(it, pathEnd, textEnd);
            return res;
        }

        private static int pathEnd(String[] it, int textEnd, Collection<String> books) {
            for (int i = textEnd - 1; i > 1; i--) {
                final String path = join(it, 0, i);
                if (books.contains(path) || new File(path).isFile()) {
                    return i;
                }
            }
            return 1;
        }

        private static String join(String[] it, int from, int to) {
            return from >= to ? "" : String.join("~", Arrays.asList(it).subList(from, to));
        }

        private static boolean isInt(String s) {
            return s.matches("\\d{1,18}");
        }

        private static boolean isTime(String s) {
            return s.matches("\\d{12,18}");
        }

        private static boolean isFloat(String s) {
            return s.matches("\\d+([.,]\\d+)?([eE]-?\\d+)?");
        }
    }

    /**
     * Writes a backup of the profiles in the folder. It is made aside and then takes the place of
     * a file of that name: added to an older backup, it kept the profiles deleted since, and they
     * came back at the import.
     */
    public static void zipFolder(File input, File output) throws ZipException {
        LOG.d("ZipFolder", input, output);
        final File temp = new File(output.getPath() + ".new");
        temp.delete();
        try {
            zipProfiles(input, temp);
            if (temp.isFile() && !temp.renameTo(output)) {
                Files.move(temp.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (ZipException e) {
            throw e;
        } catch (IOException e) {
            throw new ZipException(e);
        } finally {
            temp.delete();
        }
    }

    private static void zipProfiles(File input, File output) throws ZipException {
        ZipFile zipFile = new ZipFile(output);

        ZipParameters parameters = new ZipParameters();

        //parameters.setIncludeRootFolder(false);
        parameters.setCompressionMethod(CompressionMethod.DEFLATE);
        parameters.setCompressionLevel(CompressionLevel.NORMAL);

        final File[] files = input.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.getName().startsWith(AppProfile.PROFILE_PREFIX)) {
                    zipFile.addFolder(file, parameters);
                }
            }
        }


        //zipFile.createZipFile(input, parameters);
    }

    /**
     * Unpacks a backup into the folder, all of it or nothing.
     *
     * It used to be unpacked straight into the folder, so a damaged file in the backup left what
     * came before it: a profile with its highlights and without its bookmarks. Now it is unpacked
     * aside first, which reads and checks every file in it, and then put in place; what is
     * replaced is kept until the end and put back if that fails.
     */
    public static void unZipFolder(File input, File output) throws IOException {
        if (!isBackup(input)) {
            throw new IOException("Not a backup: " + input);
        }
        final File temp = new File(LibreraApp.context.getCacheDir(), "import-" + System.currentTimeMillis());
        try {
            final File unpacked = new File(temp, "new");
            unpacked.mkdirs();
            new ZipFile(input).extractAll(unpacked.getPath());
            putInPlace(unpacked, output, new File(temp, "old"));
        } finally {
            ExtUtils.deleteRecursive(temp);
        }
        LOG.d("UnZipFolder", input, output);
    }

    /** Whether the ZIP file holds a profile: any other one used to be unpacked among the profiles. */
    static boolean isBackup(File zip) throws IOException {
        for (FileHeader header : new ZipFile(zip).getFileHeaders()) {
            final String name = header.getFileName();
            final int slash = name.indexOf('/');
            if (!header.isDirectory() && name.startsWith(AppProfile.PROFILE_PREFIX) && slash > AppProfile.PROFILE_PREFIX.length()) {
                return true;
            }
        }
        return false;
    }

    static void putInPlace(File from, File to, File replaced) throws IOException {
        final List<File> files = new ArrayList<>();
        listFiles(from, files);
        final int prefix = from.getPath().length() + 1;
        final List<String> done = new ArrayList<>();
        final List<File> newFolders = new ArrayList<>();
        try {
            for (File file : files) {
                final String path = file.getPath().substring(prefix);
                final File target = new File(to, path);
                for (File dir = file.isDirectory() ? target : target.getParentFile(); dir != null && !dir.exists(); dir = dir.getParentFile()) {
                    newFolders.add(dir);
                }
                if (file.isDirectory()) {
                    target.mkdirs();
                    continue;
                }
                if (target.exists()) {
                    copy(target, new File(replaced, path));
                }
                done.add(path);
                copy(file, target);
            }
        } catch (IOException e) {
            LOG.e(e);
            for (String path : done) {
                final File target = new File(to, path);
                final File old = new File(replaced, path);
                if (old.exists()) {
                    copy(old, target);
                } else {
                    target.delete();
                }
            }
            // Longest first; one that is not empty stays
            Collections.sort(newFolders, (a, b) -> b.getPath().length() - a.getPath().length());
            for (File dir : newFolders) {
                dir.delete();
            }
            throw e;
        }
    }

    private static void listFiles(File dir, List<File> res) {
        final File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            res.add(file);
            if (file.isDirectory()) {
                listFiles(file, res);
            }
        }
    }

    private static void copy(File from, File to) throws IOException {
        to.getParentFile().mkdirs();
        Files.copy(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
        to.setLastModified(from.lastModified());
    }


}
