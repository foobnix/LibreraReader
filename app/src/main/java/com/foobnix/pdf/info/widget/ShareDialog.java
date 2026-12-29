package com.foobnix.pdf.info.widget;

import com.foobnix.drive.OpenBookSync;

import static com.foobnix.android.utils.TxtUtils.iconText;

import android.app.Activity;
import android.content.Context;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.DialogInterface.OnDismissListener;
import android.graphics.Color;
import android.net.Uri;
import android.view.View;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.util.Pair;

import com.foobnix.librerax.LibreraX;
import com.foobnix.StringResponse;
import com.foobnix.android.utils.ResultResponse;
import com.foobnix.android.utils.BaseItemLayoutAdapter;
import com.foobnix.android.utils.IO;
import com.foobnix.android.utils.Keyboards;
import com.foobnix.android.utils.LOG;
import com.foobnix.dao2.FileMeta;
import com.foobnix.dao2.FileMetaDao;
import com.foobnix.drive.GFile;
import com.foobnix.mobi.parser.IOUtils;
import com.foobnix.model.AppBookmark;
import com.foobnix.model.AppData;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.model.MyPath;
import com.foobnix.model.SimpleMeta;
import com.foobnix.model.TagData;
import com.foobnix.model.Tags2;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.BookmarksData;
import com.foobnix.pdf.info.Clouds;
import com.foobnix.pdf.info.DialogSpeedRead;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.IMG;
import com.foobnix.pdf.info.Playlists;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.TintUtil;
import com.foobnix.pdf.info.Urls;
import com.foobnix.pdf.info.view.AlertDialogs;
import com.foobnix.pdf.info.view.Dialogs;
import com.foobnix.pdf.info.view.DialogsPlaylist;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.pdf.info.wrapper.UITab;
import com.foobnix.pdf.search.activity.HorizontalViewActivity;
import com.foobnix.pdf.search.activity.msg.NotifyAllFragments;
import com.foobnix.pdf.search.activity.msg.UpdateAllFragments;
import com.foobnix.pdf.search.view.AsyncProgressResultToastTask;
import com.foobnix.pdf.search.view.ProgressTask;
import com.foobnix.sys.TempHolder;
import com.foobnix.ui2.AppDB;
import com.foobnix.ui2.FileMetaCore;
import com.foobnix.ui2.MainTabs2;
import com.foobnix.ui2.adapter.TabsAdapter2;

import org.ebookdroid.BookType;
import org.ebookdroid.common.settings.books.SharedBooks;
import org.ebookdroid.ui.viewer.VerticalViewActivity;
import org.greenrobot.eventbus.EventBus;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class ShareDialog {

    public static void showArchive(final Activity a, final File file, final Runnable onDeleteAction) {
        if (ExtUtils.isNotValidFile(file)) {
            Toast.makeText(a, R.string.file_not_found, Toast.LENGTH_LONG)
                 .show();
            return;
        }

        List<String> items = new ArrayList<String>();

        if (!ExtUtils.isImageOrEpub(file)) {
            items.add(a.getString(R.string.convert_to) + " EPUB");
            items.add(a.getString(R.string.convert_to) + " PDF");
        }
        final boolean canDelete = ExtUtils.isExteralSD(file.getPath()) ? true : file.canWrite();
        final boolean isShowInfo = !ExtUtils.isExteralSD(file.getPath());

        items.add(a.getString(R.string.open_with));
        items.add(a.getString(R.string.send_file));

        if (canDelete) {
            items.add(a.getString(R.string.delete));
        }

        if (isShowInfo) {
            items.add(a.getString(R.string.file_info));
        }

        final String chooseTitle = file != null ? file.getPath() : a.getString(R.string.choose_);

        final AlertDialog.Builder builder = new AlertDialog.Builder(a);
        builder.setTitle(R.string.choose_)//
               .setItems(items.toArray(new String[items.size()]), new DialogInterface.OnClickListener() {
                   @Override public void onClick(final DialogInterface dialog, final int which) {
                       int i = 0;
                       if (!ExtUtils.isImageOrEpub(file)) {
                           if (which == i++) {
                               showsItemsDialog(a, chooseTitle, AppState.CONVERTERS.get("EPUB"));
                           }
                           if (which == i++) {
                               showsItemsDialog(a, chooseTitle, AppState.CONVERTERS.get("PDF"));
                           }
                       }
                       if (which == i++) {
                           ExtUtils.openWith(a, file);
                       } else if (which == i++) {
                           ExtUtils.sendFileTo(a, file);
                       } else if (canDelete && which == i++) {
                           FileInformationDialog.dialogDelete(a, file, onDeleteAction);
                       } else if (isShowInfo && which == i++) {
                           FileInformationDialog.showFileInfoDialog(a, file, onDeleteAction);
                       }

                   }
               });
        builder.show();
    }

    ;

    public static void showsItemsDialog(final Activity a, String title, final String[] items) {
        final AlertDialog.Builder builder = new AlertDialog.Builder(a);
        builder.setTitle(title)//
               .setItems(items, new DialogInterface.OnClickListener() {
                   @Override public void onClick(final DialogInterface dialog, final int which) {
                       Urls.open(a, items[which]);
                   }
               });

        AlertDialog dialog = builder.show();

    }

    public static void dirLongPress(final Activity a, final String to, final Runnable onRefresh) {
        List<String> items = new ArrayList<String>();

        items.add(a.getString(R.string.paste));
        items.add(a.getString(R.string.move));
        items.add(a.getString(R.string.cancel));

        final AlertDialog.Builder builder = new AlertDialog.Builder(a);
        builder.setItems(items.toArray(new String[items.size()]), new DialogInterface.OnClickListener() {
            @Override public void onClick(final DialogInterface dialog, final int which) {
                int i = 0;
                if (which == i++) {
                    try {
                        String from = TempHolder.get().copyFromPath;
                        File fromFile = new File(from);
                        File toFile = new File(to, fromFile.getName());

                        if (toFile.exists()) {
                            Toast.makeText(a, R.string.the_file_already_exists_, Toast.LENGTH_SHORT)
                                 .show();
                            return;
                        }

                        LOG.d("Copy from to", from, ">>", to);

                        InputStream input = new BufferedInputStream(new FileInputStream(from));
                        OutputStream output = new BufferedOutputStream(new FileOutputStream(toFile));

                        IOUtils.copyClose(input, output);

                        TempHolder.get().listHash++;

                        Toast.makeText(a, R.string.success, Toast.LENGTH_SHORT)
                             .show();
                        TempHolder.get().copyFromPath = null;
                        onRefresh.run();
                    } catch (Exception e) {
                        LOG.e(e);
                        Toast.makeText(a, R.string.msg_unexpected_error, Toast.LENGTH_SHORT)
                             .show();
                    }
                }
                if (which == i++) {
                    try {
                        String from = TempHolder.get().copyFromPath;
                        File fromFile = new File(from);
                        File toFile = new File(to, fromFile.getName());
                        LOG.d("Copy from to", from, ">>", to);

                        if (toFile.exists()) {
                            Toast.makeText(a, R.string.the_file_already_exists_, Toast.LENGTH_SHORT)
                                 .show();
                            return;
                        }

                        InputStream input = new BufferedInputStream(new FileInputStream(from));
                        OutputStream output = new BufferedOutputStream(new FileOutputStream(toFile));

                        IOUtils.copyClose(input, output);

                        if (fromFile.delete()) {
                            AppData.get()
                                   .moveBook(fromFile.getPath(), toFile.getPath());
                        }
                        TempHolder.get().listHash++;

                        Toast.makeText(a, R.string.success, Toast.LENGTH_SHORT)
                             .show();
                        TempHolder.get().copyFromPath = null;
                        onRefresh.run();
                    } catch (Exception e) {
                        LOG.e(e);
                        Toast.makeText(a, R.string.msg_unexpected_error, Toast.LENGTH_SHORT)
                             .show();
                    }
                }
                if (which == i++) {
                    TempHolder.get().copyFromPath = null;
                    onRefresh.run();
                }
            }
        });
        AlertDialog create = builder.create();
        create.setOnDismissListener(new OnDismissListener() {

            @Override public void onDismiss(DialogInterface dialog) {
                Keyboards.hideNavigation(a);
            }
        });
        create.show();
    }

    public static void show(final Activity a, final File file, final Runnable onDeleteAction, final int page,
                            final DocumentController dc, final Runnable hideShow) {

        if (file == null) {
            Toast.makeText(a, R.string.file_not_found, Toast.LENGTH_LONG)
                 .show();
            return;
        }

        if (!ExtUtils.isExteralSD(file.getPath()) && ExtUtils.isNotValidFile(file)) {
            Toast.makeText(a, R.string.file_not_found, Toast.LENGTH_LONG)
                 .show();
            return;
        }
        final boolean isPDF = BookType.PDF.is(file.getPath());
        final boolean isLibrary = false;// a instanceof MainTabs2 ? false :
        // true;
        final boolean isMainTabs = a instanceof MainTabs2;

        List<String> items = new ArrayList<String>();

        final boolean isTxt = BookType.TXT.is(file.getPath());
        if (isTxt) {
            items.add(a.getString(R.string.edit));
        }

        if (isLibrary) {
            items.add(a.getString(R.string.library));
        }

        if (dc != null) {
            if (a instanceof VerticalViewActivity || dc.isMusicianMode()) {
                items.add("② "+AppState.get().nameHorizontalMode);
            }
            if (a instanceof HorizontalViewActivity || dc.isMusicianMode()) {
                items.add("① "+AppState.get().nameVerticalMode);
            }

            items.add("③ " + a.getString(R.string.librerax));

            if (dc.isMusicianMode() == false) {
                items.add("Ⓜ "+AppState.get().nameMusicianMode);
            }
        }

        if (isPDF) {
           // items.add(a.getString(R.string.make_text_reflow));
            items.add(iconText(a, "⌘", R.string.make_text_reflow));
        }

        if (dc != null) {
            //items.add(a.getString(R.string.fast_reading));
            items.add(iconText(a, "▶▶", R.string.fast_reading));
        }

        //items.add(a.getString(R.string.open_with));
        //items.add(a.getString(R.string.send_file));

        items.add(iconText(a, "⎘", R.string.open_with));
        items.add(iconText(a, "➥", R.string.send_file));

        final boolean isExternalOrCloud = ExtUtils.isExteralSD(file.getPath()) || Clouds.isCloud(file.getPath());
        boolean canDelete1 =
                ExtUtils.isExteralSD(file.getPath()) || Clouds.isCloud(file.getPath()) ? true : file.canWrite();
        final boolean canCopy = !ExtUtils.isExteralSD(file.getPath()) && !Clouds.isCloud(file.getPath());
        final boolean isShowInfo = !ExtUtils.isExteralSD(file.getPath());

        final boolean isRemovedFromLibrary = AppData.get()
                                                    .getAllExcluded()
                                                    .contains(new SimpleMeta(file.getPath()));

        if (file.getPath()
                .contains(AppProfile.PROFILE_PREFIX)) {
            canDelete1 = false;
        }
        final boolean canDelete = canDelete1;

        if (isMainTabs) {
            if (canDelete) {
                //items.add(a.getString(R.string.delete));
                items.add(iconText(a, "⊗", R.string.delete));
            }
            if (canCopy) {
                //items.add(a.getString(R.string.copy));
                items.add(iconText(a, "⧉", R.string.copy));
            }
            if (!isRemovedFromLibrary) {
                items.add(iconText(a,"-",R.string.remove_from_library));
            } else {
                items.add(iconText(a,"+",R.string.add_to_library));
            }
        }

        if (!isExternalOrCloud) {
            items.add(iconText(a, "#", R.string.add_tags));
        }

        if (AppsConfig.isCloudsEnable) {
            items.add(a.getString(R.string.upload_to_cloud));
        }
        final boolean isPlaylist = file.getName()
                                       .endsWith(Playlists.L_PLAYLIST);
        if (!isPlaylist) {
            items.add(iconText(a, "\uD834\uDD1E", R.string.add_to_playlist));
        }

        final boolean isSyncronized = Clouds.isLibreraSyncFile(file);
        if (!isSyncronized) {
            //items.add(a.getString(R.string.sync_book));
            items.add(iconText(a, "↻", R.string.sync_book));
        }
        // A synced book is taken out of the sync in the Library, not in the reader it is open in
        final boolean canUnsync = isMainTabs && Clouds.isLibreraSyncFile(file);
        if (canUnsync) {
            items.add(iconText(a, "☁", R.string.remove_from_cloud));
        }
        // A synced book open in the reader: the place read here goes up now, and the place
        // another device read comes down and is turned to
        final boolean canSyncNow = isSyncronized && a instanceof OpenBookSync.Host
                && AppSP.get().isEnableSync && GFile.isSignedIn(a);
        if (canSyncNow) {
            items.add(iconText(a, "↻", R.string.sync));
        }

        if (isMainTabs) {
            //items.add(a.getString(R.string.delete_reading_progress));
            items.add(iconText(a, "↶", R.string.delete_reading_progress));

        }

        if (isShowInfo) {
            items.add(iconText(a, "ⓘ", R.string.file_info));
        }

        final AlertDialog.Builder builder = new AlertDialog.Builder(a);
        builder.setItems(items.toArray(new String[items.size()]), new DialogInterface.OnClickListener() {
            @Override public void onClick(final DialogInterface dialog, final int which) {
                int i = 0;

                if (isTxt && which == i++) {
                    AlertDialogs.editFileTxt(a, file, AppProfile.DOWNLOADS_DIR, new StringResponse() {
                        @Override public boolean onResultRecive(String string) {
                            if ((a instanceof HorizontalViewActivity || a instanceof VerticalViewActivity) && dc != null) {
                                dc.closeWithAnnotationsSaved(new Runnable() {

                                    @Override public void run() {
                                        ExtUtils.openFile(a, new FileMeta(string));

                                    }
                                });
                            } else {
                                ExtUtils.openFile(a, new FileMeta(string));
                            }
                            return false;
                        }
                    });
                }
                if (isLibrary && which == i++) {
                    a.finish();
                    MainTabs2.startActivity(a, UITab.getCurrentTabIndex(UITab.SearchFragment));
                }

                if (dc != null && (a instanceof HorizontalViewActivity || dc.isMusicianMode()) && which == i++) {
                    dc.closeWithAnnotationsSaved(new Runnable() {

                        @Override public void run() {
                            if (dc.isMusicianMode()) {
                                AppSP.get().readingMode = AppState.READING_MODE_BOOK;
                            } else {
                                AppSP.get().readingMode = AppState.READING_MODE_SCROLL;
                            }
                            ExtUtils.showDocumentWithoutDialog(a, file, a.getIntent()
                                                                         .getStringExtra(
                                                                                 DocumentController.EXTRA_PLAYLIST));

                        }
                    });

                }
                if (dc != null && (a instanceof VerticalViewActivity || dc.isMusicianMode()) && which == i++) {
                    if (dc != null) {
                        dc.closeWithAnnotationsSaved(new Runnable() {

                            @Override public void run() {
                                if (dc.isMusicianMode()) {
                                    AppSP.get().readingMode = AppState.READING_MODE_SCROLL;
                                } else {
                                    AppSP.get().readingMode = AppState.READING_MODE_BOOK;
                                }
                                ExtUtils.showDocumentWithoutDialog(a, file, a.getIntent()
                                                                             .getStringExtra(
                                                                                     DocumentController.EXTRA_PLAYLIST));
                            }
                        });
                    }
                }
                if (dc != null && which == i++) {
                    dc.closeWithAnnotationsSaved(new Runnable() {

                        @Override public void run() {
                            LibreraX.open(a, Uri.fromFile(file), 0f, null);
                        }
                    });
                }
                if (dc != null && dc.isMusicianMode() == false && which == i++) {
                    dc.closeWithAnnotationsSaved(new Runnable() {

                        @Override public void run() {
                            AppSP.get().readingMode = AppState.READING_MODE_MUSICIAN;
                            ExtUtils.showDocumentWithoutDialog(a, file, a.getIntent()
                                                                         .getStringExtra(
                                                                                 DocumentController.EXTRA_PLAYLIST));
                        }
                    });
                }
                if (isPDF && which == i++) {
                    ExtUtils.openPDFInTextReflow(a, file, page + 1, dc);
                }
                if (dc != null && which == i++) {
                    if (hideShow != null) {
                        AppState.get().isEditMode = false;
                        hideShow.run();
                    }
                    DialogSpeedRead.show(a, dc);
                } else if (which == i++) {
                    withAnnotations(dc, file, f -> {
                        ExtUtils.openWith(a, f);
                        return false;
                    });
                } else if (which == i++) {
                    withAnnotations(dc, file, f -> {
                        ExtUtils.sendFileTo(a, f);
                        return false;
                    });
                } else if (isMainTabs && canDelete && which == i++) {
                    FileInformationDialog.dialogDelete(a, file, onDeleteAction);
                } else if (isMainTabs && canCopy && which == i++) {
                    TempHolder.get().copyFromPath = file.getPath();
                    Toast.makeText(a, R.string.copy, Toast.LENGTH_SHORT)
                         .show();
                    EventBus.getDefault()
                            .post(new UpdateAllFragments());
                } else if (isMainTabs && which == i++) {
                    if (isRemovedFromLibrary) {

                        FileMeta load = AppDB.get()
                                             .load(file.getPath());
                        if (load != null) {
                            load.setIsSearchBook(true);
                            AppDB.get()
                                 .update(load);
                            AppData.get()
                                   .removeExcluded(load);
                        }

                    } else {
                        FileMeta load = AppDB.get()
                                             .load(file.getPath());
                        if (load != null) {
                            load.setIsSearchBook(false);
                            load.setIsStar(false);

                            AppDB.get()
                                 .update(load);

                            AppData.get()
                                   .removeFavorite(load);
                            AppData.get()
                                   .addExclue(load.getPath());

                            Tags2.updateTagsDB();

                        }
                    }

                    EventBus.getDefault()
                            .post(new UpdateAllFragments());
                } else if (!isExternalOrCloud && which == i++) {
                    Dialogs.showTagsDialog(a, file, false, new Runnable() {
                        @Override public void run() {
                            Tags2.updateTagsDB();

                        }
                    });
                } else if (AppsConfig.isCloudsEnable && which == i++) {
                    showAddToCloudDialog(a, file);
                } else if (!isPlaylist && which == i++) {
                    DialogsPlaylist.showPlaylistsDialog(a, null, file);
                } else if (!isSyncronized && which == i++) {
                    final File to = new File(AppProfile.SYNC_FOLDER_BOOKS, file.getName());
                    // A book of hundreds of megabytes, or a slow card: not on the main thread (ANR, 10.2.51)
                    new ProgressTask<Boolean>() {
                        @Override public Context getContext() {
                            return a;
                        }

                        @Override protected Boolean doInBackground(Object... params) {
                            boolean result = IO.copyFile(file, to);
                            if (result && AppSP.get().isEnableSync) {

                                AppDB.get()
                                     .setIsSearchBook(file.getPath(), false);
                                FileMetaCore.createMetaIfNeed(to.getPath(), true);

                                //String tags = TagData.getTags(file.getPath());
                                //TagData.saveTags(to.getPath(), tags);

                                boolean isRecent = AppData.contains(AppData.get()
                                                                           .getAllRecent(false), file.getPath());
                                LOG.d("isRecent", isRecent, file.getPath());

                                if (isRecent) {
                                    AppData.get()
                                           .removeRecent(new FileMeta(file.getPath()));

                                    final FileMeta load = AppDB.get()
                                                               .load(file.getPath());
                                    if (load != null && load.getIsRecentTime() != null) {
                                        AppData.get()
                                               .addRecent(new SimpleMeta(to.getPath(), load.getIsRecentTime()));
                                    } else {
                                        AppData.get()
                                               .addRecent(new SimpleMeta(to.getPath()));
                                    }
                                }

                                final List<AppBookmark> bookmarks = BookmarksData.get()
                                                                                 .getBookmarksByBook(file.getPath());
                                for (AppBookmark appBookmark : bookmarks) {
                                    appBookmark.path = MyPath.toRelative(to.getPath());
                                    BookmarksData.get()
                                                 .add(appBookmark);
                                }
                            }
                            return result;
                        }

                        @Override protected void onPostExecute(Boolean result) {
                            if (result && AppSP.get().isEnableSync) {
                                GFile.runSyncService(a);
                            }
                            TempHolder.listHash++;
                            EventBus.getDefault()
                                    .post(new UpdateAllFragments());
                        }
                    }.execute();

                } else if (canUnsync && which == i++) {
                    removeFromCloud(a, file);
                } else if (canSyncNow && which == i++) {
                    ((OpenBookSync.Host) a).getOpenBookSync().syncNow();
                } else if (isMainTabs && which == i++) {
                    SharedBooks.deleteProgress(file.getPath());
                    EventBus.getDefault()
                            .post(new UpdateAllFragments());

                } else if (isShowInfo && which == i++) {
                    FileInformationDialog.showFileInfoDialog(a, file, onDeleteAction);
                }

            }

        });
        AlertDialog create = builder.create();

        IMG.pauseRequests(a);
        create.setOnDismissListener(new OnDismissListener() {

            @Override public void onDismiss(DialogInterface dialog) {
                IMG.resumeRequests(a);
                Keyboards.hideNavigation(a);
            }

        });
        create.show();
//        MyPopupMenu menu = new MyPopupMenu(a, null);
//
//        menu.getMenu(R.drawable.glyphicons_basic_578_share, R.string.share, () -> ExtUtils.openPDFInTextReflow(a, file, page + 1, dc));
//        menu.getMenu(R.drawable.glyphicons_2_book_open, R.string.open_with, () -> ExtUtils.openPDFInTextReflow(a, file, page + 1, dc));
//
//        menu.show();
    }

    /**
     * Takes a synced book out of the sync, the way Sync put it in. Sync copied the book into the
     * sync folder and hid the file it came from; here that file comes back to the Library, or, if
     * it is gone, the book is copied out to Downloads. The recent entry, the bookmarks and the
     * star go over to it; the progress is kept by file name, so the name is kept too. The synced
     * copy is deleted here and trashed on Drive, so the other devices drop it on their next sync.
     */
    private static void removeFromCloud(final Activity a, final File file) {
        final File synced = Clouds.isLibreraSyncRootFolder(file.getPath())
                ? file : new File(AppProfile.SYNC_FOLDER_BOOKS, file.getName());
        AlertDialogs.showDialog(a, a.getString(R.string.remove_from_cloud_confirm), a.getString(R.string.remove_from_cloud), () ->
                new AsyncProgressResultToastTask(a, result -> {
                    if (result) {
                        GFile.runSyncService(a);
                    }
                    TempHolder.listHash++;
                    EventBus.getDefault()
                            .post(new UpdateAllFragments());
                    return false;
                }) {
                    @Override protected Boolean doInBackground(Object... objects) {
                        try {
                            return unsync(synced);
                        } catch (Exception e) {
                            LOG.e(e);
                            return false;
                        }
                    }
                }.execute());
    }

    static boolean unsync(final File synced) throws java.io.IOException {
        if (!synced.isFile()) {
            return false;
        }
        File local = findUnsyncedCopy(synced);
        if (local == null) {
            local = new File(AppProfile.DOWNLOADS_DIR, synced.getName());
            if (local.exists() && !IO.sameContent(local, synced)) {
                // Another file of that name is there already: the book goes beside it
                final String name = synced.getName();
                final int dot = name.lastIndexOf('.');
                final String base = dot > 0 ? name.substring(0, dot) : name;
                final String ext = dot > 0 ? name.substring(dot) : "";
                for (int n = 1; local.exists(); n++) {
                    local = new File(AppProfile.DOWNLOADS_DIR, base + " (" + n + ")" + ext);
                }
            }
            if (!local.exists() && !IO.copyFile(synced, local)) {
                return false;
            }
        }
        LOG.d("removeFromCloud", synced.getPath(), "->", local.getPath());
        FileMetaCore.createMetaIfNeed(local.getPath(), true);
        AppDB.get()
             .setIsSearchBook(local.getPath(), true);

        final FileMeta meta = AppDB.get()
                                   .load(synced.getPath());
        if (meta != null && meta.getIsRecentTime() != null
                && AppData.contains(AppData.get().getAllRecent(false), synced.getPath())) {
            AppData.get()
                   .addRecent(new SimpleMeta(local.getPath(), meta.getIsRecentTime()));
        }
        if (meta != null && Boolean.TRUE.equals(meta.getIsStar())) {
            AppData.get()
                   .addFavorite(new SimpleMeta(local.getPath()));
        }
        for (AppBookmark bookmark : BookmarksData.get()
                                                 .getBookmarksByBook(synced.getPath())) {
            bookmark.path = MyPath.toRelative(local.getPath());
            BookmarksData.get()
                         .add(bookmark);
        }

        AppData.get()
               .removeRecent(new FileMeta(synced.getPath()));
        AppData.get()
               .removeFavorite(synced.getPath());
        AppDB.get()
             .deleteBy(synced.getPath());
        synced.delete();
        // Recorded before it is tried, so a sync later still trashes it on Drive
        GFile.deleteRemoteFile(synced);
        return true;
    }

    /**
     * The file a synced book was copied from, if it is still there: Sync hid it from the Library,
     * so it is a hidden book of the same name outside the sync folder - and with the same content:
     * another book of that name and size was taken for it, and the only copy of this one deleted.
     */
    private static File findUnsyncedCopy(final File synced) {
        try {
            for (FileMeta meta : AppDB.get()
                                      .getDao()
                                      .queryBuilder()
                                      .where(FileMetaDao.Properties.Path.like("%/" + synced.getName()))
                                      .list()) {
                final String path = meta.getPath();
                if (path == null || Clouds.isLibreraSyncRootFolder(path) || !synced.getName()
                                                                                   .equals(ExtUtils.getFileName(path))) {
                    continue;
                }
                final File f = new File(path);
                if (f.isFile() && IO.sameContent(f, synced)) {
                    return f;
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return null;
    }

    /**
     * The open book goes out with the annotations drawn on it: they are written first, or asked
     * about, as on closing it. Another book goes as it is.
     */
    private static void withAnnotations(final DocumentController dc, final File file, final ResultResponse<File> send) {
        if (dc != null && file != null && file.equals(dc.getCurrentBook())) {
            dc.withAnnotationsSaved(send);
        } else {
            send.onResultRecive(file);
        }
    }

    public static void showAddToCloudDialog(final Activity a, final File file) {
        final AlertDialog.Builder inner = new AlertDialog.Builder(a);
        inner.setTitle(R.string.upload_to_cloud);

        List<Pair<Integer, Integer>> list = Arrays.asList(//
                new Pair<Integer, Integer>(R.string.dropbox, R.drawable.dropbox), //
                new Pair<Integer, Integer>(R.string.google_drive, R.drawable.gdrive), //
                new Pair<Integer, Integer>(R.string.one_drive, R.drawable.onedrive)//
                                                         );

        inner.setAdapter(new BaseItemLayoutAdapter<Pair<Integer, Integer>>(a, R.layout.item_dict_line, list) {
            @Override public void populateView(View layout, int position, Pair<Integer, Integer> item) {
                ((TextView) layout.findViewById(R.id.text1)).setText(item.first);
                ImageView imageView = (ImageView) layout.findViewById(R.id.image1);
                imageView.setImageResource(item.second);

                TintUtil.setNoTintImage(imageView);

                if (R.string.dropbox == item.first && !Clouds.get()
                                                             .isDropbox()) {
                    TintUtil.setTintImageNoAlpha(imageView, Color.LTGRAY);
                }

                if (R.string.google_drive == item.first && !Clouds.get()
                                                                  .isGoogleDrive()) {
                    TintUtil.setTintImageNoAlpha(imageView, Color.LTGRAY);

                }
                if (R.string.one_drive == item.first && !Clouds.get()
                                                               .isOneDrive()) {
                    TintUtil.setTintImageNoAlpha(imageView, Color.LTGRAY);

                }

            }
        }, new DialogInterface.OnClickListener() {

            @Override public void onClick(DialogInterface dialog, int which) {
                if (which == 0) {
                    if (Clouds.get()
                              .isDropbox()) {
                        Clouds.get()
                              .syncronizeAdd(a, file, Clouds.get().dropbox);
                    } else {
                        Clouds.get()
                              .loginToDropbox(a, new Runnable() {
                                  @Override public void run() {
                                      Clouds.get()
                                            .syncronizeAdd(a, file, Clouds.get().dropbox);
                                  }
                              });
                    }
                } else if (which == 1) {

                    if (Clouds.get()
                              .isGoogleDrive()) {
                        Clouds.get()
                              .syncronizeAdd(a, file, Clouds.get().googleDrive);
                    } else {
                        Clouds.get()
                              .loginToDropbox(a, new Runnable() {
                                  @Override public void run() {
                                      Clouds.get()
                                            .syncronizeAdd(a, file, Clouds.get().googleDrive);
                                  }
                              });
                    }

                } else if (which == 2) {
                    if (Clouds.get()
                              .isOneDrive()) {
                        Clouds.get()
                              .syncronizeAdd(a, file, Clouds.get().oneDrive);
                    } else {
                        Clouds.get()
                              .loginToDropbox(a, new Runnable() {

                                  @Override public void run() {
                                      Clouds.get()
                                            .syncronizeAdd(a, file, Clouds.get().oneDrive);
                                  }
                              });
                    }
                }

            }

        });
        inner.show();
    }

}
