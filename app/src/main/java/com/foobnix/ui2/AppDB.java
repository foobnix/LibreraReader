package com.foobnix.ui2;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import com.foobnix.LibreraBuildConfig;
import com.foobnix.android.utils.LOG;
import com.foobnix.ext.CacheZipUtils;
import com.foobnix.android.utils.StringDB;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.dao2.DaoMaster;
import com.foobnix.dao2.DaoSession;
import com.foobnix.dao2.DatabaseUpgradeHelper;
import com.foobnix.dao2.DictMeta;
import com.foobnix.dao2.DictMetaDao;
import com.foobnix.dao2.FileMeta;
import com.foobnix.dao2.FileMetaDao;
import com.foobnix.ext.PubDate;
import com.foobnix.model.AppData;
import com.foobnix.model.AppState;
import com.foobnix.model.SimpleMeta;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.Clouds;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.TempBook;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.wrapper.UITab;
import com.foobnix.ui2.adapter.FileMetaAdapter;
import com.foobnix.ui2.fragment.SearchFragment2;

import org.greenrobot.greendao.Property;
import org.greenrobot.greendao.database.Database;
import org.greenrobot.greendao.query.QueryBuilder;
import org.greenrobot.greendao.query.WhereCondition.StringCondition;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class AppDB {

    private final static AppDB in = new AppDB();
    DatabaseUpgradeHelper helper;
    String currentDB;
    private FileMetaDao fileMetaDao;
    private DaoSession daoSession;
    private DictMetaDao dictMetaDao;


    public static AppDB get() {
        return in;
    }

    public static List<FileMeta> removeNotExist(List<FileMeta> items) {
        if (items == null || items.isEmpty()) {
            return new ArrayList<FileMeta>();
        }
        Iterator<FileMeta> iterator = items.iterator();
        while (iterator.hasNext()) {
            FileMeta next = iterator.next();
            if (Clouds.isCloud(next.getPath())) {
                continue;
            }

            if (!new File(next.getPath()).isFile()) {
                iterator.remove();
            }
        }
        return items;
    }

    public static void removeClouds(List<FileMeta> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        Iterator<FileMeta> iterator = items.iterator();
        while (iterator.hasNext()) {
            FileMeta next = iterator.next();
            if (Clouds.isCloud(next.getPath())) {
                File cacheFile = Clouds.getCacheFile(next.getPath());
                if (cacheFile != null) {
                    next.setPath(cacheFile.getPath());
                } else {
                    iterator.remove();

                }
            }
        }
    }

    public FileMetaDao getDao() {
        return fileMetaDao;
    }

    public boolean isFolder(FileMeta meta) {
        return meta.getCusType() != null && meta.getCusType() == FileMetaAdapter.DISPLAY_TYPE_DIRECTORY;

    }

    public synchronized void open(Context c, String appDB) {

        if (appDB.equals(currentDB)) {
            LOG.d("Open-DB skip", appDB);
            return;
        }
        LOG.d("Open-DB", appDB);
        currentDB = appDB;

        if (helper != null) {
            helper.close();
        }
        helper = new DatabaseUpgradeHelper(c, appDB);
        // Readers no longer wait for a writer: a scan saves its books in long transactions, and a
        // title or a star read meanwhile on the main thread stood still for them (ANR, 10.2.51)
        helper.setWriteAheadLoggingEnabled(true);


        SQLiteDatabase writableDatabase = helper.getWritableDatabase();
        DaoMaster daoMaster = new DaoMaster(writableDatabase);


        daoSession = daoMaster.newSession();

        fileMetaDao = daoSession.getFileMetaDao();

        // Calibre's "no date" (0101-01-01, or 0100-12-31 after a time zone) used to be kept
        // as a book published in the year 100 or 101.
        try {
            writableDatabase.execSQL("UPDATE " + FileMetaDao.TABLENAME + " SET " + FileMetaDao.Properties.Year.columnName +
                                     " = NULL WHERE " + FileMetaDao.Properties.Year.columnName + " <= " + PubDate.UNDEFINED_YEAR);
            writableDatabase.execSQL("UPDATE " + FileMetaDao.TABLENAME + " SET " + FileMetaDao.Properties.PubDate.columnName +
                                     " = NULL WHERE " + FileMetaDao.Properties.Year.columnName + " IS NULL");
        } catch (Exception e) {
            LOG.e(e);
        }

        if (AppsConfig.IS_LOG) {
            QueryBuilder.LOG_SQL = true;
            QueryBuilder.LOG_VALUES = true;
        }

    }

    public void openDictDB(Context c, String path) {
        DaoMaster.OpenHelper helper = new DaoMaster.OpenHelper(c, path) {
            @Override
            public void onCreate(Database db) {
                //super.onCreate(db);
            }
        };

        SQLiteDatabase readableDatabase = helper.getReadableDatabase();
        DaoMaster daoMaster = new DaoMaster(readableDatabase);
        DaoSession daoSession = daoMaster.newSession();

        dictMetaDao = daoSession.getDictMetaDao();
        LOG.d("openDictDB open", path);
    }

    public String findDict(String key) {
        key = key.toLowerCase();
        LOG.d("openDictDB findDict key", key);

        final List<DictMeta> list = dictMetaDao.queryBuilder().where(DictMetaDao.Properties.Key.eq(key)).list();
        if (TxtUtils.isListNotEmpty(list)) {
            final String value = list.get(0).getValue();
            LOG.d("openDictDB findDict value", value);
            return value;
        }
        return key;
    }


    //public void dropCreateTables(Context c) {
    //    DatabaseUpgradeHelper helper = new DatabaseUpgradeHelper(c, DB_NAME);
    //    DaoMaster.dropAllTables(helper.getWritableDb(), true);
    //    DaoMaster.createAllTables(helper.getWritableDb(), true);
    // }

    public void deleteAllData() {
        if (fileMetaDao == null) {
            return;
        }
        fileMetaDao.deleteAll();

    }

    public void deleteByPaths(java.util.Collection<String> paths) {
        if (fileMetaDao == null || paths == null || paths.isEmpty()) {
            return;
        }
        try {
            fileMetaDao.deleteByKeyInTx(paths);
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /** Every book's path, without reading the rows. */
    public java.util.Set<String> getAllPaths() {
        return getPaths("");
    }

    /** The path of every book of the Library: not of one known only from the history or a folder. */
    public java.util.Set<String> getLibraryPaths() {
        return getPaths(" WHERE " + FileMetaDao.Properties.IsSearchBook.columnName + " = 1");
    }

    private java.util.Set<String> getPaths(String where) {
        final java.util.Set<String> paths = new java.util.HashSet<>();
        if (daoSession == null) {
            return paths;
        }
        try (Cursor c = daoSession.getDatabase().rawQuery(
                "SELECT " + FileMetaDao.Properties.Path.columnName + " FROM " + FileMetaDao.TABLENAME + where, null)) {
            while (c.moveToNext()) {
                paths.add(c.getString(0));
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return paths;
    }

    /**
     * Puts these books in place of every book, in one transaction: the library screen, refreshed
     * while a scan goes on, never reads it empty in between.
     */
    public void replaceAll(final List<FileMeta> list) {
        if (fileMetaDao == null) {
            return;
        }
        daoSession.runInTx(() -> {
            keepUserFields(list);
            fileMetaDao.deleteAll();
            fileMetaDao.insertOrReplaceInTx(list, true);
        });
    }

    /** {@link #saveAll} for the library scan: keeps what the user set on the books meanwhile. */
    public void saveScanned(final List<FileMeta> list) {
        if (fileMetaDao == null || list.isEmpty()) {
            return;
        }
        daoSession.runInTx(() -> {
            keepUserFields(list);
            fileMetaDao.insertOrReplaceInTx(list, true);
        });
    }

    /** {@link #updateAll} for the library scan: keeps what the user set on the books meanwhile. */
    public void updateScanned(final List<FileMeta> list) {
        if (fileMetaDao == null || list.isEmpty()) {
            return;
        }
        try {
            daoSession.runInTx(() -> {
                keepUserFields(list);
                fileMetaDao.updateInTx(list);
            });
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /** What the user sets on a book - its star, tags, reading - and a library scan only reads. */
    private static final String USER_FIELDS = FileMetaDao.Properties.IsStar.columnName + ","
            + FileMetaDao.Properties.IsStarTime.columnName + ","
            + FileMetaDao.Properties.IsRecent.columnName + ","
            + FileMetaDao.Properties.IsRecentTime.columnName + ","
            + FileMetaDao.Properties.IsRecentProgress.columnName + ","
            + FileMetaDao.Properties.Tag.columnName;

    /**
     * Gives the scan's books what their rows hold of {@link #USER_FIELDS}. The scan keeps its
     * books for minutes and saves them whole, in batches as it reads them, so a star set or a
     * tag added meanwhile was undone (after PR 1705). Run inside the transaction that saves
     * them: nothing can be set in between. A book with no row keeps what it has.
     */
    private void keepUserFields(List<FileMeta> list) {
        final Database db = fileMetaDao.getDatabase();
        final int chunk = 500; // under SQLite's 999 arguments
        for (int from = 0; from < list.size(); from += chunk) {
            // One path may be listed twice: a favourite the walk found too
            final Map<String, List<FileMeta>> byPath = new HashMap<>();
            for (FileMeta m : list.subList(from, Math.min(list.size(), from + chunk))) {
                if (m.getPath() != null) {
                    byPath.computeIfAbsent(m.getPath(), k -> new ArrayList<>(1)).add(m);
                }
            }
            if (byPath.isEmpty()) {
                continue;
            }
            final String[] paths = byPath.keySet().toArray(new String[0]);
            final StringBuilder sql = new StringBuilder("SELECT ").append(PATH).append(',').append(USER_FIELDS)
                    .append(" FROM ").append(FileMetaDao.TABLENAME).append(" WHERE ").append(PATH).append(" IN (?");
            for (int i = 1; i < paths.length; i++) {
                sql.append(",?");
            }
            sql.append(')');
            try (Cursor c = db.rawQuery(sql.toString(), paths)) {
                while (c.moveToNext()) {
                    final List<FileMeta> metas = byPath.get(c.getString(0));
                    if (metas == null) {
                        continue;
                    }
                    for (FileMeta m : metas) {
                        m.setIsStar(c.isNull(1) ? null : c.getShort(1) != 0);
                        m.setIsStarTime(c.isNull(2) ? null : c.getLong(2));
                        m.setIsRecent(c.isNull(3) ? null : c.getShort(3) != 0);
                        m.setIsRecentTime(c.isNull(4) ? null : c.getLong(4));
                        m.setIsRecentProgress(c.isNull(5) ? null : c.getFloat(5));
                        m.setTag(c.isNull(6) ? null : c.getString(6));
                    }
                }
            }
        }
    }

    public List<FileMeta> deleteAllSafe() {
        try {
            List<FileMeta> list = fileMetaDao.queryBuilder().whereOr(FileMetaDao.Properties.Tag.isNotNull(), FileMetaDao.Properties.IsStar.eq(1), FileMetaDao.Properties.IsRecent.eq(1)).list();
            if (list == null) {
                list = new ArrayList<FileMeta>();
            }
            fileMetaDao.deleteAll();
            return list;
        } catch (Exception e) {
            LOG.e(e);
            return new ArrayList<FileMeta>();
        }
    }

    public void delete(FileMeta meta) {
        fileMetaDao.delete(meta);
    }

    public void deleteBy(String metaByPath) {
        fileMetaDao.deleteByKey(metaByPath);
    }

    public List<FileMeta> getRecentDeprecated() {
        try {
            List<FileMeta> list = fileMetaDao.queryBuilder().where(FileMetaDao.Properties.IsRecent.eq(1)).orderDesc(FileMetaDao.Properties.IsRecentTime).list();
            return removeNotExist(list);
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public FileMeta getRecentLastNoFolder() {
        List<FileMeta> list = fileMetaDao.queryBuilder().where(FileMetaDao.Properties.IsRecent.eq(1)).orderDesc(FileMetaDao.Properties.IsRecentTime).limit(1).list();
        removeNotExist(list);
        if (list == null || list.isEmpty()) {
            return null;
        }
        return list.get(0);
    }

    public void addRecent(String path) {
        if (!UITab.isShowRecent()) {
            return;
        }

        // A book on added storage is read from a copy that goes with the next book opened, and
        // with the app: the history names the document itself
        String saf = CacheZipUtils.getSafUriOfCopy(path);
        if (saf != null) {
            path = saf;
        }
        if (!ExtUtils.isExteralSD(path) && !new File(path).isFile()) {
            LOG.d("Can't add to recent, it's not a file", path);
            return;
        }
        // Another app's book read from a copy: in Recent only once it is saved
        if (TempBook.is(path)) {
            LOG.d("Can't add to recent, a temporary copy", path);
            return;
        }
        LOG.d("Add Recent", path);
        if (!path.endsWith("json") && !path.endsWith("temp.txt")) {
            FileMeta load = getOrCreate(path);
            load.setIsRecent(true);
            load.setIsRecentTime(System.currentTimeMillis());
            fileMetaDao.update(load);

            AppData.get().addRecent(new SimpleMeta(path, System.currentTimeMillis()));
        }

    }

    public boolean hasLibraryBookOfSize(long size) {
        try {
            return fileMetaDao != null && fileMetaDao.queryBuilder()
                                                     .where(FileMetaDao.Properties.IsSearchBook.eq(1), FileMetaDao.Properties.Size.eq(size))
                                                     .count() > 0;
        } catch (Exception e) {
            LOG.e(e);
            return false;
        }
    }

    /**
     * The Library book a handed-over file is a copy of: the same size, and the same file name or,
     * when the title is given, the same title (and author, if both have one). A file manager
     * opening a book from a folder of the Library hands it over like any other app does.
     */
    public FileMeta findLibraryBook(String name, long size, String title, String author) {
        if (fileMetaDao == null || size <= 0) {
            return null;
        }
        try {
            final java.util.LinkedHashMap<String, FileMeta> candidates = new java.util.LinkedHashMap<>();
            for (FileMeta meta : fileMetaDao.queryBuilder()
                                            .where(FileMetaDao.Properties.IsSearchBook.eq(1), FileMetaDao.Properties.Size.eq(size))
                                            .list()) {
                candidates.put(meta.getPath(), meta);
            }
            // Rows the scan left without a size are found by name
            if (TxtUtils.isNotEmpty(name)) {
                for (FileMeta meta : fileMetaDao.queryBuilder()
                                                .where(FileMetaDao.Properties.IsSearchBook.eq(1), FileMetaDao.Properties.Path.like("%/" + name))
                                                .list()) {
                    candidates.put(meta.getPath(), meta);
                }
            }
            FileMeta byTitle = null;
            for (FileMeta meta : candidates.values()) {
                final String path = meta.getPath();
                if (path == null || TempBook.is(path) || ExtUtils.isExteralSD(path)) {
                    continue;
                }
                final File file = new File(path);
                if (!file.isFile() || !file.canRead() || file.length() != size) {
                    continue;
                }
                if (TxtUtils.isNotEmpty(name) && name.equals(file.getName())) {
                    return meta;
                }
                if (byTitle == null && TxtUtils.isNotEmpty(title) && title.trim().equalsIgnoreCase(TxtUtils.nullToEmpty(meta.getTitle()).trim())) {
                    boolean authorsAgree = TxtUtils.isEmpty(author) || TxtUtils.isEmpty(meta.getAuthor())
                            || author.trim().equalsIgnoreCase(meta.getAuthor().trim());
                    if (authorsAgree) {
                        byTitle = meta;
                    }
                }
            }
            return byTitle;
        } catch (Exception e) {
            LOG.e(e);
            return null;
        }
    }

    /** Whether a book other than this one, not a temporary copy, has its file name. */
    public boolean isNameUsedElsewhere(String path) {
        if (fileMetaDao == null) {
            return true;
        }
        try {
            final String name = ExtUtils.getFileName(path);
            List<FileMeta> list = fileMetaDao.queryBuilder().where(FileMetaDao.Properties.Path.like("%/" + name)).list();
            for (FileMeta meta : list) {
                if (!path.equals(meta.getPath()) && !TempBook.is(meta.getPath()) && name.equals(ExtUtils.getFileName(meta.getPath()))) {
                    return true;
                }
            }
            return false;
        } catch (Exception e) {
            LOG.e(e);
            return true;
        }
    }

    public void addStarFile(String path) {
        if (!new File(path).isFile()) {
            LOG.d("Can't add to recent, it's not a file", path);
            return;
        }
        LOG.d("addStarFile", path);
        FileMeta load = getOrCreate(path);
        load.setIsStar(true);
        load.setIsStarTime(System.currentTimeMillis());
        load.setCusType(FileMetaAdapter.DISPLAY_TYPE_FILE);
        fileMetaDao.update(load);
    }

    public void addStarFolder(String path) {
        if (!new File(path).isDirectory()) {
            LOG.d("Can't add to recent, it's not a file", path);
            return;
        }
        LOG.d("addStarFile", path);
        FileMeta load = getOrCreate(path);
        load.setPathTxt(ExtUtils.getFileName(path));
        load.setIsStar(true);
        load.setIsStarTime(System.currentTimeMillis());
        load.setCusType(FileMetaAdapter.DISPLAY_TYPE_DIRECTORY);
        fileMetaDao.update(load);
    }

    public void save(FileMeta meta) {
        fileMetaDao.save(meta);
    }

    public long getCount() {
        try {
            return fileMetaDao.queryBuilder().count();
        } catch (Exception e) {
            return 0;
        }
    }

    public List<FileMeta> getAll() {
        try {
            return fileMetaDao.queryBuilder().list();
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public List<FileMeta> getAllWithoutPages() {
        try {
            return fileMetaDao.queryBuilder().where(FileMetaDao.Properties.Pages.isNull()).list();
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public List<FileMeta> getAllByState(int state) {
        try {
            return fileMetaDao.queryBuilder().where(FileMetaDao.Properties.State.eq(state)).list();
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    public void setIsSearchBook(String path, boolean value) {
        final FileMeta load = AppDB.get().load(path);
        if (load != null) {
            load.setIsSearchBook(value);
            AppDB.get().update(load);
        }
    }

    public void update(FileMeta load) {
        if (fileMetaDao != null) {
            fileMetaDao.save(load);
        }

    }
    public void updateUpdate(FileMeta load) {
        if (fileMetaDao != null) {
            fileMetaDao.update(load);
        }

    }

    public FileMeta load(String path) {
        if (fileMetaDao == null) {
            return null;
        }
        return fileMetaDao.load(path);
    }

    public FileMeta getOrCreate(String path) {
        if (fileMetaDao == null) {
            FileMeta fileMeta = new FileMeta(path);
            fileMeta.setPages(200);
            return fileMeta;
        }
        FileMeta load = null;
        try {
            load = fileMetaDao.load(path);


            if (load == null) {
                load = new FileMeta(path);
                fileMetaDao.insert(load);

            }
        } catch (Exception e) {
            LOG.e(e);
        }
        if (load == null) {
            load = new FileMeta(path);
            load.setPages(100);
        }

        if (load.getState() == null) {
            load.setState(FileMetaCore.STATE_NONE);
        }

        return load;
    }

    public void clearSession() {
        try {
            daoSession.clear();
            currentDB = null;
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public void saveAll(List<FileMeta> list) {
        if (fileMetaDao == null) {
            return;
        }

        long time = System.currentTimeMillis();
        LOG.d("Save all begin");
        fileMetaDao.insertOrReplaceInTx(list, true);
        long end = System.currentTimeMillis() - time;
        LOG.d("Save all end", end / 1000, list.size());
    }

    /** A book's reading position, as {@link #writeProgress} writes it into the book's row. */
    public static final class Progress {
        final FileMeta meta;
        /** The position the row held when the list was loaded. */
        final Float was;
        final float progress;
        final long time;

        public Progress(FileMeta meta, Float was, float progress, long time) {
            this.meta = meta;
            this.was = was;
            this.progress = progress;
            this.time = time;
        }
    }

    private static final String PROGRESS = FileMetaDao.Properties.IsRecentProgress.columnName;
    private static final String TIME = FileMetaDao.Properties.IsRecentTime.columnName;
    private static final String PATH = FileMetaDao.Properties.Path.columnName;
    /** The position, if the row still holds the one the list was loaded with. */
    private static final String WRITE_PROGRESS = "UPDATE " + FileMetaDao.TABLENAME + " SET " + PROGRESS + "=? WHERE "
            + PATH + "=? AND " + PROGRESS + " IS ?";
    /** The position and its time, unless the row holds a newer one - the reader saved since. */
    private static final String WRITE_PROGRESS_TIME = "UPDATE " + FileMetaDao.TABLENAME + " SET " + PROGRESS + "=?, "
            + TIME + "=? WHERE " + PATH + "=? AND (" + TIME + " IS NULL OR " + TIME + "<=?)";

    /**
     * Writes the reading positions into the books' rows, and nothing else (PR 1705). The lists
     * hold rows loaded a while ago - the library scan for minutes - so writing one back whole
     * undid whatever was changed since, a star set meanwhile cleared again. A row that did not
     * take its position (changed since, or no row at all) has its list entry show what the row
     * holds, or the file's position when there is no row.
     */
    public void writeProgress(List<Progress> list, boolean withTime) {
        if (list.isEmpty()) {
            return;
        }
        if (fileMetaDao == null) {
            for (Progress p : list) {
                p.meta.setIsRecentProgress(p.progress);
                if (withTime) {
                    p.meta.setIsRecentTime(p.time);
                }
            }
            return;
        }
        final SQLiteDatabase db = (SQLiteDatabase) fileMetaDao.getDatabase().getRawDatabase();
        final List<Progress> written = new ArrayList<>();
        final List<Progress> refused = new ArrayList<>();
        db.beginTransaction();
        try {
            final android.database.sqlite.SQLiteStatement st =
                    db.compileStatement(withTime ? WRITE_PROGRESS_TIME : WRITE_PROGRESS);
            try {
                for (Progress p : list) {
                    st.clearBindings();
                    st.bindDouble(1, p.progress);
                    if (withTime) {
                        st.bindLong(2, p.time);
                        st.bindString(3, p.meta.getPath());
                        st.bindLong(4, p.time);
                    } else {
                        st.bindString(2, p.meta.getPath());
                        if (p.was == null) {
                            st.bindNull(3);
                        } else {
                            st.bindDouble(3, p.was);
                        }
                    }
                    (st.executeUpdateDelete() > 0 ? written : refused).add(p);
                }
            } finally {
                st.close();
            }
            db.setTransactionSuccessful();
        } catch (Exception e) {
            LOG.e(e);
            return;
        } finally {
            db.endTransaction();
        }

        for (Progress p : written) {
            p.meta.setIsRecentProgress(p.progress);
            if (withTime) {
                p.meta.setIsRecentTime(p.time);
            }
            // The row was written past greenDAO: the copy it hands out next must say the same,
            // or saving that copy would put the old position back
            final FileMeta cached = fileMetaDao.load(p.meta.getPath());
            if (cached != null && cached != p.meta) {
                cached.setIsRecentProgress(p.progress);
                if (withTime) {
                    cached.setIsRecentTime(p.time);
                }
            }
        }
        for (Progress p : refused) {
            try (Cursor c = db.rawQuery("SELECT " + PROGRESS + ", " + TIME + " FROM " + FileMetaDao.TABLENAME
                    + " WHERE " + PATH + "=?", new String[]{p.meta.getPath()})) {
                if (c.moveToFirst()) {
                    p.meta.setIsRecentProgress(c.isNull(0) ? null : c.getFloat(0));
                    if (withTime) {
                        p.meta.setIsRecentTime(c.isNull(1) ? null : c.getLong(1));
                    }
                } else {
                    // Some lists hold books the library has no row for
                    p.meta.setIsRecentProgress(p.progress);
                    if (withTime) {
                        p.meta.setIsRecentTime(p.time);
                    }
                }
            } catch (Exception e) {
                LOG.e(e);
            }
        }
        LOG.d("writeProgress", list.size(), "written", written.size(), "refused", refused.size());
    }

    public void updateAll(List<FileMeta> list) {
        if (fileMetaDao == null) {
            return;
        }

        try {
            if (fileMetaDao != null) {
                long time = System.currentTimeMillis();
                LOG.d("udpdate all begin");
                fileMetaDao.updateInTx(list);
                long end = System.currentTimeMillis() - time;
                LOG.d("update all end", end / 1000, list.size());
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public List<String> getAll(SEARCH_IN in) {
        String SQL_DISTINCT_ENAME = "SELECT DISTINCT " + in.getProperty().columnName + " as c FROM " + FileMetaDao.TABLENAME + " WHERE " + FileMetaDao.Properties.IsSearchBook.columnName + " == 1";

        ArrayList<String> result = new ArrayList<String>();
        Cursor c = daoSession.getDatabase().rawQuery(SQL_DISTINCT_ENAME, null);
        try {
            if (c.moveToFirst()) {
                do {
                    String item = c.getString(0);
                    if (item == null || TxtUtils.isEmpty(item)) {
                        continue;
                    }
                    if (in == SEARCH_IN.TAGS) {
                        TxtUtils.addFilteredTags(item, result);
                    } else {
                        TxtUtils.addFilteredGenreSeries(item, result, false);
                    }
                } while (c.moveToNext());
            }
        } finally {
            c.close();
        }
        Collections.sort(result, String.CASE_INSENSITIVE_ORDER);
        return result;
    }

    public List<FileMeta> getStarsFilesDeprecated() {
        QueryBuilder<FileMeta> where = fileMetaDao.queryBuilder();
        List<FileMeta> list = where.where(FileMetaDao.Properties.IsStar.eq(1), where.or(FileMetaDao.Properties.CusType.isNull(), FileMetaDao.Properties.CusType.eq(FileMetaAdapter.DISPLAY_TYPE_FILE))).orderDesc(FileMetaDao.Properties.IsStarTime).list();
        return removeNotExist(list);
    }

    public List<FileMeta> getStarsFoldersDeprecated() {
        return fileMetaDao.queryBuilder().where(FileMetaDao.Properties.IsStar.eq(1), FileMetaDao.Properties.CusType.eq(FileMetaAdapter.DISPLAY_TYPE_DIRECTORY)).orderAsc(FileMetaDao.Properties.PathTxt).list();
    }



    public boolean isStarFolderByFiles(String path) {
        final List<FileMeta> folders = AppData.get()
                                              .getAllFavoriteFolders();
        return TxtUtils.isListNotEmpty(folders) && folders.contains(new FileMeta(path));

    }
    public boolean isStarFolder(String path) {
        try {
            FileMeta load = fileMetaDao.load(path);
            if (load == null) {
                return false;
            }
            return load != null && load.getIsStar();
        } catch (Exception e) {
            return false;
        }
    }

    public void clearAllRecent() {
        if (fileMetaDao == null) {
            return;
        }
        List<FileMeta> recent = getRecentDeprecated();
        for (FileMeta meta : recent) {
            meta.setIsRecent(false);
        }
        fileMetaDao.updateInTx(recent);

    }

    public void clearAllFavorites() {
        if (fileMetaDao == null) {
            return;
        }
        List<FileMeta> recent = getRecentDeprecated();
        for (FileMeta meta : recent) {
            meta.setIsStar(false);
        }
        fileMetaDao.updateInTx(recent);

    }

    public void clearAllStars() {
        if (fileMetaDao == null) {
            return;
        }
        List<FileMeta> stars = fileMetaDao.queryBuilder().where(FileMetaDao.Properties.IsStar.eq(1)).list();
        for (FileMeta meta : stars) {
            meta.setIsStar(false);
        }
        fileMetaDao.updateInTx(stars);
    }

    public List<FileMeta> getAllWithTag(String tagName) {
        LOG.d("getAllWithTag", tagName);
        try {
            QueryBuilder<FileMeta> where = fileMetaDao.queryBuilder();
            where = where.where(SEARCH_IN.TAGS.getProperty().like("%" + tagName + StringDB.DIVIDER + "%"), FileMetaDao.Properties.IsSearchBook.eq(1));
            //where = where.where(SEARCH_IN.TAGS.getProperty().like("%" + tagName + StringDB.DIVIDER + "%"));
            List<FileMeta> list = where.list();
            ExtUtils.removeNotFound(list);
            return list;
        } catch (Exception e) {
            return new ArrayList<FileMeta>();
        }
    }

    public List<FileMeta> getAllWithTag() {
        if (fileMetaDao == null || fileMetaDao.queryBuilder() == null) {
            return new ArrayList<FileMeta>();
        }
        QueryBuilder<FileMeta> where = fileMetaDao.queryBuilder();
        where = where.where(FileMetaDao.Properties.Tag.isNotNull(), FileMetaDao.Properties.Tag.notEq(""));
        try {
            return where.list() == null ? new ArrayList<FileMeta>() : where.list();
        } catch (Exception e) {
            return new ArrayList<FileMeta>();
        }

    }

    public List<FileMeta> getAllWithProgress() {
        if (fileMetaDao == null || fileMetaDao.queryBuilder() == null) {
            return new ArrayList<FileMeta>();
        }
        QueryBuilder<FileMeta> where = fileMetaDao.queryBuilder();
        where = where.where(FileMetaDao.Properties.IsRecentProgress.isNotNull(), FileMetaDao.Properties.IsRecentProgress.eq(1.0f));
        try {
            return where.list() == null ? new ArrayList<FileMeta>() : where.list();
        } catch (Exception e) {
            return new ArrayList<FileMeta>();
        }

    }


    /**
     * Splits a genre query on whitespace while keeping quoted multi-word genres together.
     */
    private static List<String> splitGenreSearch(String text) {
        List<String> result = new ArrayList<String>();
        StringBuilder token = new StringBuilder();
        boolean quoted = false;
        char quote = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\"' || c == '\'') {
                if (quoted && c == quote) {
                    quoted = false;
                } else if (!quoted) {
                    quoted = true;
                    quote = c;
                    token.append(c);
                } else {
                    token.append(c);
                }
            } else if (Character.isWhitespace(c) && !quoted) {
                if (token.length() > 0) {
                    result.add(token.toString());
                    token.setLength(0);
                }
            } else {
                token.append(c);
            }
        }
        if (token.length() > 0) {
            result.add(token.toString());
        }
        return result;
    }

    public List<FileMeta> searchBy(String str, SORT_BY sortby, boolean isAsc) {
        LOG.d("searchBy", str);
        try {
            QueryBuilder<FileMeta> where = fileMetaDao.queryBuilder();
            where.preferLocalizedStringOrder();

            SEARCH_IN searchIn = null;
            for (SEARCH_IN in : SEARCH_IN.values()) {
                if (str.startsWith(in.getDotPrefix())) {
                    str = str.replace(in.getDotPrefix(), "").trim();

                    if (in == SEARCH_IN.LANGUAGES) {
                        str = str.substring(str.indexOf("(") + 1).replace(")", "").trim();
                    }

                    searchIn = in;
                    break;
                }
            }

            if (searchIn == SEARCH_IN.TAGS) {
                str = str + StringDB.DIVIDER;

            }
            LOG.d("searchBy", searchIn, str, "-");
            if (str.startsWith(SearchFragment2.EMPTY_ID)) {
                where = where.whereOr(searchIn.getProperty().like(""), searchIn.getProperty().isNull());
            } else if (searchIn == SEARCH_IN.GENRE && TxtUtils.isNotEmpty(str)) {
                // Genre metadata is stored as a comma-delimited list (",Action,Fantasy,").
                // Whitespace-separated terms are independent AND conditions; a leading '-'
                // or NOT makes a term an exclusion. Quoted terms keep multi-word genres together.
                List<String> genreTerms = splitGenreSearch(str);
                boolean hasGenreCondition = false;
                boolean negateNext = false;

                for (String term : genreTerms) {
                    if (term.length() == 0) {
                        continue;
                    }
                    if ("AND".equalsIgnoreCase(term)) {
                        continue;
                    }
                    if ("NOT".equalsIgnoreCase(term)) {
                        negateNext = true;
                        continue;
                    }

                    boolean negative = negateNext || term.startsWith("-");
                    negateNext = false;
                    if (term.startsWith("-")) {
                        term = term.substring(1).trim();
                    }
                    if (term.length() == 0) {
                        continue;
                    }

                    if (term.length() >= 2 && ((term.startsWith("\"") && term.endsWith("\""))
                            || (term.startsWith("'") && term.endsWith("'")))) {
                        term = term.substring(1, term.length() - 1).trim();
                    }
                    term = term.replace(StringDB.DIVIDER, "").trim();
                    if (term.length() == 0) {
                        continue;
                    }

                    String genreColumn = "\"" + FileMetaDao.Properties.Genre.columnName + "\"";
                    String normalizedTerm = term.replace("*", "%");
                    String lowerTerm = term.toLowerCase(Locale.US).replace("*", "%");

                    // StringDB stores genres as comma-delimited values (normally with a trailing comma),
                    // but imported/older metadata may not have a leading comma or may contain only one genre.
                    // Match the complete genre token rather than a substring, and don't depend on genre order.
                    String[] patterns = new String[] {
                            normalizedTerm,
                            normalizedTerm + ",%",
                            "%," + normalizedTerm + ",%",
                            "%," + normalizedTerm
                    };
                    String[] lowerPatterns = new String[] {
                            lowerTerm,
                            lowerTerm + ",%",
                            "%," + lowerTerm + ",%",
                            "%," + lowerTerm
                    };

                    if (negative) {
                        StringBuilder condition = new StringBuilder();
                        for (int i = 0; i < patterns.length; i++) {
                            if (i > 0) {
                                condition.append(" AND ");
                            }
                            condition.append(genreColumn).append(" NOT LIKE ? AND ").append(genreColumn).append(" NOT LIKE ?");
                        }
                        Object[] values = new Object[patterns.length * 2];
                        for (int i = 0; i < patterns.length; i++) {
                            values[i * 2] = patterns[i];
                            values[i * 2 + 1] = lowerPatterns[i];
                        }
                        where = where.where(new StringCondition(condition.toString(), values));
                    } else {
                        StringBuilder condition = new StringBuilder("(");
                        Object[] values = new Object[patterns.length * 2];
                        for (int i = 0; i < patterns.length; i++) {
                            if (i > 0) {
                                condition.append(" OR ");
                            }
                            condition.append("(").append(genreColumn).append(" LIKE ? OR ").append(genreColumn).append(" LIKE ?)");
                            values[i * 2] = patterns[i];
                            values[i * 2 + 1] = lowerPatterns[i];
                        }
                        condition.append(")");
                        where = where.where(new StringCondition(condition.toString(), values));
                    }
                    hasGenreCondition = true;
                }

                if (!hasGenreCondition) {
                    LOG.d("searchBy-genre", "No usable genre terms in", str);
                }
            } else {
                if (TxtUtils.isNotEmpty(str)) {
                    str = str.replace(" ", "%").replace("*", "%");
                    str = str.replace(StringDB.EXACTMATCHCHAR, StringDB.DIVIDER);

                    String string = "%" + str + "%";


                    LOG.d("searchBy-final", string);

                    if (searchIn != null) {
                        where = where.whereOr(searchIn.getProperty().like(string), searchIn.getProperty().like(string.toLowerCase(Locale.US)));
                    } else {
                        where = where.whereOr(//
                                FileMetaDao.Properties.PathTxt.like(string), //
                                FileMetaDao.Properties.Title.like(string), //
                                FileMetaDao.Properties.Author.like(string)//
                        );
                    }
                }
            }
            where = where.where(FileMetaDao.Properties.IsSearchBook.eq(1));

            if (sortby == SORT_BY.RECENT_TIME) {
                where = where.where(FileMetaDao.Properties.IsRecentTime.ge(1));
            }


            if (isAsc) {
                where = where.orderAsc(sortby.getProperty());
            } else {
                where = where.orderDesc(sortby.getProperty());
            }
            if (sortby == SORT_BY.SERIES) {
                where = where.orderAsc(FileMetaDao.Properties.SIndex);
            }


            if (sortby != SORT_BY.TITLE) {
                where = where.orderAsc(SORT_BY.TITLE.getProperty());
            }


            return where.list();

        } catch (Exception e) {
            LOG.e(e);
            return new ArrayList<FileMeta>();
        }
    }

    public  enum SEARCH_IN {
        //
        PATH(FileMetaDao.Properties.Path, -1), //
        SERIES(FileMetaDao.Properties.Sequence, AppState.MODE_SERIES), //
        GENRE(FileMetaDao.Properties.Genre, AppState.MODE_GENRE), //
        AUTHOR(FileMetaDao.Properties.Author, AppState.MODE_AUTHORS), //
        TAGS(FileMetaDao.Properties.Tag, AppState.MODE_USER_TAGS), //
        KEYWRODS(FileMetaDao.Properties.Keyword, AppState.MODE_KEYWORDS), //
        LANGUAGES(FileMetaDao.Properties.Lang, AppState.MODE_LANGUAGES),
        YEAR(FileMetaDao.Properties.Year, AppState.MODE_PUBLICATION_DATE),
        PUBLISHER(FileMetaDao.Properties.Publisher, AppState.MODE_PUBLISHER);
        // ANNOT(FileMetaDao.Properties.Annotation, -1); //
        // REGEX(FileMetaDao.Properties.Path, -1);//
        //
        private final Property property;
        private final int mode;

        private SEARCH_IN(Property property, int mode) {
            this.property = property;
            this.mode = mode;
        }

        public static SEARCH_IN getByMode(int index) {
            for (SEARCH_IN sortBy : values()) {
                if (sortBy.getMode() == index) {
                    return sortBy;
                }
            }
            return SEARCH_IN.AUTHOR;
        }

        public static SEARCH_IN getByPrefix(String string) {
            for (SEARCH_IN sortBy : values()) {
                if (string.startsWith(sortBy.getDotPrefix())) {
                    return sortBy;
                }
            }
            return SEARCH_IN.PATH;
        }

        public Property getProperty() {
            return property;
        }

        public String getDotPrefix() {
            return "@" + name().toLowerCase(Locale.US);
        }

        public int getMode() {
            return mode;
        }
    }

    public enum SORT_BY {
        //
        // In the order the sort menu lists them; the index is what is kept in the settings.
        DATA(3, R.string.by_date, FileMetaDao.Properties.Date), //
        PUBLICATION_YEAR(11, R.string.publication_date, FileMetaDao.Properties.PubDate),//
        SIZE(2, R.string.by_size, FileMetaDao.Properties.Size), //
        // Back with the pages of reflowable books estimated, see PageEstimate: 8 is what settings
        // and backups made before it was taken out still keep
        PAGES(8, R.string.by_number_of_pages, FileMetaDao.Properties.Pages), //
        PATH(0, R.string.folder, FileMetaDao.Properties.ParentPath), //
        FILE_NAME(1, R.string.by_file_name, FileMetaDao.Properties.PathTxt), //
        TITLE(4, R.string.by_title, FileMetaDao.Properties.Title), //
        AUTHOR(5, R.string.by_author, FileMetaDao.Properties.Author), //
        SERIES(6, R.string.by_series, FileMetaDao.Properties.Sequence), //
        SERIES_INDEX(7, R.string.by_number_in_serie, FileMetaDao.Properties.SIndex), //
        EXT(9, R.string.by_extension, FileMetaDao.Properties.Ext), //
        LANGUAGE(10, R.string.language, FileMetaDao.Properties.Lang),//
        PUBLISHER(12, R.string.publisher, FileMetaDao.Properties.Publisher),//
        RECENT_TIME(13, R.string.recent, FileMetaDao.Properties.IsRecentTime);//


        private final int index;
        private final int resName;
        private final Property property;

        private SORT_BY(int index, int resName, Property property) {
            this.index = index;
            this.resName = resName;
            this.property = property;
        }

        public static SORT_BY getByID(int index) {
            for (SORT_BY sortBy : values()) {
                if (sortBy.getIndex() == index) {
                    return sortBy;
                }
            }
            return SORT_BY.PATH;

        }

        public int getIndex() {
            return index;
        }

        public int getResName() {
            return resName;
        }

        public Property getProperty() {
            return property;
        }

    }

}
