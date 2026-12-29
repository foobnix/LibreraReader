package com.foobnix.ui2.adapter;

import com.foobnix.android.utils.Views;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import androidx.documentfile.provider.DocumentFile;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.ResultResponse;
import com.foobnix.android.utils.ResultResponse2;
import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppData;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.model.SimpleMeta;
import com.foobnix.model.Tags2;
import com.foobnix.pdf.info.ADS;
import com.foobnix.pdf.info.Clouds;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.IMG;
import com.foobnix.pdf.info.Playlists;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.view.Dialogs;
import com.foobnix.pdf.info.view.DialogsPlaylist;
import com.foobnix.pdf.info.view.Downloader;
import com.foobnix.pdf.info.widget.FileInformationDialog;
import com.foobnix.pdf.info.widget.ShareDialog;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.pdf.info.wrapper.UITab;
import com.foobnix.pdf.search.activity.msg.NotifyAllFragments;
import com.foobnix.pdf.search.activity.msg.OpenDirMessage;
import com.foobnix.pdf.search.activity.msg.OpenTagMessage;
import com.foobnix.pdf.search.view.AsyncProgressTask;
import com.foobnix.sys.TempHolder;
import com.foobnix.ui2.AppDB;
import com.foobnix.ui2.MainTabs2;
import com.foobnix.ui2.fragment.UIFragment;

import org.greenrobot.eventbus.EventBus;

import java.io.File;

public class DefaultListeners {

    public static void bindAdapter(final Activity a, final FileMetaAdapter searchAdapter, final DocumentController dc,
                                   final Runnable onClick) {

        searchAdapter.setOnItemClickListener(result -> {
            onClick.run();
            dc.closeWithAnnotationsSaved(() -> ExtUtils.showDocumentWithoutDialog(a, new File(result.getPath()), null));
            return false;
        });
        searchAdapter.setOnItemLongClickListener(onLongClickChooser(a, searchAdapter));
        searchAdapter.setOnMenuClickListener(getOnMenuClick(a, searchAdapter));
        searchAdapter.setOnStarClickListener(getOnStarClick(a));
    }

    public static void bindAdapter(final Activity a, final FileMetaAdapter searchAdapter) {
        searchAdapter.setOnItemClickListener(getOnItemClickListener(a));
        searchAdapter.setOnItemLongClickListener(onLongClickChooser(a, searchAdapter));
        searchAdapter.setOnMenuClickListener(getOnMenuClick(a, searchAdapter));
        searchAdapter.setOnStarClickListener(getOnStarClick(a));
        searchAdapter.setOnTagClickListner(result -> {
            showBooksByTag(a, result);
            return false;
        });
    }

    public static ResultResponse<FileMeta> onLongClickChooser(final Activity a,FileMetaAdapter searchAdapter) {
        return fileMeta -> {
            if(AppState.get().defaultLongClick == AppState.ACTION_BOOK_INFORMATION){
                return getOnItemLongClickListenerFileInfo(a, searchAdapter).onResultRecive(fileMeta);
            }else if(AppState.get().defaultLongClick == AppState.ACTION_BOOK_MENU){
                return getOnMenuClick(a, searchAdapter).onResultRecive(fileMeta);
            }
            return false;
        };

    }

    public static void showBooksByTag(final Activity a, String result) {
        Intent intent = new Intent(UIFragment.INTENT_TINT_CHANGE)//
                                                                 .putExtra(MainTabs2.EXTRA_PAGE_NUMBER,
                                                                         UITab.getCurrentTabIndex(
                                                                                 UITab.SearchFragment));//
        LocalBroadcastManager.getInstance(a)
                             .sendBroadcast(intent);

        EventBus.getDefault()
                .post(new OpenTagMessage(result));
    }

    public static void bindAdapterAuthorSerias(Activity a, final FileMetaAdapter searchAdapter) {
        searchAdapter.setOnAuthorClickListener(getOnAuthorClickListener(a));
        searchAdapter.setOnSeriesClickListener(getOnSeriesClickListener(a));

    }

    public static ResultResponse<FileMeta> getOnItemClickListener(final Activity a) {
        return new ResultResponse<FileMeta>() {

            @Override public boolean onResultRecive(final FileMeta result) {

                if (false) {
                    Dialogs.testWebView(a, result.getPath());
                    return false;
                }

                if (result.getPath()
                          .endsWith(Playlists.L_PLAYLIST)) {
                    DialogsPlaylist.showPlayList(a, result.getPath(), null);
                    return true;
                }

                boolean isFolder = AppDB.get()
                                        .isFolder(result);

                if (!isFolder && result.getPath()
                                       .startsWith(Clouds.PREFIX_CLOUD)) {

                    Downloader.openOrDownload(a, result, new Runnable() {

                        @Override public void run() {
                            IMG.clearCache(result.getPath());

                            Intent intent = new Intent(UIFragment.INTENT_TINT_CHANGE)//
                                                                                     .putExtra(
                                                                                             MainTabs2.EXTRA_NOTIFY_REFRESH,
                                                                                             true)//
                                                                                     .putExtra(
                                                                                             MainTabs2.EXTRA_PAGE_NUMBER,
                                                                                             -2);//
                            LocalBroadcastManager.getInstance(a)
                                                 .sendBroadcast(intent);
                        }
                    });

                    return false;
                }

                if (isTagCicked(a, result)) {
                    return true;
                }

                // final File item = new File(result.getPath());
                if (isFolder) {
                    final int currentTabIndex = UITab.getCurrentTabIndex(UITab.BrowseFragment);
                    Intent intent = new Intent(UIFragment.INTENT_TINT_CHANGE)//

                                                                             .putExtra(MainTabs2.EXTRA_PAGE_NUMBER,
                                                                                     currentTabIndex);//

                    LOG.d("EXTRA_PAGE_NUMBER", AppState.get().tabsOrder9, currentTabIndex);

                    LocalBroadcastManager.getInstance(a)
                                         .sendBroadcast(intent);

                    EventBus.getDefault()
                            .post(new OpenDirMessage(result.getPath()));

                } else {
                    if (AppSP.get().readingMode == AppState.READING_MODE_OPEN_WITH) {
                        AppData.get()
                               .addRecent(new SimpleMeta(result.getPath()));
                        EventBus.getDefault()
                                .post(new NotifyAllFragments());
                        ExtUtils.openWith(a, new File(result.getPath()));
                        return false;
                    }

                    if (AppSP.get().readingMode == AppState.READING_MODE_TAG_MANAGER && !ExtUtils.isExteralSD(
                            result.getPath())) {
                        Dialogs.showTagsDialog(a, new File(result.getPath()), true, new Runnable() {

                            @Override public void run() {
                                Tags2.updateTagsDB();

                            }
                        });
                    } else {
                        ExtUtils.openFile(a, result);
                    }
                }
                return false;
            }

        };
    }

    ;

    private static boolean isTagCicked(final Activity a, FileMeta result) {
        if (result.getCusType() != null && result.getCusType() == FileMetaAdapter.DISPALY_TYPE_LAYOUT_TAG) {
            showBooksByTag(a, result.getPathTxt());
            return true;
        }
        return false;
    }

    public static ResultResponse<FileMeta> getOnItemLongClickListenerFileInfo(final Activity a,
                                                                              final FileMetaAdapter searchAdapter) {
        return result -> {
            LOG.d("getOnItemLongClickListener");

            if (result.getPath() != null && result.getPath()
                                                  .endsWith(Playlists.L_PLAYLIST)) {
                ExtUtils.openFile(a, result);
                return false;
            }

            if (ExtUtils.isExteralSD(result.getPath())) {
                return false;
            }

            if (isTagCicked(a, result)) {
                return true;
            }

            File file = new File(result.getPath());

            if (Clouds.isCloud(file.getPath()) && Clouds.isCacheFileExist(file.getPath())) {
                file = Clouds.getCacheFile(file.getPath());
            }

            if (file.isDirectory()) {
                Intent intent = new Intent(UIFragment.INTENT_TINT_CHANGE)//
                                                                         .putExtra(MainTabs2.EXTRA_PAGE_NUMBER,
                                                                                 UITab.getCurrentTabIndex(
                                                                                         UITab.BrowseFragment));//
                LocalBroadcastManager.getInstance(a)
                                     .sendBroadcast(intent);

                EventBus.getDefault()
                        .post(new OpenDirMessage(result.getPath()));
                return true;
            }

            Runnable onDeleteAction = new Runnable() {

                @Override public void run() {
                    deleteFile(a, searchAdapter, result);
                }

            };
            if (ExtUtils.doifFileExists(a, file)) {
                FileInformationDialog.showFileInfoDialog(a, file, onDeleteAction);
            }
            return true;
        };
    }

    ;

    /**
     * Deletes the book's file, then its row, off the main thread: another writer - a scan saving
     * its books - holds the database for as long as it takes, and the app froze on it (ANR,
     * 10.2.51). The lists are told only once the row is gone, or one read meanwhile would bring
     * the book back.
     */
    static void deleteFile(final Activity a, final FileMetaAdapter searchAdapter, final FileMeta result) {
        final String path = result.getPath();
        if (!ExtUtils.isExteralSD(path) && Clouds.isCloud(path)) {
            removeCloudFile(a, searchAdapter, result);
            return;
        }
        final Context context = a.getApplicationContext();
        new Thread(() -> {
            boolean deleted = false;
            try {
                if (ExtUtils.isExteralSD(path)) {
                    final DocumentFile doc = DocumentFile.fromSingleUri(context, Uri.parse(path));
                    deleted = doc != null && doc.delete();
                } else {
                    deleted = new File(path).delete();
                }
                LOG.d("Delete-file", path, deleted);
                if (deleted) {
                    AppDB.get().delete(result);
                    Tags2.updateTagsDB();
                }
            } catch (Exception e) {
                LOG.e(e);
            }
            final boolean gone = deleted;
            Views.handler.post(() -> {
                if (!gone) {
                    Toast.makeText(context, R.string.can_t_delete_file, Toast.LENGTH_LONG).show();
                    return;
                }
                TempHolder.listHash++;
                searchAdapter.getItemsList().remove(result);
                searchAdapter.notifyDataSetChanged();
                EventBus.getDefault().post(new NotifyAllFragments());
            });
        }, "@T DeleteFile").start();
    }

    private static void removeSyncFile(final Activity a, final FileMetaAdapter searchAdapter, final FileMeta result) {
        new AsyncProgressTask<Boolean>() {

            @Override public Context getContext() {
                return a;
            }

            @Override protected Boolean doInBackground(Object... params) {
                try {
                    String cloudFile = Clouds.LIBRERA_SYNC_ONLINE_FOLDER + "/" + ExtUtils.getFileName(result.getPath());
                    LOG.d("delete dropbox", cloudFile);
                    if (!Clouds.get().dropbox.exists(cloudFile)) {
                        return true;
                    }
                    Clouds.get().dropbox.delete(cloudFile);
                } catch (Exception e) {
                    LOG.e(e);
                    return false;
                }
                return true;
            }

            @Override protected void onPostExecute(Boolean status) {
                super.onPostExecute(status);
                LOG.d("Delete status", status);
                if (status != null && status == true) {

                    TempHolder.listHash++;
                    AppDB.get()
                         .delete(result);
                    searchAdapter.getItemsList()
                                 .remove(result);
                    searchAdapter.notifyDataSetChanged();

                    new File(result.getPath()).delete();

                    File cacheFile = Clouds.getCacheFile(result.getPath());
                    if (cacheFile != null && cacheFile.delete()) {

                        FileMeta cacheMeta = new FileMeta(cacheFile.getPath());
                        AppDB.get()
                             .delete(cacheMeta);
                        searchAdapter.getItemsList()
                                     .remove(cacheMeta);
                    }

                } else {
                    Toast.makeText(a, R.string.can_t_delete_file, Toast.LENGTH_LONG)
                         .show();
                }
            }

            ;

        }.execute();
    }

    private static void removeCloudFile(final Activity a, final FileMetaAdapter searchAdapter, final FileMeta result) {
        new AsyncProgressTask<Boolean>() {

            @Override public Context getContext() {
                return a;
            }

            @Override protected Boolean doInBackground(Object... params) {
                try {
                    String path = Clouds.getPath(result.getPath());
                    LOG.d("Delete file", result.getPath(), path);
                    Clouds.get()
                          .cloud(result.getPath())
                          .delete(path);
                } catch (Exception e) {
                    LOG.e(e);
                    return false;
                }
                return true;
            }

            @Override protected void onPostExecute(Boolean status) {
                super.onPostExecute(status);
                LOG.d("Delete status", status);
                if (status != null && status == true) {

                    TempHolder.listHash++;
                    AppDB.get()
                         .delete(result);
                    searchAdapter.getItemsList()
                                 .remove(result);
                    searchAdapter.notifyDataSetChanged();

                    File cacheFile = Clouds.getCacheFile(result.getPath());

                    if (cacheFile != null && cacheFile.delete()) {

                        FileMeta cacheMeta = new FileMeta(cacheFile.getPath());
                        AppDB.get()
                             .delete(cacheMeta);
                        searchAdapter.getItemsList()
                                     .remove(cacheMeta);
                    }

                    Clouds.runSync(a);
                } else {
                    Toast.makeText(a, R.string.can_t_delete_file, Toast.LENGTH_LONG)
                         .show();
                }
            }

            ;

        }.execute();
    }

    public static ResultResponse<FileMeta> getOnMenuClick(final Activity a, final FileMetaAdapter searchAdapter) {
        return result -> {

            if (result.getPath() != null && result.getPath()
                                                  .endsWith(Playlists.L_PLAYLIST)) {
                ExtUtils.openFile(a, result);
                return false;
            }

            ADS.hideAdsTemp(a);

            File file = new File(result.getPath());

            if (Clouds.isCloud(file.getPath()) && Clouds.isCacheFileExist(file.getPath())) {
                file = Clouds.getCacheFile(file.getPath());
            }

            Runnable onDeleteAction = new Runnable() {

                @Override public void run() {
                    deleteFile(a, searchAdapter, result);
                }

            };

            if (ExtUtils.isExteralSD(result.getPath())) {
                ShareDialog.show(a, file, onDeleteAction, -1, null, null);
            } else {

                if (ExtUtils.doifFileExists(a, result.getPath())) {

                    if (ExtUtils.isNotSupportedFile(file)) {
                        ShareDialog.showArchive(a, file, onDeleteAction);
                    } else {
                        ShareDialog.show(a, file, onDeleteAction, -1, null, null);
                    }
                }
            }

            return false;
        };
    }

    ;

    public static ResultResponse<String> getOnAuthorClickListener(final Activity a) {
        return new ResultResponse<String>() {

            @Override public boolean onResultRecive(String result) {

                result = AppDB.SEARCH_IN.AUTHOR.getDotPrefix() + " " + result;

                Intent intent = new Intent(UIFragment.INTENT_TINT_CHANGE)//
                                                                         .putExtra(MainTabs2.EXTRA_SEACH_TEXT, result)//
                                                                         .putExtra(MainTabs2.EXTRA_PAGE_NUMBER,
                                                                                 UITab.getCurrentTabIndex(
                                                                                         UITab.SearchFragment));//

                LocalBroadcastManager.getInstance(a)
                                     .sendBroadcast(intent);
                return false;
            }
        };
    }

    public static ResultResponse<String> getOnSeriesClickListener(final Activity a) {
        return new ResultResponse<String>() {

            @Override public boolean onResultRecive(String result) {

                result = AppDB.SEARCH_IN.SERIES.getDotPrefix() + " " + result;

                Intent intent = new Intent(UIFragment.INTENT_TINT_CHANGE)//
                                                                         .putExtra(MainTabs2.EXTRA_SEACH_TEXT, result)//
                                                                         .putExtra(MainTabs2.EXTRA_PAGE_NUMBER,
                                                                                 UITab.getCurrentTabIndex(
                                                                                         UITab.SearchFragment));//

                LocalBroadcastManager.getInstance(a)
                                     .sendBroadcast(intent);
                return false;
            }
        };
    }

    public static ResultResponse2<FileMeta, FileMetaAdapter> getOnStarClick(final Activity a) {
        return new ResultResponse2<FileMeta, FileMetaAdapter>() {

            @Override public boolean onResultRecive(FileMeta fileMeta, FileMetaAdapter adapter) {
                Boolean isStar = fileMeta.getIsStar();

                if (isStar == null) {
                    isStar = AppDB.get()
                                  .isStarFolder(fileMeta.getPath());
                }

                fileMeta.setIsStar(!isStar);

                if (fileMeta.getIsStar()) {
                    AppData.get()
                           .addFavorite(new SimpleMeta(fileMeta.getPath(), System.currentTimeMillis()));
                } else {
                    AppData.get()
                           .removeFavorite(fileMeta);
                }

                fileMeta.setIsStarTime(System.currentTimeMillis());
                AppDB.get()
                     .save(fileMeta);

                if (adapter != null) {
                    adapter.notifyDataSetChanged();
                }
                TempHolder.listHash++;


                return false;
            }
        };
    }

    ;

}
