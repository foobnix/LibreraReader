package com.foobnix.pdf.info;

import android.annotation.TargetApi;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ContentResolver;
import android.content.Context;
import android.content.UriPermission;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.util.Base64;
import android.view.LayoutInflater;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.View.OnLongClickListener;
import android.view.WindowManager;
import android.webkit.MimeTypeMap;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.CompoundButton.OnCheckedChangeListener;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.os.EnvironmentCompat;
import androidx.core.util.Consumer;
import androidx.fragment.app.FragmentActivity;

import com.bumptech.glide.Glide;
import com.bumptech.glide.request.target.CustomTarget;
import com.bumptech.glide.request.transition.Transition;
import com.foobnix.LibreraApp;
import com.foobnix.android.utils.Apps;
import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.Intents;
import com.foobnix.android.utils.Keyboards;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.ResultResponse2;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.android.utils.Views;
import com.foobnix.dao2.FileMeta;
import com.foobnix.ext.CacheZipUtils;
import com.foobnix.ext.CbzCbrExtractor;
import com.foobnix.ext.Fb2Extractor;
import com.foobnix.librerax.LibreraX;
import com.foobnix.model.AppBookmark;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.pdf.info.widget.ChooserDialogFragment;
import com.foobnix.pdf.info.widget.PrefDialogs;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.pdf.search.activity.HorizontalModeController;
import com.foobnix.pdf.search.activity.HorizontalViewActivity;
import com.foobnix.pdf.search.view.ProgressTask;
import com.foobnix.sys.TempHolder;
import com.foobnix.ui2.AppDB;
import com.foobnix.zipmanager.ZipDialog;

import org.ebookdroid.BookType;
import org.ebookdroid.core.codec.CodecDocument;
import org.ebookdroid.core.codec.CodecPage;
import org.ebookdroid.core.codec.OutlineLink;
import org.ebookdroid.ui.viewer.VerticalViewActivity;
import org.mozilla.universalchardet.UniversalDetector;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileFilter;
import java.io.FileOutputStream;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Scanner;
import java.util.Set;

public class ExtUtils {
    public static final String REFLOW_EPUB = "-reflow.epub";
    public static final String REFLOW_HTML = "-reflow.html";
    public final static List<String> otherExts = Arrays.asList(AppState.OTHER_BOOK_EXT);
    public final static List<String> lirbeExt = Arrays.asList(AppState.LIBRE_EXT);
    public final static List<String> imageExts = Arrays.asList(".png", ".jpg", ".jpeg", ".gif", ".webp");
    public final static List<String> imageMimes = Arrays.asList("image/png", "image/jpg", "image/jpeg", "image/gif");
    public final static List<String> archiveExts = Arrays.asList(AppState.OTHER_ARCH_EXT);
    public final static List<String> browseExts = BookType.getAllSupportedExtensions();
    public final static List<String> AUDIO = Arrays.asList(".mp3", ".mp4", ".wav", ".ogg", ".m4a", ".m4b", ".flac");
    private static final String IMAGE_PNG_BASE64 = "data:image/png;base64,";
    public static final String IMAGE_JPEG_BASE64 = "data:image/jpeg;base64,";
    public static final String IMAGE_BEGIN = "<image-begin>";
    public static final String IMAGE_END = "<image-end>";
    public static Map<String, String> mimeCache = new HashMap<String, String>();
    public static List<String> seachExts = new ArrayList<String>();
    static List<String> video = Arrays.asList(".webm",
                                              ".m3u8",
                                              ".ts",
                                              ".flv",
                                              ".mp4",
                                              ".3gp",
                                              ".mov",
                                              ".avi",
                                              ".wmv",
                                              ".mp4",
                                              ".m4v");
    private static java.text.DateFormat dateFormat;
    private static java.text.DateFormat timeFormat;
    private static Context context;
    private static FileFilter filter = new FileFilter() {
        @Override public boolean accept(final File pathname) {
            for (final String s : browseExts) {
                if (pathname.getName().endsWith(s)) {
                    return true;
                }
            }
            return pathname.isDirectory();
        }
    };

    static {
        browseExts.addAll(otherExts);
        browseExts.addAll(archiveExts);
        browseExts.addAll(imageExts);
        browseExts.addAll(lirbeExt);
        browseExts.add(".json");
        browseExts.addAll(BookCSS.fontExts);
        browseExts.addAll(AUDIO);
        browseExts.add(".docx");

        mimeCache.put(".tpz", "application/x-topaz-ebook");
        mimeCache.put(".azw1", "application/x-topaz-ebook");

        mimeCache.put(".pgn", " application/x-chess-pgn");

        mimeCache.put(".jpeg", "image/jpeg");
        mimeCache.put(".jpg", "image/jpeg");
        mimeCache.put(".png", "image/png");

        mimeCache.put(".json", "text/plain");

        mimeCache.put(".chm", "application/x-chm");
        mimeCache.put(".xps", "application/vnd.ms-xpsdocument");
        mimeCache.put(".lit", "application/x-ms-reader");

        mimeCache.put(".doc", "application/msword");
        mimeCache.put(".docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");

        mimeCache.put(".ppt", "application/vnd.ms-powerpoint");
        mimeCache.put(".pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation");

        mimeCache.put(".odt", "application/vnd.oasis.opendocument.text");
        mimeCache.put(".odp", "application/vnd.oasis.opendocument.presentation");

        mimeCache.put(".gz", "application/x-gzip");
        mimeCache.put(".zip", "application/x-compressed-zip");
        mimeCache.put(".rar", "application/x-rar-compressed");

        mimeCache.put(".cbr", "application/x-cbr");
        mimeCache.put(".cbt", "application/x-cbt");
        mimeCache.put(".cb7", "application/x-cb7");

        mimeCache.put(".mp3", "audio/mpeg");
        mimeCache.put(".mp4", "audio/mp4");
        mimeCache.put(".wav", "audio/vnd.wav");
        mimeCache.put(".ogg", "audio/ogg");
        mimeCache.put(".m4a", "audio/m4a");
        mimeCache.put(".m4b", "audio/m4b");

        mimeCache.put(".m3u8", "application/x-mpegURL");
        mimeCache.put(".ts", "video/MP2T");

        mimeCache.put(".flv", "video/x-flv");
        mimeCache.put(".mp4", "video/mp4");
        mimeCache.put(".m4v", "video/x-m4v");
        mimeCache.put(".3gp", "video/3gpp");
        mimeCache.put(".mov", "video/quicktime");
        mimeCache.put(".avi", "video/x-msvideo");
        mimeCache.put(".wmv", "video/x-ms-wmv");
        mimeCache.put(".mp4", "video/mp4");
        mimeCache.put(".webm", "video/webm");
    }

    public static String getExtByMimeType(String mime) {
        if (TxtUtils.isEmpty(mime)) {
            return mime;
        }
        String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
        if (ext != null) {
            return ext;
        }

        for (String key : mimeCache.keySet()) {
            if (mime.equals(mimeCache.get(key))) {
                return key.replace(".", "");
            }
        }

        return null;
    }

    public static void updateSearchExts() {
        List<String> result = new ArrayList<String>();
        seachExts.clear();

        if (AppState.get().supportPDF) {
            result.add(".pdf");
            result.add(".Pdf");
        }
        if (AppState.get().supportXPS) {
            result.add(".xps");
        }

        if (AppState.get().supportEPUB) {
            result.add(".epub");
            result.add(".ePub");
        }

        if (AppState.get().supportDJVU) {
            result.add(".djvu");
        }
        if (AppState.get().supportDOCX) {
            result.add(".doc");
            if (AppsConfig.isDOCXSupported) {
                result.add(".docx");
            }
        }

        if (AppState.get().supportODT) {
            result.add(".odt");
        }

        if (AppState.get().supportRTF) {
            result.add(".rtf");

            if (!AppState.get().supportZIP) {
                result.add(".rtf.zip");
            }
        }

        if (AppState.get().supportFB2) {
            result.add(".fb2");
            if (!AppState.get().supportZIP) {
                result.add(".fb2.zip");
            }
        }
        if (AppState.get().supportTXT) {
            result.add(".txt");
            result.add(".html");
            result.add(".xhtml");
            result.add(".mhtml");
            result.add(".shtml");
            result.add(".md");
            result.add(".chm");
            if (!AppState.get().supportZIP) {
                result.add(".txt.zip");
            }
        }

        if (AppState.get().supportMOBI) {
            result.add(".mobi");
            result.add(".azw");
            result.add(".azw3");
            result.add(".lit");
        }
        if (AppState.get().supportCBZ) {
            result.add(".cbz");
            if (!AppsConfig.IS_FDROID) {
                result.add(".cbr");
            }
        }
        if (AppState.get().supportZIP) {
            result.add(".zip");
            result.add(".okular");
        }
        if (AppState.get().supportArch) {
            result.addAll(archiveExts);
        }
        if (AppState.get().supportOther) {
            result.addAll(otherExts);
            result.addAll(lirbeExt);
            result.add(".prc");
            result.add(".pdb");
            if (!AppsConfig.isDOCXSupported) {
                result.add(".docx");
            }
        }

        for (String ext : result) {
            seachExts.add(ext);
            seachExts.add(ext.toUpperCase());
        }
    }

    public static void openFile(Activity a, FileMeta meta) {
        withLocalFile(a, meta, file -> openLocalFile(a, file));
    }

    /** Opens a book at its bookmark; a book on added storage from its copy, as openFile does. */
    public static void openBookmark(Activity a, String path, AppBookmark bookmark) {
        withLocalFile(a, new FileMeta(path), file -> {
            if (doifFileExists(a, file)) {
                showDocumentWithoutDialog2(a, Uri.fromFile(file), bookmark.getPercent(), null,
                                           bookmark.text, bookmark.pt);
            }
        });
    }

    private static void withLocalFile(Activity a, FileMeta meta, Consumer<File> onFile) {
        final File file = new File(meta.getPath());

        // A book from the history, known by a path the app may no longer read: through a folder
        // the user handed over it is still there to open.
        final boolean storageBook = ExtUtils.isExteralSD(meta.getPath());
        if (!storageBook && (file.canRead() || Android6.canWrite(a))) {
            onFile.accept(file);
            return;
        }

        // The copy reads the book through the storage provider, which can take seconds (a cloud
        // provider downloads it): off the main thread, or the app hangs (ANR).
        new ProgressTask<File>() {
            @Override public Context getContext() {
                return a;
            }

            @Override protected File doInBackground(Object... params) {
                String safPath = storageBook ? meta.getPath() : getSafUriForPath(a, meta.getPath());
                if (safPath == null) {
                    return file;
                }
                LOG.d("openFile isExteralSD", meta.getPath(), safPath);
                // The reader opens a file, and files everything it learns about the book - where
                // you are in it, what you marked - under the path it opened. So a storage book is
                // read from a copy of its own that keeps the same path every time, rather than
                // from a scratch file that the next book opened would throw away.
                return CacheZipUtils.getSafBookCopy(a, safPath,
                        safPath.equals(meta.getPath()) ? safCacheName(meta) : file.getName());
            }

            @Override protected void onPostExecute(File copy) {
                if (a.isFinishing() || a.isDestroyed()) {
                    return;
                }
                if (copy == null) {
                    Toast.makeText(a, R.string.incorrect_value, Toast.LENGTH_SHORT).show();
                    return;
                }
                onFile.accept(copy);
            }
        }.execute();
    }

    private static void openLocalFile(Activity a, File file) {
        if (ExtUtils.doifFileExists(a, file)) {

            if (ExtUtils.isZip(file)) {

                LOG.d("openFile isExteralSD zip");
                if (CacheZipUtils.isSingleAndSupportEntry(file.getPath()).first) {
                    ExtUtils.showDocumentWithoutDialog2(a, file);
                } else {
                    ZipDialog.show(a, file, null);
                }
            } else if (ExtUtils.isNotSupportedFile(file)) {
                LOG.d("openFile isExteralSD isNotSupportedFile");
                ExtUtils.openWith(a, file);
            } else {
                LOG.d("openFile isExteralSD normal");
                ExtUtils.showDocumentWithoutDialog2(a, file);
            }
        }
    }

    // The names a folder listing shows, matched the way SearchCore matches files on the device.
    public static boolean isBrowseSupported(String name) {
        if (TxtUtils.isEmpty(name)) {
            return false;
        }
        String lowerCase = name.toLowerCase(Locale.US);
        for (String s : browseExts) {
            if (lowerCase.endsWith(s)) {
                return true;
            }
        }
        return false;
    }

    /**
     * What to call the copy a storage book is opened from. The readers pick themselves by the
     * extension, so the copy is named after the document - a book's title is not a file name: it
     * carries no extension, and in the library it is the title read out of the book, which may
     * carry a slash or a colon.
     */
    private static String safCacheName(FileMeta meta) {
        String name = getFileName(Uri.decode(meta.getPath()));
        if (TxtUtils.isNotEmpty(name) && name.contains(".")) {
            return name;
        }
        String title = TxtUtils.isEmpty(meta.getTitle()) ? "book" : meta.getTitle();
        title = title.replaceAll("[\\\\/:*?\"<>|]", "_");
        return TxtUtils.isEmpty(meta.getExt()) ? title : title + "." + meta.getExt();
    }

    public static boolean isExteralSD(String path) {
        if (path == null) {
            return false;
        }
        return path.startsWith("content:/");
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP) public static String getExtSDDisplayName(Context c, String path) {
        String id;
        Uri uri = Uri.parse(path);
        try {
            if (DocumentsContract.isDocumentUri(c, uri)) {
                id = DocumentsContract.getDocumentId(uri);
            } else {
                id = DocumentsContract.getTreeDocumentId(uri);
            }
        } catch (Exception e) {
            LOG.e(e);
            return path;
        }
        return id;
    }

    /**
     * The folder a system picker's tree uri stands for, as a path: {@code primary:Download/Books}
     * is {@code /storage/emulated/0/Download/Books}, {@code 1234-ABCD:Books} is
     * {@code /storage/1234-ABCD/Books}.
     *
     * @return the path when the uri is a folder of the device's own storage that is there as a
     *         directory, otherwise <code>null</code> - a cloud folder has no path
     */
    public static String getSafTreePath(String path) {
        File folder = getSafTreeFolder(path);
        return folder != null && folder.isDirectory() ? folder.getPath() : null;
    }

    /** The folder a tree uri of the device's own storage names, whether it can be read or not. */
    private static File getSafTreeFolder(String path) {
        if (!isExteralSD(path)) {
            return null;
        }
        try {
            Uri uri = Uri.parse(path);
            if (!EXTERNAL_STORAGE_DOCUMENTS.equals(uri.getAuthority())) {
                return null;
            }
            String id = DocumentsContract.getTreeDocumentId(uri);
            int colon = id.indexOf(':');
            if (colon <= 0) {
                return null;
            }
            String volume = id.substring(0, colon);
            String inside = id.substring(colon + 1);
            File root = "primary".equalsIgnoreCase(volume) ? Environment.getExternalStorageDirectory()
                                                           : new File("/storage", volume);
            return inside.isEmpty() ? root : new File(root, inside);
        } catch (Exception e) {
            LOG.e(e);
            return null;
        }
    }

    private static final String EXTERNAL_STORAGE_DOCUMENTS = "com.android.externalstorage.documents";

    /**
     * The file a document of the device's own storage is, when the app may read it by its path:
     * a book kept in the history or the favourites while the app had only the folders handed
     * over, read again once it has the permission - when the folders' grants are gone with a
     * reinstall, the document uri can no longer be read at all.
     *
     * @return the path when that file is there and readable, otherwise null
     */
    /**
     * The file a book entry stands for, whichever way it was kept: a document of the device's
     * own storage by the path it has there, anything else as it is. The history and the
     * favourites can hold one book both ways - kept with the folders handed over, and again with
     * the permission - and this tells the two apart from two books.
     */
    public static String getBookKey(String path) {
        if (!isExteralSD(path)) {
            return path;
        }
        try {
            Uri uri = Uri.parse(path);
            if (!EXTERNAL_STORAGE_DOCUMENTS.equals(uri.getAuthority())) {
                return path;
            }
            String id = path.contains("/document/") ? DocumentsContract.getDocumentId(uri)
                                                    : DocumentsContract.getTreeDocumentId(uri);
            int colon = id.indexOf(':');
            if (colon <= 0) {
                return path;
            }
            String volume = id.substring(0, colon);
            File root = "primary".equalsIgnoreCase(volume) ? Environment.getExternalStorageDirectory()
                                                           : new File("/storage", volume);
            return new File(root, id.substring(colon + 1)).getPath();
        } catch (Exception e) {
            return path;
        }
    }

    public static String getSafDocumentPath(Context c, String path) {
        if (c == null || !isExteralSD(path) || !Android6.canWrite(c)) {
            return null;
        }
        try {
            Uri uri = Uri.parse(path);
            if (!EXTERNAL_STORAGE_DOCUMENTS.equals(uri.getAuthority())) {
                return null;
            }
            String id = DocumentsContract.isDocumentUri(c, uri) ? DocumentsContract.getDocumentId(uri)
                                                               : DocumentsContract.getTreeDocumentId(uri);
            int colon = id.indexOf(':');
            if (colon <= 0) {
                return null;
            }
            String volume = id.substring(0, colon);
            File root = "primary".equalsIgnoreCase(volume) ? Environment.getExternalStorageDirectory()
                                                           : new File("/storage", volume);
            File file = new File(root, id.substring(colon + 1));
            return file.canRead() ? file.getPath() : null;
        } catch (Exception e) {
            LOG.e(e);
            return null;
        }
    }

    /**
     * A book known by its path - from the history kept while the app had the permission, or from
     * another install - reached through a folder handed over in the system's picker instead. The
     * device storage provider names a document by its path, so a file inside a granted folder is
     * that folder's id with the rest of the path after it.
     *
     * @return the document uri, or null when no granted folder holds the path
     */
    public static String getSafUriForPath(Context c, String path) {
        if (c == null || TxtUtils.isEmpty(path) || isExteralSD(path)) {
            return null;
        }
        String external = Environment.getExternalStorageDirectory().getPath();
        String file = path.startsWith("/sdcard/") ? external + path.substring("/sdcard".length()) : path;
        try {
            for (UriPermission p : c.getContentResolver().getPersistedUriPermissions()) {
                if (!p.isReadPermission()) {
                    continue;
                }
                Uri tree = p.getUri();
                File folder = getSafTreeFolder(tree.toString());
                if (folder == null || !file.startsWith(folder.getPath() + "/")) {
                    continue;
                }
                String treeId = DocumentsContract.getTreeDocumentId(tree);
                String rest = file.substring(folder.getPath().length() + 1);
                String id = treeId.endsWith(":") ? treeId + rest : treeId + "/" + rest;
                return DocumentsContract.buildDocumentUriUsingTree(tree, id).toString();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return null;
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP) public static Uri getChildUri(Context c, Uri uri) {
        if (DocumentsContract.isDocumentUri(c, uri)) {
            return DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getDocumentId(uri));
        } else {
            return DocumentsContract.buildChildDocumentsUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri));
        }
    }

    public static boolean isMediaContent(String path) {
        if (TxtUtils.isEmpty(path)) {
            return false;
        }
        path = path.trim().toLowerCase(Locale.US);

        for (String ext : AUDIO) {
            if (path.endsWith(ext)) {
                return true;
            }
        }
        for (String ext : video) {
            if (path.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isAudioContent(String path) {
        if (TxtUtils.isEmpty(path)) {
            return false;
        }
        path = path.trim().toLowerCase(Locale.US);

        for (String ext : AUDIO) {
            if (path.endsWith(ext)) {
                return true;
            }
        }

        return false;
    }

    public static String upperCaseFirst(String text) {
        if (text.length() >= 1) {
            text = text.trim();
            text = text.substring(0, 1).toUpperCase() + text.substring(1);
        }
        return text;
    }

    public static boolean isNotSupportedFile(File file) {
        return !BookType.isSupportedExtByPath(file.getPath());
    }

    public static boolean isImageOrEpub(File file) {
        return ExtUtils.isImageFile(file) || ExtUtils.isFileArchive(file) || BookType.EPUB.is(file.getPath());
    }

    public static boolean isOtherBookFormat(File file) {
        return ExtUtils.isContainExt(file, AppState.OTHER_BOOK_EXT) || ExtUtils.isContainExt(file, AppState.LIBRE_EXT);
    }

    public static boolean isNoTextLayerForamt(String name) {
        return BookType.CBR.is(name) || BookType.CBZ.is(name) || BookType.TIFF.is(name);
    }

    public static String getMimeTypeByUri(Uri uri) {
        String mimeType = null;

        try {
            if (uri.getScheme().equals(ContentResolver.SCHEME_CONTENT) && context != null) {
                ContentResolver cr = context.getContentResolver();
                mimeType = cr.getType(uri);
            }
            if (mimeType == null) {
                String fileExtension = MimeTypeMap.getFileExtensionFromUrl(uri.getPath());
                mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(fileExtension);
            }
        } catch (Exception e) {
            LOG.e(e);
        }

        return mimeType;
    }

    public static boolean isImageFile(File file) {
        if (file != null && file.isFile()) {
            return isImagePath(file.getName());
        }
        return false;
    }

    public static boolean isImagePath(String path) {
        if (path == null) {
            return false;
        }
        String name = path.toLowerCase(Locale.US);
        for (String ext : imageExts) {
            if (name.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isImageMime(String mime) {
        if (mime == null) {
            return false;
        }
        mime = mime.toLowerCase(Locale.US);
        for (String ext : imageMimes) {
            if (ext.equals(mime)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isLibreFile(File file) {
        if (file != null && file.isFile()) {
            String name = file.getName().toLowerCase(Locale.US);
            for (String ext : lirbeExt) {
                if (name.endsWith(ext)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean isContainExt(File file, String[] list) {
        if (file != null && file.isFile()) {
            String name = file.getName().toLowerCase(Locale.US);
            for (String ext : list) {
                if (name.endsWith(ext)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean isLibreFile(String name) {
        if (TxtUtils.isEmpty(name)) {
            return false;
        }
        name = name.toLowerCase(Locale.US);
        for (String ext : lirbeExt) {
            if (name.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isOtherFile(File file) {
        if (file != null && file.isFile()) {
            String name = file.getName().toLowerCase(Locale.US);
            for (String ext : otherExts) {
                if (name.endsWith(ext)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean isFileArchive(String name) {
        if (name == null) {
            return false;
        }
        name = name.toLowerCase(Locale.US);
        for (String ext : archiveExts) {
            if (name.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isFileArchive(File file) {
        if (file != null && file.isFile()) {
            String name = file.getName().toLowerCase(Locale.US);
            for (String ext : archiveExts) {
                if (name.endsWith(ext)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static boolean isFontFile(String name) {
        name = name.toLowerCase(Locale.US);
        for (String ext : BookCSS.fontExts) {
            if (name.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    public static void init(Context c) {
        context = c;

        dateFormat = DateFormat.getDateFormat(c);
        timeFormat = DateFormat.getTimeFormat(c);
        updateSearchExts();
    }

    public static String getFileExtension(File file) {
        return getFileExtension(file.getName());
    }

    public static String getFileExtension(String name) {
        LOG.d("getFileExtension 1", name);
        if (name == null) {
            return "";
        }
        if (name.endsWith("fb2.zip")) {
            return "fb2";
        }

        if (name.contains("/")) {
            name = name.substring(name.lastIndexOf("/") + 1);
        }
        if (!name.contains(".")) {
            return "";
        }

        try {
            return name.substring(name.lastIndexOf(".") + 1);
        } catch (Exception e) {
            return "";
        }
    }

    public static String getFileNameWithoutExt(String name) {
        if (!name.contains(".")) {
            return name;
        }
        return name.substring(0, name.lastIndexOf("."));
    }

    public static boolean isEqualFileNames(String name1, String name2) {
        return getFileName(name1).equals(getFileName(name2));
    }

    public static String getFileName(String name) {
        if (TxtUtils.isEmpty(name)) {
            return "";
        }
        // A document uri carries its path encoded in one segment ("primary%3ADownload%2Fa.epub"):
        // its name is the last part of that path, the same name the book has as a file - which is
        // what the reading progress and the history are filed under.
        if (isExteralSD(name)) {
            name = Uri.decode(name);
        }
        if (!name.contains("/")) {
            return name;
        }
        try {
            return name.substring(name.lastIndexOf("/") + 1);
        } catch (Exception e) {
            return name;
        }
    }

    public static FileFilter getFileFilter() {
        return filter;
    }

    public static boolean doifFileExists(Context c, File file) {
        if (Clouds.isCloud(file.getPath())) {
            return true;
        }

        if (file != null && file.isFile()) {
            return true;
        }
        if (c != null) {
            Toast.makeText(c, c.getString(R.string.file_not_found) + " " + file.getPath(), Toast.LENGTH_LONG).show();
        }
        return false;
    }

    public static boolean doifFileExists(Context c, String path) {
        if (Clouds.isCloud(path)) {
            return true;
        }
        return doifFileExists(c, new File(path));
    }

    public static boolean isTextFomat(Intent intent) {
        if (intent == null || intent.getData() == null || intent.getData().getPath() == null) {
            LOG.d("isTextFomat", "intent or data or path is null");
            return false;
        }
        return isTextFomat(intent.getData().getPath());
    }

    public static synchronized boolean isTextFomat(String path) {
        if (path == null) {
            return false;
        }
        return BookType.getByUri(path).isTextFormat();
    }

    public static synchronized boolean hasTitle(String path) {
        if (path == null) {
            return false;
        }
        return BookType.getByUri(path).hasTitle();
    }

    public static synchronized boolean isZip(File path) {
        return isZip(path.getPath());
    }

    public static synchronized boolean isZip(String path) {
        if (path == null) {
            return false;
        }
        boolean isExt = BookType.ZIP.is(path.toLowerCase()) || BookType.OKULAR.is(path.toLowerCase());
        return isExt && CbzCbrExtractor.isZip(path);
    }

    public static synchronized boolean isNoMetaFomat(String path) {
        if (path == null) {
            return false;
        }
        return BookType.TXT.is(path) || BookType.RTF.is(path) || BookType.HTML.is(path) || BookType.MHT.is(path) ||
               BookType.PDF.is(path) || BookType.DJVU.is(path) || BookType.CBZ.is(path);
    }

    public static String getDateTimeFormat(File file) {
        try {
            return dateFormat.format(file.lastModified()) + " " + timeFormat.format(file.lastModified());
        } catch (Exception e) {
            LOG.e(e);
            return "" + file.lastModified();
        }
    }

    public static String getDateFormat(File file) {
        try {
            return dateFormat.format(file.lastModified());
        } catch (Exception e) {
            LOG.e(e);
            return "" + file.lastModified();
        }
    }

    public static String getDateFormat(long datetime) {
        return dateFormat.format(datetime);
    }

    public static String readableFileSize(long size) {
        if (true) {
            return Formatter.formatFileSize(LibreraApp.context, size).replace(" ", "");
        }
        if (size <= 0) {
            return "0";
        }
        final String[] units = new String[]{"B", "KB", "MB", "GB", "TB"};
        int digitGroups = (int) (Math.log10(size) / Math.log10(1024));
        return new DecimalFormat("#,##0").format(size / Math.pow(1024, digitGroups)) + "" + units[digitGroups];
    }

    public static boolean isNotValidFile(final File file) {
        return !isValidFile(file);
    }

    public static boolean isValidFile(final File file) {
        if (file == null) {
            return false;
        }
        if (Clouds.isCloud(file.getPath())) {
            return true;
        }
        return file != null && file.isFile();
    }

    public static boolean isValidFile(final String path) {
        return path != null && isValidFile(new File(path));
    }

    public static boolean isValidFile(final Uri uri) {
        LOG.d("getScheme()", uri);
        return uri != null && ("content".equals(uri.getScheme()) || isValidFile(uri.getPath()));
    }

    public static boolean showDocumentWithoutDialog2(final Context c, final File file) {
        if (c == null) {
            return false;
        }

        if (AppState.get().isPrefFormatMode) {

            String ext = getFileExtension(file.getName().toLowerCase());

            if (AppState.get().prefScrollMode.contains(ext)) {
                AppSP.get().readingMode = AppState.READING_MODE_SCROLL;
                showDocumentWithoutDialog(c, file, null);
                return true;
            } else if (AppState.get().prefBookMode.contains(ext)) {
                AppSP.get().readingMode = AppState.READING_MODE_BOOK;
                showDocumentWithoutDialog(c, file, null);
                return true;
            } else if (AppState.get().prefMusicianMode.contains(ext)) {
                AppSP.get().readingMode = AppState.READING_MODE_MUSICIAN;
                showDocumentWithoutDialog(c, file, null);
                return true;
            }
        }
        if (AppState.get().isRememberMode) {
            showDocumentWithoutDialog(c, file, null);
            return true;
        }

        View view = LayoutInflater.from(c).inflate(R.layout.choose_mode_dialog, null, false);

        final TextView vertical = (TextView) view.findViewById(R.id.vertical);
        final TextView horizontal = (TextView) view.findViewById(R.id.horizontal);
        final TextView music = (TextView) view.findViewById(R.id.music);
        final TextView librerax = (TextView) view.findViewById(R.id.librerax);
        librerax.setText("③ " + c.getString(R.string.librerax));

        final EditText verticalEdit = (EditText) view.findViewById(R.id.verticalEdit);
        final EditText horizontalEdit = (EditText) view.findViewById(R.id.horizontalEdit);
        final EditText musicEdit = (EditText) view.findViewById(R.id.musicEdit);

        verticalEdit.setText(AppState.get().nameVerticalMode);
        horizontalEdit.setText(AppState.get().nameHorizontalMode);
        musicEdit.setText(AppState.get().nameMusicianMode);

        vertical.setText("① "+ AppState.get().nameVerticalMode);
        horizontal.setText("② "+AppState.get().nameHorizontalMode);
        music.setText("Ⓜ "+AppState.get().nameMusicianMode);

        Views.gone(verticalEdit, horizontalEdit, musicEdit);

        final TextView editNames = (TextView) view.findViewById(R.id.editNames);
        TxtUtils.underlineTextView(editNames);

        editNames.setOnLongClickListener(new OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                AppState.get().nameVerticalMode =c.getString(R.string.mode_vertical);
                AppState.get().nameHorizontalMode = c.getString(R.string.mode_horizontally);
                AppState.get().nameMusicianMode = c.getString(R.string.mode_musician);

                verticalEdit.setText(AppState.get().nameVerticalMode);
                horizontalEdit.setText(AppState.get().nameHorizontalMode);
                musicEdit.setText(AppState.get().nameMusicianMode);

                vertical.setText(AppState.get().nameVerticalMode);
                horizontal.setText(AppState.get().nameHorizontalMode);
                music.setText(AppState.get().nameMusicianMode);

                AppProfile.save(c);

                return true;
            }
        });

        editNames.setOnClickListener(new View.OnClickListener() {
            boolean isEdit = true;

            @Override public void onClick(View v) {

                String vText = verticalEdit.getText().toString().trim();
                String hText = horizontalEdit.getText().toString().trim();
                String mText = musicEdit.getText().toString().trim();

                if (TxtUtils.isEmpty(vText)) {
                    verticalEdit.setSelected(true);
                    Toast.makeText(c, R.string.incorrect_value, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (TxtUtils.isEmpty(hText)) {
                    horizontalEdit.setSelected(true);
                    Toast.makeText(c, R.string.incorrect_value, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (TxtUtils.isEmpty(mText)) {
                    musicEdit.setSelected(true);
                    Toast.makeText(c, R.string.incorrect_value, Toast.LENGTH_SHORT).show();
                    return;
                }

                if (isEdit) { // edit
                    editNames.setText(R.string.save);
                    Views.visible(verticalEdit, horizontalEdit, musicEdit);
                    Views.gone(vertical, horizontal, music);

                    AppProfile.save(c);
                } else { // text view
                    editNames.setText(R.string.edit);
                    Views.visible(vertical, horizontal, music);
                    Views.gone(verticalEdit, horizontalEdit, musicEdit);
                }

                AppState.get().nameVerticalMode = vText;
                AppState.get().nameHorizontalMode = hText;
                AppState.get().nameMusicianMode = mText;

                Keyboards.close(v);

                verticalEdit.setText(AppState.get().nameVerticalMode);
                horizontalEdit.setText(AppState.get().nameHorizontalMode);
                musicEdit.setText(AppState.get().nameMusicianMode);

                vertical.setText(AppState.get().nameVerticalMode);
                horizontal.setText(AppState.get().nameHorizontalMode);
                music.setText(AppState.get().nameMusicianMode);

                TxtUtils.underlineTextView(editNames);
                isEdit = !isEdit;
            }
        });

        AlertDialog.Builder builder = new AlertDialog.Builder(c);
        builder.setTitle(R.string.select_the_reading_mode);

        if (AppState.get().appTheme == AppState.THEME_INK) {
            TxtUtils.setInkTextView(view);
        }

        builder.setView(view);
        builder.setCancelable(true);
        final AlertDialog dialog = builder.show();

        vertical.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                AppSP.get().readingMode = AppState.READING_MODE_SCROLL;
                showDocumentWithoutDialog(c, file, null);
            }
        });
        horizontal.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                AppSP.get().readingMode = AppState.READING_MODE_BOOK;
                showDocumentWithoutDialog(c, file, null);
            }
        });

        music.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                AppSP.get().readingMode = AppState.READING_MODE_MUSICIAN;
                showDocumentWithoutDialog(c, file, null);
            }
        });

        librerax.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                dialog.dismiss();
                // For this one opening: LibreraX is never the mode books open in
                AppState.get().isRememberMode = false;
                LibreraX.open(c, Uri.fromFile(file), 0f, null);
            }
        });

        if (Dips.isEInk()) {
            view.findViewById(R.id.music).setVisibility(View.GONE);
        }
        CheckBox checkBox = (CheckBox) view.findViewById(R.id.checkBoxRemember);
        checkBox.setOnCheckedChangeListener(new OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                AppState.get().isRememberMode = isChecked;
            }
        });

        IMG.pauseRequests(c);
        dialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override public void onDismiss(DialogInterface dialog) {
                IMG.resumeRequests(c);
            }
        });

        return true;
    }

    public static void showDocumentWithoutDialog(final Context c, final File file, String playlist) {
        showDocumentWithoutDialog2(c, Uri.fromFile(file), 0.0f, playlist);
    }

    public static void showDocumentWithoutDialog2(final Context c,
                                                  final Uri uri,
                                                  final float percent,
                                                  final String playList) {
        showDocumentWithoutDialog2(c, uri, percent, playList, null, null);
    }

    // bookmarkText and bookmarkPageText find the page near the percent, see DocumentController.getBookmarkPage
    public static void showDocumentWithoutDialog2(final Context c, final Uri uri, final float percent, final String playList,
                                                  final String bookmarkText, final String bookmarkPageText) {
        Views.handler.post(new Runnable() {
            @Override public void run() {
                showDocumentInner(c, uri, percent, playList, bookmarkText, bookmarkPageText);
            }
        });
    }

    public static void showDocumentInner(final Context c, final Uri uri, final float percent, String playlist) {
        showDocumentInner(c, uri, percent, playlist, null, null);
    }

    public static void showDocumentInner(final Context c, final Uri uri, final float percent, String playlist,
                                         String bookmarkText, String bookmarkPageText) {
        if (!isValidFile(uri)) {
            Toast.makeText(c, R.string.file_not_found, Toast.LENGTH_LONG).show();
            return;
        }
        LOG.d("showDocumentWithoutDialog2", uri.getPath(), percent, playlist);

        if (AppSP.get().readingMode == AppState.READING_MODE_BOOK) {
            openHorizontalView(c, uri, percent, playlist, bookmarkText, bookmarkPageText);
            return;
        }

        final Intent intent = new Intent(c, VerticalViewActivity.class);
        DocumentController.markReopened(intent);
        try {
            intent.putExtra(PasswordDialog.EXTRA_APP_PASSWORD,
                            ((Activity) c).getIntent().getStringExtra(PasswordDialog.EXTRA_APP_PASSWORD));
            intent.putExtra(DocumentController.EXTRA_PASSWORD,
                            ((Activity) c).getIntent().getStringExtra(DocumentController.EXTRA_PASSWORD));

            if (percent > 0f) {
                Intents.putFloat(intent, DocumentController.EXTRA_PERCENT, percent);
                intent.putExtra(DocumentController.EXTRA_BOOKMARK_TEXT, bookmarkText);
                intent.putExtra(DocumentController.EXTRA_BOOKMARK_PAGE_TEXT, bookmarkPageText);
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        intent.setData(checkPlaylisturi(uri, intent, playlist));

        c.startActivity(intent);
    }

    /**
     * The two ways of reading are a pair, and the name of the one in use is the switch
     * between them: a tap changes to the other and reopens the book where it was left.
     * Musician's mode is a third thing rather than the other half of the pair, so it falls
     * back to the paged one.
     */
    public static void switchReadingMode(final Activity a, final DocumentController dc) {
        switchReadingMode(a, dc, AppSP.get().readingMode == AppState.READING_MODE_BOOK
                ? AppState.READING_MODE_SCROLL : AppState.READING_MODE_BOOK);
    }

    /**
     * The open book again in another mode, at the same place: vertical, paged or musician's, or
     * in LibreraX, which it is opened in this once and which never becomes the mode.
     */
    public static void switchReadingMode(final Activity a, final DocumentController dc, final int mode) {
        if (dc == null || dc.getCurrentBook() == null) {
            return;
        }
        final File file = dc.getCurrentBook();
        final String playlist = a.getIntent().getStringExtra(DocumentController.EXTRA_PLAYLIST);
        final float percent = dc.getPercentage();
        dc.closeWithAnnotationsSaved(new Runnable() {

            @Override public void run() {
                if (mode == AppState.READING_MODE_LIBRERAX) {
                    LibreraX.open(a, Uri.fromFile(file), percent, null);
                    return;
                }
                AppSP.get().readingMode = mode;
                // The same book in the other mode keeps its place, also with "open on page 1"
                DocumentController.reopenNext();
                showDocumentWithoutDialog(a, file, playlist);
            }
        });
    }

    public static Uri checkPlaylisturi(Uri uri, Intent intent, String playlist) {
        if (TxtUtils.isNotEmpty(playlist)) {
            intent.putExtra(DocumentController.EXTRA_PLAYLIST, playlist);
        }

        if (uri.getPath().endsWith(Playlists.L_PLAYLIST)) {
            intent.putExtra(DocumentController.EXTRA_PLAYLIST, uri.getPath());
            LOG.d("Open-uri1", uri.getPath());
            Uri parse = Uri.fromFile(new File(Playlists.getFirstItem(uri.getPath())));
            LOG.d("Open-uri2", parse);
            return parse;
        }
        return uri;
    }

    private static void openHorizontalView(final Context c, final Uri uri, final float percent, String playlist,
                                           String bookmarkText, String bookmarkPageText) {
        if (uri == null) {
            Toast.makeText(c, R.string.file_not_found, Toast.LENGTH_LONG).show();
            return;
        }
        if (!isValidFile(uri)) {
            Toast.makeText(c, R.string.file_not_found, Toast.LENGTH_LONG).show();
            return;
        }

        final Intent intent = new Intent(c, HorizontalViewActivity.class);
        intent.setData(checkPlaylisturi(uri, intent, playlist));
        DocumentController.markReopened(intent);

        try {
            intent.putExtra(PasswordDialog.EXTRA_APP_PASSWORD,
                            ((Activity) c).getIntent().getStringExtra(PasswordDialog.EXTRA_APP_PASSWORD));
            intent.putExtra(DocumentController.EXTRA_PASSWORD,
                            ((Activity) c).getIntent().getStringExtra(DocumentController.EXTRA_PASSWORD));
        } catch (Exception e) {
            LOG.e(e);
        }

        if (percent > 0f) {
            Intents.putFloat(intent, DocumentController.EXTRA_PERCENT, percent);
            intent.putExtra(DocumentController.EXTRA_BOOKMARK_TEXT, bookmarkText);
            intent.putExtra(DocumentController.EXTRA_BOOKMARK_PAGE_TEXT, bookmarkPageText);
        }
        c.startActivity(intent);

        // FileMetaDB.get().addRecent(file.getPath());

        return;
    }

    public static Intent createOpenFileIntent(Context context, File file) {
        String extension = extensionFromName(file.getName());
        String mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension);
        if (mimeType == null) {
            mimeType = getMimeType(file);
        }
        Intent openIntent = new Intent();
        openIntent.setAction(android.content.Intent.ACTION_VIEW);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        openIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        openIntent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        openIntent.setDataAndType(getUriProvider(context, file), mimeType);
        return openIntent;
    }

    public static String extensionFromName(String fileName) {
        int dotPosition = fileName.lastIndexOf('.');

        // If extension not present or empty
        if (dotPosition == -1 || dotPosition == fileName.length() - 1) {
            return "";
        } else {
            return fileName.substring(dotPosition + 1).toLowerCase(Locale.getDefault());
        }
    }

    public static void openWith(final Context a, final File file) {
        try {
            a.startActivity(createOpenFileIntent(a, file));
        } catch (Exception e) {
            LOG.e(e);
            Toast.makeText(a, e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /**
     * A name from outside - a shared file's, a server's, an OPDS feed's - as a plain file name in
     * the folder it is saved to: without folders in it, so it cannot reach out of that folder.
     */
    public static String safeFileName(String name, String fallback) {
        if (name != null) {
            name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
            name = TxtUtils.fixFileName(name).trim();
        }
        if (TxtUtils.isEmpty(name) || ".".equals(name) || "..".equals(name)) {
            return fallback;
        }
        return name;
    }

    /**
     * Whether a file is in the app's own private storage, which is never handed to another app.
     * The provider covers the whole file system, for books on any card, so the check is here: a
     * path another app passed in - OpenerActivity opens "file://" paths with "open with" - would
     * otherwise come back to it as a readable and writable content URI.
     */
    public static boolean isAppPrivateFile(Context a, File file) {
        try {
            final String path = file.getCanonicalPath() + "/";
            final String cache = a.getCacheDir().getCanonicalPath() + "/";
            if (path.startsWith(cache)) {
                return false;
            }
            if (path.startsWith(new File(a.getApplicationInfo().dataDir).getCanonicalPath() + "/")) {
                return true;
            }
            // The storage kept apart for before the device is unlocked
            return Build.VERSION.SDK_INT >= 24 && a.getApplicationInfo().deviceProtectedDataDir != null
                    && path.startsWith(new File(a.getApplicationInfo().deviceProtectedDataDir).getCanonicalPath() + "/");
        } catch (IOException e) {
            return true;
        }
    }

    /**
     * Whether a file is anywhere in the app's internal data, its cache included: isAppPrivateFile
     * lets the cache through, for the copies the app shares itself. This one is for paths that
     * come from outside: from another app, or from the profile on shared storage.
     */
    public static boolean isInAppDataDir(Context a, File file) {
        try {
            return isAppPrivateFile(a, file)
                    || (file.getCanonicalPath() + "/").startsWith(a.getCacheDir().getCanonicalPath() + "/");
        } catch (IOException e) {
            return true;
        }
    }

    public static Uri getUriProvider(Context a, File file) {
        if (isAppPrivateFile(a, file)) {
            throw new IllegalArgumentException("Private file is not shared: " + file);
        }
        Uri uriForFile = null;
        // if (Apps.getTargetSdkVersion(a) >= 24) {
        // if (Apps.getTargetSdkVersion(a) >= 24) {
        if (Build.VERSION.SDK_INT >= 24) {
            uriForFile = FileProvider.getUriForFile(a, Apps.getPackageName(a) + ".provider", file);
        } else {
            uriForFile = Uri.fromFile(file);
        }
        LOG.d("getUriProvider", uriForFile);
        return uriForFile;
    }

    public static void sendFileTo(final Activity a, final File file) {
        if (!isValidFile(file)) {
            Toast.makeText(a, R.string.file_not_found, Toast.LENGTH_LONG).show();
            return;
        }
        try {
            final Intent intent = new Intent(Intent.ACTION_SEND);

            intent.putExtra(Intent.EXTRA_EMAIL, new String[]{""});
            intent.setType(getMimeType(file));
            intent.putExtra(Intent.EXTRA_STREAM, getUriProvider(a, file));
            intent.putExtra(Intent.EXTRA_SUBJECT, "");
            intent.putExtra(Intent.EXTRA_TEXT, "");

            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            a.startActivity(Intent.createChooser(intent, a.getString(R.string.send_file_to)));
        } catch (Exception e) {
            LOG.e(e);
            Toast.makeText(a, "" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    public static String getMimeType(File file) {
        String name = file.getName();
        return getMimeType(name);
    }

    public static String getMimeType(String name) {
        String mime = "";
        try {
            name = name.toLowerCase(Locale.US);
            String ext = getFileExtension(name);

            String mimeType = mimeCache.get("." + ext);
            if (mimeType != null) {
                mime = mimeType;
            } else {
                BookType codecType = BookType.getByUri(name);
                mime = codecType.getFirstMimeTime();
            }
        } catch (Exception e) {
            mime = "application/" + ExtUtils.getFileExtension(name);
        }
        LOG.d("getMimeType", mime);
        return mime;
    }

    public static void sharePage(final DocumentController dc, int page) {
        sharePage(dc.getActivity(), dc.getCurrentBook(), page, dc.getPageUrl(page).toString());
    }

    private static void sharePage(final Activity a, final File file, int page, String pageUrl) {

        // The snapshot shared last time. The path is read back from the settings on shared
        // storage, so only a file in the snapshots' own folder is taken for it.
        if (AppState.get().fileToDelete != null) {
            final File old = new File(AppState.get().fileToDelete);
            if (CacheZipUtils.ATTACHMENTS_CACHE_DIR != null
                    && CacheZipUtils.ATTACHMENTS_CACHE_DIR.equals(old.getParentFile())) {
                old.delete();
            }
        }

        if (TxtUtils.isEmpty(pageUrl)) {
            pageUrl = IMG.toUrl(file.getPath(), page, (int) (Dips.screenWidth() * 1.5),true);
        }
        // Bitmap imageBitmap = ImageLoader.getInstance().loadImageSync(pageUrl, IMG.ExportOptions);

        Glide.with(LibreraApp.context).asBitmap().load(pageUrl).into(new CustomTarget<Bitmap>() {
            @Override
            public void onResourceReady(@NonNull Bitmap imageBitmap, @Nullable Transition<? super Bitmap> transition) {
                try {

                    String title = file.getName() + "." + (page + 1) + ".jpg";

                    File oFile = new File(CacheZipUtils.ATTACHMENTS_CACHE_DIR, title);
                    oFile.getParentFile().mkdirs();
                    String pathofBmp = oFile.getPath();

                    FileOutputStream out = new FileOutputStream(oFile);
                    imageBitmap.compress(Bitmap.CompressFormat.JPEG, 100, out);
                    out.close();

                    AppState.get().fileToDelete = pathofBmp;
                    AppProfile.save(a);

                    Intent shareIntent = new Intent();
                    shareIntent.setAction(Intent.ACTION_SEND);
                    shareIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    shareIntent.putExtra(Intent.EXTRA_STREAM, getUriProvider(a, oFile));
                    shareIntent.setType("image/jpeg");
                    a.startActivity(Intent.createChooser(shareIntent, a.getString(R.string.send_snapshot_of_the_page)));
                } catch (Exception e) {
                    Toast.makeText(a, R.string.msg_unexpected_error, Toast.LENGTH_LONG).show();
                    LOG.e(e);
                }
            }

            @Override public void onLoadCleared(@Nullable Drawable placeholder) {

            }
        });
    }

    public static void sendBookmarksTo(final Activity a, final File file) {
        if (!isValidFile(file)) {
            Toast.makeText(a, R.string.file_not_found, Toast.LENGTH_LONG).show();
            return;
        }

        final List<AppBookmark> bookmarksByBook = BookmarksData.get().getBookmarksByBook(file);

        final Intent intent = new Intent(Intent.ACTION_SEND);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.setType("text/plain");

        if (bookmarksByBook != null && !bookmarksByBook.isEmpty()) {
            final StringBuilder result = new StringBuilder();
            //result.append(a.getString(R.string.bookmarks) + "\n\n");
            result.append(file.getName() + "\n\n");
            int number = 1;
            for (final AppBookmark book : bookmarksByBook) {
                result.append(String.format("%s. %s\n", number++, book.getText().trim()));
            }
            intent.putExtra(Intent.EXTRA_TEXT, result.toString());
        }

        a.startActivity(Intent.createChooser(intent, a.getString(R.string.export_bookmarks)));
    }

    public static void sendAllBookmarksTo(final Activity a) {

        final List<AppBookmark> all = BookmarksData.get().getAll(a);
        Set<String> files = new HashSet<>();
        for (AppBookmark appBookmark : all) {
            files.add(appBookmark.getPath());
        }

        final StringBuilder result = new StringBuilder();
        for (String path : files) {
            //result.append(a.getString(R.string.bookmarks) + "\n\n");
            result.append("\n\n" + getFileName(path) + "\n\n");
            int number = 1;
            List<AppBookmark> bookmarksByBook = BookmarksData.get().getBookmarksByBook(path);
            for (final AppBookmark book : bookmarksByBook) {
                result.append(String.format("%s. %s\n", number++, book.getText().trim()));
            }
        }

        final Intent intent = new Intent(Intent.ACTION_SEND);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, result.toString());
        a.startActivity(Intent.createChooser(intent, a.getString(R.string.export_bookmarks)));
    }

    public static void exportAllBookmarksToFile(final FragmentActivity a) {
        String sampleName = "Bookmarks-All-" + ExportSettingsManager.getSampleJsonConfigName(a, ".TXT.txt");

        ChooserDialogFragment.createFile(a, sampleName).setOnSelectListener(new ResultResponse2<String, Dialog>() {
            @Override public boolean onResultRecive(String nPath, Dialog dialog) {
                File toFile = new File(nPath);
                LOG.d("exportAllBookmarksToFile 1", toFile);
                if (toFile == null || toFile.getName().trim().length() == 0) {
                    Toast.makeText(a, "Invalid File name", Toast.LENGTH_LONG).show();
                    return false;
                }
                try {
                    LOG.d("exportAllBookmarksToFile 2", toFile);
                    FileWriter writer = new FileWriter(toFile);
                    writer.write(getAllExportString(a, BookmarksData.get()));
                    writer.flush();
                    writer.close();
                    Toast.makeText(a, R.string.success, Toast.LENGTH_LONG).show();
                } catch (Exception e) {
                    LOG.e(e);
                    Toast.makeText(a, e.getLocalizedMessage(), Toast.LENGTH_LONG).show();
                }
                dialog.dismiss();
                return false;
            }
        });
    }

    public static void importAllBookmarksFromJson(final FragmentActivity a, final Runnable onSuccess) {
        if (PrefDialogs.isBookSeriviceIsRunning(a)) {
            return;
        }

        String sampleName = "Bookmarks-All-" + ExportSettingsManager.getSampleJsonConfigName(a, ".JSON.txt");
        ChooserDialogFragment.chooseFile(a, sampleName).setOnSelectListener(new ResultResponse2<String, Dialog>() {
            @Override public boolean onResultRecive(String nPath, Dialog dialog) {
                File toFile = new File(nPath);
                LOG.d("importAllBookmarksFromJson", toFile);
                if (toFile == null || !toFile.isFile() || toFile.getName().trim().length() == 0) {
                    Toast.makeText(a, "Invalid File name " + toFile.getName(), Toast.LENGTH_LONG).show();
                    return false;
                }
                try {
                    String json = new Scanner(toFile).useDelimiter("\\A").next();

//                    LinkedJSONObject jsonObject = new LinkedJSONObject(json);
//                    if (jsonObject.has(ExportSettingsManager.PREFIX_BOOKMARKS_PREFERENCES)) {
//                        jsonObject = jsonObject.getJSONObject(ExportSettingsManager.PREFIX_BOOKMARKS_PREFERENCES);
//                    }

                    // ExportSettingsManager.importFromJSon(jsonObject, BookmarksData.get().getBookmarkPreferences());
                    Toast.makeText(a, R.string.success, Toast.LENGTH_LONG).show();
                    onSuccess.run();
                } catch (Exception e) {
                    LOG.e(e);
                    Toast.makeText(a, e.getLocalizedMessage(), Toast.LENGTH_LONG).show();
                }
                dialog.dismiss();
                return false;
            }
        });
    }

    public static void exportAllBookmarksToJson(final FragmentActivity a, final File book) {
        if (PrefDialogs.isBookSeriviceIsRunning(a)) {
            return;
        }

        String sampleName = "Bookmarks-All-" + ExportSettingsManager.getSampleJsonConfigName(a, ".JSON.txt");
        if (book != null) {
            sampleName = book.getName() + "-" + ExportSettingsManager.getSampleJsonConfigName(a, ".JSON.txt");
        }
        sampleName = TxtUtils.fixFileName(sampleName);

        ChooserDialogFragment.chooseFile(a, sampleName).setOnSelectListener(new ResultResponse2<String, Dialog>() {
            @Override public boolean onResultRecive(String nPath, Dialog dialog) {
                File toFile = new File(nPath);
                if (toFile == null || toFile.getName().trim().length() == 0) {
                    Toast.makeText(a, "Invalid File name", Toast.LENGTH_LONG).show();
                    return false;
                }

//                try {
//                    LinkedJSONObject result = ExportSettingsManager.exportToJSon("bookmarks", BookmarksData.get().getBookmarkPreferences(), BookmarksData.RECENT_, book != null ? AppBookmark.fixText(book.getPath()) : null);
//                    FileWriter writer = new FileWriter(toFile);
//                    writer.write(result.toString(2));
//                    writer.flush();
//                    writer.close();
//                    Toast.makeText(a, R.string.success, Toast.LENGTH_LONG).show();
//                } catch (Exception e) {
//                    LOG.e(e);
//                    Toast.makeText(a, e.getLocalizedMessage(), Toast.LENGTH_LONG).show();
//                }
                dialog.dismiss();
                return false;
            }
        });
    }

    public static String getAllExportString(final Activity a, BookmarksData viewerPreferences) {
        final StringBuilder out = new StringBuilder();
        Map<String, List<AppBookmark>> bookmarks = viewerPreferences.getBookmarksMap();

        out.append(a.getString(R.string.bookmarks) + "\n");
        out.append("\n");

        for (String path : bookmarks.keySet()) {
            List<AppBookmark> list = bookmarks.get(path);
            // Collections.sort(list, BookmarksData.COMPARE_BY_PAGE);
            File file = new File(path);
            if (file.isFile()) {
                path = file.getName();
            }
            out.append(path + "\n");
            out.append("\n");
            for (AppBookmark item : list) {
                out.append(String.format("%s. %s \n", item.p, item.getText()));
            }
            out.append("\n");
        }
        return out.toString();
    }

    public static void exportAllBookmarksToGmail(Activity a) {
        final Intent intent = new Intent(Intent.ACTION_SEND);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TEXT, getAllExportString(a, BookmarksData.get()));
        a.startActivity(Intent.createChooser(intent, a.getString(R.string.export_bookmarks)));
    }

    public static void openPDFInTextReflow(final Activity a,
                                           final File file,
                                           final int page,
                                           final DocumentController dc) {
        if (ExtUtils.isNotValidFile(file)) {
            Toast.makeText(a, R.string.file_not_found, Toast.LENGTH_SHORT).show();
            return;
        }

        new ProgressTask<Object>(false) {
            AlertDialog dialog;
            Handler handler;

            @Override public Context getContext() {
                TempHolder.get().isConverting = true;

                final AlertDialog.Builder builder = new AlertDialog.Builder(a);
                View view = LayoutInflater.from(a).inflate(R.layout.dialog_loading_book, null, false);
                final TextView text = (TextView) view.findViewById(R.id.text1);

                handler = new Handler(Looper.getMainLooper()) {
                    @Override public void handleMessage(android.os.Message msg) {
                        text.setText(a.getString(R.string.please_wait) + " " + msg.what + "%");
                    }

                    ;
                };

                ImageView image = (ImageView) view.findViewById(R.id.onCancel);
                TintUtil.setTintImageWithAlpha(image);
                image.setOnClickListener(new OnClickListener() {
                    @Override public void onClick(View v) {
                        LOG.d("loadingBook Cancel");
                        TempHolder.get().isConverting = false;
                        dialog.dismiss();
                    }
                });

                builder.setView(view);
                builder.setCancelable(false);

                dialog = builder.show();
                dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                return a;
            }

            @Override protected void onPreExecute() {
                super.onPreExecute();
            }

            @Override protected Object doInBackground(Object... params) {
                try {
                    return openPDFInTextReflowAsync(a, file, handler);
                } catch (RuntimeException | OutOfMemoryError e) {
                    LOG.e(e);
                    return null;
                }
            }

            ;

            @Override protected void onPostExecute(final Object result) {
                if (dialog != null) {
                    try {
                        dialog.dismiss();
                    } catch (Exception e) {
                        LOG.e(e);
                    }
                }
                if (!TempHolder.get().isConverting) {
                    return;
                }
                if (result != null) {
                    Runnable run = new Runnable() {
                        @Override public void run() {
                            if (a instanceof VerticalViewActivity) {
                                AppSP.get().readingMode = AppState.READING_MODE_SCROLL;
                                showDocumentWithoutDialog(a, (File) result, null);
                            } else if (a instanceof HorizontalViewActivity) {
                                AppSP.get().readingMode = AppState.READING_MODE_BOOK;
                                showDocumentWithoutDialog(a, (File) result, null);
                            } else {
                                showDocumentWithoutDialog2(a, (File) result);
                            }
                        }
                    };
                    if (dc != null) {
                        dc.closeWithAnnotationsSaved(run);
                    } else {
                        Views.handler.post(run);
                    }
                }
            }

            ;
        }.execute();
    }

    public static File openPDFInTextReflowAsync(Activity a, final File file, Handler dialog) {
        try {
            new File(BookCSS.get().downlodsPath).mkdirs();
            File bookTempRoot = new File(BookCSS.get().downlodsPath, "temp-dir-" + file.getName());
            if (!bookTempRoot.exists()) {
                bookTempRoot.mkdirs();
            } else {
                CacheZipUtils.removeFiles(bookTempRoot.listFiles());
            }

            String pwd = "";
            try {
                pwd = a.getIntent().getStringExtra(HorizontalModeController.EXTRA_PASSWORD);
                if (pwd == null) {
                    pwd = "";
                }
            } catch (Exception e) {
                LOG.e(e);
            }

            CodecDocument doc = BookType.getCodecContextByPath(file.getPath()).openDocument(file.getPath(), pwd);

            List<OutlineLink> outline = doc.getOutline();

            final File fileReflowHtml = new File(bookTempRoot, "temp" + REFLOW_HTML);
            try {
                FileWriter fout = new FileWriter(fileReflowHtml);
                BufferedWriter out = new BufferedWriter(fout);
                out.write("<html>");
                out.write("<head><meta charset=\"utf-8\"/></head>");
                out.write("<body>");

                int pages = doc.getPageCount();

                int imgCount = 0;
                for (int i = 0; i < pages; i++) {
                    LOG.d("Extract page", i);
                    CodecPage pageCodec = doc.getPage(i);
                    String html = pageCodec.getPageHTMLWithImages();

                    out.write("<a id=\"" + i + "\"></a>");

                    html = TxtUtils.replacePDFEndLine(html);

                    int startImage = html.indexOf(IMAGE_BEGIN);
                    while (startImage >= 0) {
                        if (!TempHolder.get().isConverting) {
                            CacheZipUtils.removeFiles(bookTempRoot.listFiles());
                            bookTempRoot.delete();
                            break;
                        }
                        imgCount++;
                        LOG.d("Extract image", imgCount);
                        int endImage = html.indexOf(IMAGE_END, startImage);

                        String mime = html.substring(startImage + IMAGE_BEGIN.length(), endImage);
                        String format;
                        if (mime.startsWith(IMAGE_JPEG_BASE64)) {
                            format = ".jpg";
                            mime = mime.replace(IMAGE_JPEG_BASE64, "");
                        } else if (mime.startsWith(IMAGE_PNG_BASE64)) {
                            format = ".png";
                            mime = mime.replace(IMAGE_PNG_BASE64, "");
                        } else {
                            format = ".none";
                        }

                        // FileOutputStream mimeOut = new FileOutputStream(new File(bookTempRoot, "mime"
                        // + imgCount + ".mime"));
                        // mimeOut.write(mime.getBytes());
                        // mimeOut.close();

                        byte[] decode = Base64.decode(mime, Base64.DEFAULT);

                        String imageName = imgCount + format;

                        LOG.d("Extract-mime", mime.substring(mime.length() - 10, mime.length()));

                        FileOutputStream imgStream = new FileOutputStream(new File(bookTempRoot, imageName));
                        imgStream.write(decode);
                        imgStream.close();

                        html = html.substring(0, startImage) + "<img src=\"" + imageName + "\"/>" + html.substring(
                                endImage + IMAGE_END.length());
                        startImage = html.indexOf(IMAGE_BEGIN);
                        LOG.d("startImage", startImage);
                    }

                    // out.write(TextUtils.htmlEncode(html));
                    // html = html.replace("< ", "&lt; ");
                    // html = html.replace("> ", "&gt; ");
                    // html = html.replace("&", "&amp;");

                    out.write(html);
                    pageCodec.recycle();
                    LOG.d("Extract page end1", i);
                    dialog.sendEmptyMessage(((i + 1) * 100) / pages);

                    if (!TempHolder.get().isConverting) {
                        CacheZipUtils.removeFiles(bookTempRoot.listFiles());
                        bookTempRoot.delete();
                        break;
                    }
                }
                doc.recycle();

                out.write("</body></html>");
                out.flush();
                out.close();
                fout.close();
            } catch (Exception e) {
                LOG.e(e);
                return null;
            }
            new File(BookCSS.get().downlodsPath).mkdirs();
            File epubOutpub = new File(BookCSS.get().downlodsPath, file.getName() + REFLOW_EPUB);
            if (epubOutpub.isFile()) {
                epubOutpub.delete();
            }

            FileMeta meta = AppDB.get().getOrCreate(file.getPath());

            Fb2Extractor.convertFolderToEpub(bookTempRoot, epubOutpub, meta.getAuthor(), meta.getTitle(), outline);

            CacheZipUtils.removeFiles(bookTempRoot.listFiles());
            bookTempRoot.delete();

            if (!TempHolder.get().isConverting) {
                epubOutpub.delete();
                LOG.d("Delete temp file", fileReflowHtml.getPath());
            }

            LOG.d("openPDFInTextReflow", fileReflowHtml.getPath());
            return epubOutpub;
        } catch (RuntimeException e) {
            LOG.e(e);
            return null;
        }
    }

    public static String escapeHTML(String s) {
        StringBuilder out = new StringBuilder(Math.max(16, s.length()));
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c > 127 || c == '"' || c == '<' || c == '>' || c == '&') {
                out.append("&#");
                out.append((int) c);
                out.append(';');
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    public static List<String> getExternalStorageDirectories1(Context c) {

        File[] list = c.getExternalFilesDirs(null);
        List<String> res = new ArrayList<String>();
        for (File f : list) {
            if (f != null && !f.getPath().endsWith("files")) {
                res.add(f.getPath());
            }
        }

        return res;
    }

    public static String getSDPath() {
        String[] strPath = { //
                             "/storage/sdcard1", //
                             "/storage/extsdcard", //
                             "/storage/extSdCard", //
                             "/storage/sdcard0/external_sdcard", //
                             "/storage/external_SD", //
                             "/storage/ext_sd", //
                             "/storage/removable/sdcard1", //

                             "/data/sdext", //
                             "/data/sdext2", //
                             "/data/sdext3", //
                             "/data/sdext4", //

                             "/removable/microsd", //
                             "/Removable/MicroSD", //
                             "/emmc", //
                             "/sdcard/sd", //

                             "/mnt/extsdcard", //
                             "/mnt/sdcard/external_sd", //
                             "/mnt/external_sd", //
                             "/mnt/emmc", //
                             "/mnt/media_rw/sdcard1", //
                             "/mnt/sdcard/bpemmctest", //
                             "/mnt/sdcard/_ExternalSD", //
                             "/mnt/sdcard-ext", //
                             "/mnt/Removable/MicroSD", //
                             "/mnt/external1", //
                             "/mnt/extsd", //
                             "/mnt/usb_storage", //
                             "/mnt/extSdCard", //
                             "/mnt/UsbDriveA", //
                             "/mnt/UsbDriveB",//
                             "/mnt/shared"//
        };

        for (String value : strPath) {
            File f = new File(value);
            if (f.exists() && f.isDirectory() && f.canRead()) {
                return value;
            }
        }
        return null;
    }

    public static boolean isMounted(File file) {
        return Environment.MEDIA_MOUNTED.equals(EnvironmentCompat.getStorageState(file));
    }

    public static List<String> getAllExternalStorages(Context a) {
        List<String> extFolders = new ArrayList<String>();

        extFolders = ExtUtils.getExternalStorageDirectories(a);
        String sdPath = ExtUtils.getSDPath();
        if (TxtUtils.isNotEmpty(sdPath) && !extFolders.contains(sdPath)) {
            extFolders.add(sdPath);
        }

        return extFolders;
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)

    private static List<String> getExternalStorageDirectories(Context c) {
        List<String> results = new ArrayList<String>();
        try {

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {

                File[] externalDirs = c.getExternalFilesDirs(null);

                for (File file : externalDirs) {
                    if (file == null) {
                        continue;
                    }
                    LOG.d("getExternalFilesDirs", file.getPath());
                    String path = file.getPath().split("/Android")[0];

                    boolean addPath = false;

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        addPath = Environment.isExternalStorageRemovable(file);
                    } else {
                        addPath = Environment.MEDIA_MOUNTED.equals(EnvironmentCompat.getStorageState(file));
                    }

                    LOG.d("getExternalFilesDirs Removable", addPath, file.getPath());

                    if (addPath) {
                        results.add(path);
                    }
                }
            }

            if (results.isEmpty()) {
                String output = "";
                try {
                    final Process process = new ProcessBuilder().command("mount | grep /dev/block/vold")
                                                                .redirectErrorStream(true)
                                                                .start();
                    process.waitFor();
                    final InputStream is = process.getInputStream();
                    final byte[] buffer = new byte[1024];
                    while (is.read(buffer) != -1) {
                        output = output + new String(buffer);
                    }
                    is.close();
                } catch (final Exception e) {
                    e.printStackTrace();
                }
                if (!output.trim().isEmpty()) {
                    String devicePoints[] = output.split("\n");
                    for (String voldPoint : devicePoints) {
                        results.add(voldPoint.split(" ")[2]);
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                for (int i = 0; i < results.size(); i++) {
                    if (!results.get(i).toLowerCase(Locale.US).matches(".*[0-9a-f]{4}[-][0-9a-f]{4}")) {
                        results.remove(i--);
                    }
                }
            } else {
                for (int i = 0; i < results.size(); i++) {
                    if (!results.get(i).toLowerCase(Locale.US).contains("ext") &&
                        !results.get(i).toLowerCase(Locale.US).contains("sdcard")) {
                        results.remove(i--);
                    }
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }

        return results;
    }

    public static String determineHtmlEncoding(InputStream fis, InputStream fis2) {

        try {
            BufferedReader bufferedReader = new BufferedReader(new InputStreamReader(fis));
            String line;

            List<String> es = Arrays.asList("encoding=\"", "charset=\"", "charset=");
            int count = 0;
            while ((line = bufferedReader.readLine()) != null) {
                count++;
                if (line.contains("<script")) {
                    continue;
                }
                for (String e : es) {
                    line = line.toLowerCase(Locale.US);
                    if (line.contains(e)) {
                        bufferedReader.close();
                        int index = line.indexOf(e) + e.length();
                        String encoding = line.substring(index, line.indexOf("\"", index));
                        LOG.d("extract-encoding-html", encoding);
                        bufferedReader.close();
                        LOG.d("determineHtmlEncoding", encoding);
                        fis2.close();
                        return encoding;
                    }
                }

                if (count >= 100) {
                    break;
                }
            }
            bufferedReader.close();
        } catch (Exception e) {
            LOG.e(e);
        }

        String encdogin = determineTxtEncoding(fis2);
        LOG.d("determineHtmlEncoding auto", encdogin);

        return encdogin;
    }

    public static String determineTxtEncoding(InputStream fis) {
        String encoding = null;
        try {

            UniversalDetector detector = new UniversalDetector(null);

            int nread;
            byte[] buf = new byte[4096];
            while ((nread = fis.read(buf)) > 0 && !detector.isDone()) {
                detector.handleData(buf, 0, nread);
            }
            detector.dataEnd();

            encoding = detector.getDetectedCharset();
            detector.reset();
            fis.close();
            LOG.d("File Encoding", encoding);
        } catch (Exception e) {
            LOG.e(e);
        }

        return encoding == null ? AppState.get().characterEncoding : encoding;
    }

//
//    public static String determineTxtEncodingTika(InputStream fis) {
//        String encoding = null;
//        try {
//            CharsetDetector charsetDetector = new CharsetDetector();
//
//
//            byte[] buf = new byte[4096];
//            fis.read(buf);
//            charsetDetector.setText(buf);
//
//            encoding = charsetDetector.detect().getName();
//            LOG.d("File Encoding ICU", encoding);
//
//
//        } catch (Exception e) {
//            LOG.e(e);
//        }
//        return encoding == null ? "UTF-8" : encoding;
//
//    }

    public static void removeReadBooks(List<FileMeta> all) {
        if (AppState.get().isHideReadBook) {
            Iterator<FileMeta> iterator = all.iterator();
            while (iterator.hasNext()) {
                FileMeta next = iterator.next();
                LOG.d("isHideReadBook-progress", next.getIsRecentProgress(), next.getPath());
                if (next.getIsRecentProgress() != null && next.getIsRecentProgress() == 1.0) {
                    iterator.remove();
                }
            }
        }
    }

    public static int countReadBooks(File[] listFiles) {
        if (listFiles == null) {
            return 0;
        }

        List<FileMeta> withProgress = AppDB.get().getAllWithProgress();
        int count = 0;
        for (File file : listFiles) {
            if (withProgress.contains(new FileMeta(file.getPath()))) {
                count++;
            }
        }

        return count;
    }

    /**
     * Takes out the books whose files are gone. Each folder is read once, several at a time, and
     * the books looked up in it: asked one by one, the 7688 books of a library (in 1048 folders)
     * took 9 s on a phone's shared storage on the app's start. A book not in its folder's
     * listing - named in another case, the storage not minding case, or its folder unreadable -
     * is still asked about itself.
     */
    public static void removeNotFound(List<FileMeta> all) {
        final long start = System.currentTimeMillis();
        final Set<String> wanted = new HashSet<>();
        for (FileMeta next : all) {
            final String folder = folderOf(next.getPath());
            if (folder != null) {
                wanted.add(folder);
            }
        }
        final Map<String, Set<String>> folders = listFolders(wanted);
        final List<FileMeta> kept = new ArrayList<>(all.size());
        int asked = 0;
        for (FileMeta next : all) {
            String path = next.getPath();
            if (path == null) {
                continue;
            }
            // A book on added storage is named by a document uri, and no File can be asked
            // whether it is still there: asking would drop every one of them.
            if (isExteralSD(path)) {
                kept.add(next);
                continue;
            }
            final String folder = folderOf(path);
            final Set<String> names = folder == null ? null : folders.get(folder);
            if (names != null && names.contains(path.substring(folder.length() + 1))) {
                kept.add(next);
                continue;
            }
            asked++;
            if (new File(path).exists()) {
                kept.add(next);
            }
        }
        if (kept.size() != all.size()) {
            all.clear();
            all.addAll(kept);
        }
        LOG.d("removeNotFound", kept.size(), "of", folders.size(), "folders", "asked", asked,
              System.currentTimeMillis() - start, "ms");
    }

    /** The folder a book's file is in, or null for a book with no folder or on added storage. */
    private static String folderOf(String path) {
        if (path == null || isExteralSD(path)) {
            return null;
        }
        final int slash = path.lastIndexOf('/');
        return slash > 0 && slash < path.length() - 1 ? path.substring(0, slash) : null;
    }

    /** Reads the folders, several at a time: each read waits on the storage, not the CPU. */
    private static Map<String, Set<String>> listFolders(Set<String> wanted) {
        final Map<String, Set<String>> folders = new java.util.concurrent.ConcurrentHashMap<>();
        if (wanted.isEmpty()) {
            return folders;
        }
        final java.util.concurrent.ConcurrentLinkedQueue<String> queue =
                new java.util.concurrent.ConcurrentLinkedQueue<>(wanted);
        final Runnable lane = () -> {
            String folder;
            while ((folder = queue.poll()) != null) {
                final String[] list = new File(folder).list();
                if (list != null) {
                    folders.put(folder, new HashSet<>(Arrays.asList(list)));
                }
            }
        };
        final int lanes = Math.min(8, wanted.size());
        final Thread[] threads = new Thread[lanes - 1];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(lane, "removeNotFound-" + i);
            threads[i].start();
        }
        lane.run();
        for (Thread thread : threads) {
            try {
                thread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return folders;
    }

    /**
     * Takes out the books on storage the app is not allowed to read. A library restored from a
     * backup onto a fresh install, before the storage permission is granted, lists books whose
     * files are still there - exists() says so - but cannot be opened. Books on added storage
     * and in the app's own folders stay.
     */
    public static void removeUnreadable(List<FileMeta> all) {
        Iterator<FileMeta> iterator = all.iterator();
        while (iterator.hasNext()) {
            String path = iterator.next().getPath();
            if (path != null && !isExteralSD(path) && !new File(path).canRead()) {
                iterator.remove();
            }
        }
    }

    public static boolean deleteRecursive(File fileOrDirectory) {
        try {
            LOG.d("deleteRecursive", fileOrDirectory);
            if (fileOrDirectory.isDirectory()) {
                final File[] files = fileOrDirectory.listFiles();
                if (files == null) {
                    return true;
                }
                for (File child : files) {
                    deleteRecursive(child);
                }
            }
            fileOrDirectory.delete();
        } catch (Exception e) {
            LOG.e(e);
            return false;
        }
        return true;
    }

    public static void finishOtherViewer(Activity a, Class<? extends Activity> otherActivityClass) {
        try {
            ActivityManager am = (ActivityManager) a.getSystemService(Context.ACTIVITY_SERVICE);
            List<ActivityManager.AppTask> tasks = am.getAppTasks();

            for (ActivityManager.AppTask task : tasks) {
                ActivityManager.RecentTaskInfo taskInfo = task.getTaskInfo();

                LOG.d("finishAndRemoveTask", taskInfo.baseActivity, taskInfo.topActivity);

                if (taskInfo.baseActivity != null &&
                    taskInfo.baseActivity.getClassName().equals(otherActivityClass.getName())) {

                    // This task belongs to the other viewer → finish it
                    task.finishAndRemoveTask();
                    LOG.d("finishAndRemoveTask 1", otherActivityClass);
                    break;
                }

                // Alternative (simpler but slightly slower): check top activity
                if (taskInfo.topActivity != null &&
                    taskInfo.topActivity.getClassName().equals(otherActivityClass.getName())) {

                    LOG.d("finishAndRemoveTask 2", otherActivityClass);
                    task.finishAndRemoveTask();
                    break;
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }
}
