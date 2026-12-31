package com.foobnix;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.widget.Toast;

import com.foobnix.android.utils.Cursors;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.MyMath;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.dao2.FileMeta;
import com.foobnix.mobi.parser.IOUtils;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.TintUtil;
import com.foobnix.pdf.info.Android6;
import com.foobnix.pdf.info.AppOpenAds;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.TempBook;
import com.foobnix.pdf.info.view.MyProgressDialog;
import com.foobnix.ui2.MyContextWrapper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

public class OpenerActivity extends Activity {
    public static String TAG = "OpenerActivity";

    public static String findFileInDownloads(Context context, String name, String id) {
        try {
            ContentResolver contentResolver = context.getContentResolver();
            Uri uri = MediaStore.Files.getContentUri("external");

            String[] projection = {
                    MediaStore.Files.FileColumns.DATA
            };

            String selection = MediaStore.Files.FileColumns._ID + " = ? AND " +
                    MediaStore.Files.FileColumns.DISPLAY_NAME + " = ?";

            String[] selectionArgs = new String[]{id, name};

            try (Cursor cursor = contentResolver.query(uri, projection, selection, selectionArgs, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int filePathId = cursor.getColumnIndex(MediaStore.Files.FileColumns.DATA);
                    String filePath = cursor.getString(filePathId);
                    LOG.d(TAG, "FileFinder", "File Path: " + filePath);
                    return filePath;
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }

        return null;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (AppState.get().isDayNotInvert) {
            setTheme(R.style.StyledIndicatorsWhite);
        } else {
            setTheme(R.style.StyledIndicatorsBlack);
        }
        TintUtil.applyInkTheme(this);

        super.onCreate(savedInstanceState);


//        if (!Android6.canWrite(this)) {
//            Android6.checkPermissions(this, true);
//            return;
//        }


        if (getIntent() == null) {
            Toast.makeText(this, R.string.msg_unexpected_error, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        Uri uri = getIntent().getData();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN) {
            try {
                if (uri == null && getIntent().getClipData() != null) {
                    getIntent().setData(getIntent().getClipData().getItemAt(0).getUri());
                }
            } catch (Exception e) {
                LOG.e(e);
            }

        }
        if (uri == null) {
            Toast.makeText(this, R.string.msg_unexpected_error, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }


        LOG.d(TAG, getIntent());
        LOG.d(TAG, " Uri", uri);
        LOG.d(TAG, " dataPath", getDataPath());
        LOG.d(TAG, " Scheme", getIntent().getScheme());
        LOG.d(TAG, " Mime", getIntent().getType());

        // Read from a copy that goes when the book is closed, unless the reader saves it
        File downloadsDir = TempBook.dir(getApplicationContext());

        File file = new File("");

        if ("file".equals(uri.getScheme())) {
            LOG.d(TAG, "Find file in file");
            file = new File(uri.getPath());
        }

        String name = getCursorValue(MediaStore.MediaColumns.DISPLAY_NAME);
        String id = uri.getLastPathSegment();
        String size = getCursorValue(MediaStore.MediaColumns.SIZE);
        String dataPath = getDataPath();

        LOG.d(TAG, "id", id, "name", name, "size", size);

        if (!readable(file)) {
            LOG.d(TAG, "Find file in getLastPathSegment");
            if (id != null) {
                String utfID = Uri.decode(id).replace("file://", "");
                LOG.d(TAG, "utfID", utfID);
                file = new File(utfID);
                LOG.d(TAG, "File:", file.getPath());
            }
        }


        if (!readable(file)) {
            LOG.d(TAG, "Find file in getDataPath");
            file = new File(dataPath);
            LOG.d(TAG, "File:", file.getPath());
        }
        if (!readable(file)) {
            LOG.d(TAG, "Find file in getDataPath /indexOf 1");
            int beginIndex = dataPath.indexOf("/", 1);
            if (beginIndex > 0) {
                file = new File(dataPath.substring(beginIndex));
            }
            LOG.d(TAG, "File:", file.getPath());
        }
        if (!readable(file)) {
            LOG.d(TAG, "Find file in getDataPath /indexOf 2");
            int beginIndex = dataPath.indexOf("/", 1);
            if (beginIndex > 0) {
                file = new File(dataPath.substring(beginIndex));
            }
            LOG.d(TAG, "File:", file.getPath());
        }

        if (!readable(file)) {
            LOG.d(TAG, "Find file in Telegram");
            if (dataPath.startsWith("/media/Android/data/org.telegram.messenger/files/")) {
                file = new File(AppProfile.DOWNLOADS_DIR, "Telegram/" + name);
            }
            LOG.d(TAG, "File:", file.getPath());
        }

        if (!readable(file) && id != null) {
            LOG.d(TAG, "Find file in all Downloads by name and id", name, id);
            String documentID = id.replaceAll("\\D", "");
            LOG.d(TAG, "documentID", documentID);
            String fileInDownlaods = findFileInDownloads(this, name, documentID);
            if (fileInDownlaods != null) {
                LOG.d(TAG, "findFileInDownloads", fileInDownlaods);
                file = new File(fileInDownlaods);
            }
            LOG.d(TAG, "File:", file.getPath());
        }
//        if (!readable(file)) {
//            LOG.d(TAG, "Find file in [Downloads]");
//            if (TxtUtils.isEmpty(ExtUtils.getFileExtension(name))) {
//                String extByMimeType = ExtUtils.getExtByMimeType(getIntent().getType());
//                LOG.d("extByMimeType", extByMimeType, getIntent().getType());
//                name = name + "." + extByMimeType;
//            }
//            name = TxtUtils.fixFileName(name);
//            file = new File(AppProfile.DOWNLOADS_DIR, name);
//        }

        if (!readable(file)) {
            LOG.d(TAG, "Find file in [Librera/Downloads]");
            downloadsDir.mkdirs();
            LOG.d(TAG, "Find file in [Downloads]");
            if (TxtUtils.isEmpty(ExtUtils.getFileExtension(name))) {
                String extByMimeType = ExtUtils.getExtByMimeType(getIntent().getType());
                LOG.d("extByMimeType", extByMimeType, getIntent().getType());
                name = name + "." + extByMimeType;
            }
            name = TxtUtils.fixFileName(name);
            file = new File(downloadsDir, name);

            // Saved from here before: the book in the download folder is the one read
            File savedBook = TempBook.findSaved(name, size);
            if (savedBook != null) {
                LOG.d(TAG, "Saved before", savedBook);
                file = savedBook;
            }


            if (TempBook.is(file.getPath()) && file.length() != MyMath.longValueOfNoException(size)) {
                file.delete();
                LOG.d(TAG, "Delete old file");
            }
            LOG.d(TAG, "File:", file.getPath());
        }

        if (!file.isFile()) {
            copyAndOpen(uri, file);
            return;
        }
        open(libraryBook(file));
    }

    /**
     * Copies the book handed over by another app, then opens it. Off the main thread: the other
     * app may be downloading it as it is read, and that froze this one (ANR, 10.2.51).
     */
    private void copyAndOpen(final Uri uri, final File file) {
        LOG.d(TAG, "Create file in [Librera/Downloads]");
        final Handler main = new Handler(Looper.getMainLooper());
        final MyProgressDialog[] progress = new MyProgressDialog[1];
        // Most books are here before anyone would have seen it
        final Runnable showProgress = () -> {
            if (!isFinishing() && !isDestroyed()) {
                progress[0] = MyProgressDialog.show(this, getString(R.string.please_wait));
            }
        };
        main.postDelayed(showProgress, 300);
        new Thread(() -> {
            File copied = file;
            try {
                FileOutputStream out = new FileOutputStream(file);
                InputStream inputStream = getContentResolver().openInputStream(uri);
                IOUtils.copyClose(inputStream, out);
                LOG.d(TAG, "File:", file.getPath());
                copied = libraryBook(file);
            } catch (Exception e) {
                LOG.e(e);
            }
            final File book = copied;
            main.post(() -> {
                main.removeCallbacks(showProgress);
                if (progress[0] != null) {
                    progress[0].dismiss();
                }
                // Left meanwhile, the activity is finished: nothing opens over what came after
                if (!isFinishing() && !isDestroyed()) {
                    open(book);
                }
            });
        }, "@T OpenerCopy").start();
    }

    /** The copy of a book of the Library, though named otherwise: that book is read. */
    private static File libraryBook(File file) {
        File libraryBook = TempBook.findLibraryBook(file);
        if (libraryBook != null) {
            LOG.d(TAG, "In the Library", libraryBook);
            return libraryBook;
        }
        return file;
    }

    private void open(File file) {
        if (file == null || !file.canRead() || !file.isFile()) {
            Toast.makeText(this, R.string.msg_unexpected_error, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }
        LOG.d(TAG, "Open file", file);
        AppOpenAds.open(this, () -> ExtUtils.openFile(this, new FileMeta(file.getPath())));
    }

    /**
     * A path taken from the link counts only when the app can read it. Another Librera's provider
     * puts the whole real path in the link (its roots share one name, so the root "/" wins), and
     * without the storage permission the file is there but cannot be opened: the copy through
     * the link, which the sending app granted, has to be made then.
     */
    private static boolean readable(File file) {
        return file != null && file.isFile() && file.canRead();
    }

    public String getCursorValue(String id) {
        try {
            return Cursors.getValue(this, id);
        } catch (Exception e) {
            LOG.e(e);
            return null;
        }
    }

    @Override
    protected void attachBaseContext(Context context) {
        super.attachBaseContext(MyContextWrapper.wrap(context));
    }


    private String getDataPath() {
        if (getIntent() == null) {
            return "";
        }
        if (getIntent().getData() == null) {
            return "";
        }

        String path = getIntent().getData().getPath();
        if (path == null) {
            return "";
        }

        return path;
    }


    @Override
    public void onRequestPermissionsResult(int requestCode, String permissions[],
                                           int[] grantResults) {
        Android6.onRequestPermissionsResult(this, requestCode, permissions, grantResults);
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (!AppOpenAds.isOver(this)) {
            finish();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (!AppOpenAds.isOver(this)) {
            finish();
        }
    }
}
