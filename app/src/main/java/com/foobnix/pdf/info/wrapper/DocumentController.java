package com.foobnix.pdf.info.wrapper;

import android.content.pm.ApplicationInfo;
import android.widget.TextView;
import org.ebookdroid.droids.foliate.codec.FoliateDocument;
import org.ebookdroid.droids.pdfium.codec.PdfiumAnnots;
import org.ebookdroid.droids.pdfium.codec.PdfiumDocument;
import org.ebookdroid.droids.djvu.codec.DjvuDocument;
import org.ebookdroid.droids.comic.codec.ComicDocument;
import org.ebookdroid.droids.tiff.codec.TiffDocument;

import android.app.Activity;
import android.content.Intent;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.PointF;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.graphics.Color;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ListView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.activity.EdgeToEdge;
import androidx.activity.SystemBarStyle;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.foobnix.android.utils.Apps;
import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.IntegerResponse;
import com.foobnix.android.utils.Keyboards;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.MyMath;
import com.foobnix.android.utils.ResultResponse;
import com.foobnix.android.utils.Views;
import android.graphics.RectF;
import android.util.Pair;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.dao2.FileMeta;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppBookmark;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import androidx.core.graphics.ColorUtils;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.IMG;
import com.foobnix.pdf.info.OutlineHelper;
import com.foobnix.pdf.info.PageUrl;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.TintUtil;
import com.foobnix.model.AppAnnotation;
import com.foobnix.pdf.info.BookmarksData;
import com.foobnix.pdf.info.AnnotationsData;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.AnnotationsFinder;
import com.foobnix.pdf.info.Engines;
import org.ebookdroid.BookType;
import com.foobnix.pdf.info.model.AnnotationType;
import com.foobnix.pdf.info.model.OutlineLinkWrapper;
import com.foobnix.pdf.info.view.AlertDialogs;
import com.foobnix.pdf.info.view.Dialogs;
import com.foobnix.pdf.info.view.MyPopupMenu;
import com.foobnix.pdf.info.view.MyProgressDialog;
import com.foobnix.pdf.info.widget.PrefDialogs;
import com.foobnix.sys.ImageExtractor;
import com.foobnix.sys.TempHolder;
import com.foobnix.tts.TTSEngine;
import com.foobnix.ui2.AppDB;
import com.foobnix.pdf.search.activity.HorizontalViewActivity;
import com.foobnix.ui2.MainTabs2;

import org.ebookdroid.common.settings.SettingsManager;
import org.ebookdroid.common.settings.books.SharedBooks;
import org.ebookdroid.core.codec.Annotation;
import org.ebookdroid.ui.viewer.VerticalViewActivity;
import org.ebookdroid.core.codec.CodecDocument;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import org.ebookdroid.core.codec.PageLink;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.Arrays;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.TimeUnit;

public abstract class DocumentController {

    public static final String EXTRA_PASSWORD = "password";
    public static final String EXTRA_PERCENT = "p";
    /** On the intent of a reader opened again by {@link #restartActivity()}, not by the reader. */
    public static final String EXTRA_REOPENED = "reopened";
    public static final String EXTRA_BOOKMARK_TEXT = "bt"; // with EXTRA_PERCENT, finds the bookmark page by the text
    public static final String EXTRA_BOOKMARK_PAGE_TEXT = "bpt";
    public static final String EXTRA_PLAYLIST = "playlist";

    public static final int REPEAT_SKIP_AMOUNT = 15;

    public final static List<Integer> orientationIds = Arrays.asList(//
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, //
            ActivityInfo.SCREEN_ORIENTATION_SENSOR, //
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, //onCrop
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, //
            // Upside down, like the portrait below. Sensor landscape, which this used to be, turns
            // with the device and only looked flipped when the device was held that way
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE, //
            // Upside down. Sensor portrait, which this used to be, stays upright unless the
            // device is turned over, so it never looked flipped
            ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT//
                                                                    );

    public final static List<Integer> orientationTexts = Arrays.asList(//
            R.string.system, //
            R.string.automatic, //
            R.string.landscape, //
            R.string.portrait, //
            R.string.landscape_180, //
            R.string.portrait_180);

    protected final Activity activity;
    private final LinkedList<Integer> linkHistory = new LinkedList<Integer>();
    public Handler handler = new Handler(Looper.getMainLooper());
    public Handler handler2 = new Handler(Looper.getMainLooper());
    public long readTimeStart;
    public volatile AppBookmark floatingBookmark;
    protected volatile List<OutlineLinkWrapper> outline;
    Runnable saveCurrentPageRunnable = new Runnable() {
        @Override
        public void run() {
            saveCurrentPageAsync();
        }
    };

    private DocumentWrapperUI ui;
    private File currentBook;
    private String title;
    private int timeout;
    private Runnable timerTask;
    Runnable timer = new Runnable() {

        @Override
        public void run() {
            try {
                if (Apps.isDestroyedActivity(activity)) {
                    LOG.d("Timer-Task Destroyed");
                    return;
                }
                timerTask.run();
                handler.postDelayed(timer, timeout);
            } catch (Exception e) {
                LOG.e(e);
            }
        }
    };
    private FrameLayout anchor;

    public DocumentController(final Activity activity) {
        this.activity = activity;
        TTSEngine.get().mp3Destroy();
        resetReadTimer();
        LOG.d("readTimeStart");
    }

    public Drawable getDrawable(int res) {
        return ContextCompat.getDrawable(activity, res);
    }

    public int getColor(int res) {
        return ContextCompat.getColor(activity, res);
    }

    public void resetReadTimer() {
        readTimeStart = System.currentTimeMillis();
        LOG.d("resetReadTimer");
    }

    public static int getRotationText() {
        final int index = orientationIds.indexOf(AppState.get().orientation);
        if (index < 0) {
            // Sensor portrait, saved before it was replaced, still applies and is a portrait
            // and so does sensor landscape, a landscape
            if (AppState.get().orientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT) {
                return R.string.portrait;
            }
            if (AppState.get().orientation == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
                return R.string.landscape;
            }
            return R.string.automatic;
        }
        return orientationTexts.get(index);
    }

    public static boolean isEinkOrMode(Context c) {
        if(c==null){
            return false;
        }
        return Dips.isEInk() || AppState.get().appTheme == AppState.THEME_INK;

    }

    public static void turnOffButtons(final Activity a) {
        a.getWindow().getAttributes().buttonBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF;
    }

    public static void turnOnButtons(final Activity a) {
        a.getWindow().getAttributes().buttonBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
    }

    /**
     * Whether the status bar and the navigation bar were last asked to go away.
     *
     * Up to Android 10 the room a hidden bar took goes on being reported, so the insets have to
     * be corrected by hand (see {@link #barsShown}). That used to be read back off the decor
     * view's system-ui flags; those are gone, and the controller has no getter before API 30, so
     * what was asked for is remembered here instead. It is only ever read on that older path.
     */
    private static boolean statusBarHidden = false;

    private static boolean navigationBarHidden = false;

    /** The controller that puts the system's bars up and down on this window. */
    private static WindowInsetsControllerCompat barsOf(final Activity a) {
        final Window window = a.getWindow();
        return WindowCompat.getInsetsController(window, window.getDecorView());
    }

    /**
     * Lays the window out behind the system's bars and puts them up or down.
     *
     * This is what the old SYSTEM_UI_FLAG_LAYOUT_* trio and FLAG_FULLSCREEN did together: the
     * page keeps the size it has whether or not the bars are showing, and the bars are drawn
     * over it. Hidden bars come back on a swipe and go again by themselves, which is what
     * SYSTEM_UI_FLAG_IMMERSIVE_STICKY meant.
     */
    private static void applyBars(final Activity a, final boolean hideStatus, final boolean hideNavigation) {
        final Window window = a.getWindow();
        WindowCompat.setDecorFitsSystemWindows(window, false);
        final WindowInsetsControllerCompat bars = barsOf(a);
        bars.setSystemBarsBehavior(
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        if (hideStatus) {
            bars.hide(WindowInsetsCompat.Type.statusBars());
        } else {
            bars.show(WindowInsetsCompat.Type.statusBars());
        }
        if (hideNavigation) {
            bars.hide(WindowInsetsCompat.Type.navigationBars());
        } else {
            bars.show(WindowInsetsCompat.Type.navigationBars());
        }
        statusBarHidden = hideStatus;
        navigationBarHidden = hideNavigation;
    }

    /**
     * Puts both of the system's bars away, leaving the page the size it already had. They come
     * back on a swipe and go again by themselves.
     */
    public static void hideSystemBars(final Activity a) {
        applyBars(a, true, true);
    }

    public static void runFullScreen(final Activity a) {
        try {
            // The status bar goes; the navigation bar is Keyboards.hideNavigation's to decide,
            // which it does on a delay so a panel closing does not flash it back up.
            applyBars(a, true, navigationBarHidden);

            Keyboards.hideNavigation(a);

        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /**
     * The mode a book was left in when it still differed from full screen, by running under
     * the camera. Full screen does that too now, so the two are the same - see keptClearOf.
     */
    public static void runFullScreenCutOut(final Activity a) {
        try {
            // The cut-out itself is EdgeToEdge's doing and holds whatever the bars are up to
            applyBars(a, true, navigationBarHidden);

            Keyboards.hideNavigation(a);

        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /** The two screens a book is read on, whose panels come and go over the page. */
    public static boolean isReader(final Activity a) {
        return a instanceof HorizontalViewActivity || a instanceof VerticalViewActivity;
    }

    /**
     * In a full screen mode the system's bars come up with the reader's panels and go with
     * them: they lie over the page, which keeps the size it has without them, and the panels
     * reach in under them in their own colour.
     */
    public static boolean isBarsWithPanels(final Activity a) {
        return isReader(a) && AppState.get().fullScreenMode != AppState.FULL_SCREEN_NORMAL && AppState.get().isEditMode;
    }

    private static void runBarsOverPanels(final Activity a) {
        try {
            // The bars come up with the panels and lie over the page, which keeps its size.
            applyBars(a, false, false);
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    /**
     * Gives the panel the room the bars take over it, on top of the padding it was laid out
     * with, so its own buttons stay clear of them while its colour runs on under them.
     */
    private static void padUnderBars(final View panel, int left, int top, int right, int bottom) {
        if (panel == null) {
            return;
        }
        Object tag = panel.getTag(R.id.basePadding);
        if (!(tag instanceof Rect)) {
            tag = new Rect(panel.getPaddingLeft(), panel.getPaddingTop(), panel.getPaddingRight(), panel.getPaddingBottom());
            panel.setTag(R.id.basePadding, tag);
        }
        Rect base = (Rect) tag;
        int l = base.left + left, t = base.top + top, r = base.right + right, b = base.bottom + bottom;
        if (panel.getPaddingLeft() != l || panel.getPaddingTop() != t || panel.getPaddingRight() != r || panel.getPaddingBottom() != b) {
            panel.setPadding(l, t, r, b);
        }
    }

    public static void runNormalScreen(final Activity a) {
        try {
            // The bars come back and the page goes on running under them.
            applyBars(a, false, false);
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public static void chooseFullScreen(final Activity a, final int mode) {

        if (mode != AppState.FULL_SCREEN_NORMAL && isBarsWithPanels(a)) {
            runBarsOverPanels(a);
        } else if (mode == AppState.FULL_SCREEN_FULLSCREEN) {
            runFullScreen(a);
        } else if (mode == AppState.FULL_SCREEN_NORMAL) {
            runNormalScreen(a);
        } else if (mode == AppState.FULL_SCREEN_FULLSCREEN_CUTOUT) {
            runFullScreenCutOut(a);
        }
        // Into or out of normal screen the page is asked to look at the bars again.
        ViewCompat.requestApplyInsets(a.getWindow().getDecorView());

        try {
            View bookName = a.findViewById(R.id.bookName);
            if (bookName == null) {
                return;
            }
            View imageToolBar = a.findViewById(R.id.imageToolbar);

            ViewGroup.MarginLayoutParams lp1 = (ViewGroup.MarginLayoutParams) bookName.getLayoutParams();
            if (lp1 == null) {
                return;
            }
            ViewGroup.MarginLayoutParams lp2 = (ViewGroup.MarginLayoutParams) imageToolBar.getLayoutParams();

            if (mode == AppState.FULL_SCREEN_FULLSCREEN) {
                lp2.rightMargin = lp1.leftMargin = Dips.dpToPx(10);
            } else if (mode == AppState.FULL_SCREEN_NORMAL) {
                lp2.rightMargin = lp1.leftMargin = Dips.dpToPx(4);
            } else if (mode == AppState.FULL_SCREEN_FULLSCREEN_CUTOUT) {
                lp2.rightMargin = lp1.leftMargin = Dips.dpToPx(15);
            }
            bookName.setLayoutParams(lp1);
            imageToolBar.setLayoutParams(lp2);
        } catch (Exception e) {
            LOG.e(e);
        }

    }

    public static String getFullScreenName(final Activity a, final int mode) {
        switch (mode) {
            case AppState.FULL_SCREEN_FULLSCREEN_CUTOUT:
                return a.getString(R.string.with_cutout);
            case AppState.FULL_SCREEN_NORMAL:
                return a.getString(R.string.normal_screen);
            case AppState.FULL_SCREEN_FULLSCREEN:
                return a.getString(R.string.full_screen);
        }
        return "-";
    }

    public static int getFullScreenIcon(final Activity a, final int mode) {
        switch (mode) {
            case AppState.FULL_SCREEN_FULLSCREEN_CUTOUT:
                return R.drawable.glyphicons_215_fullscreen_off;
            case AppState.FULL_SCREEN_NORMAL:
                return R.drawable.glyphicons_216_fullscreen;
            case AppState.FULL_SCREEN_FULLSCREEN:
                return R.drawable.glyphicons_215_fullscreen_off;
        }
        return R.drawable.glyphicons_216_fullscreen;
    }

    /**
     * The mode a tap on the full screen button moves to: out of normal into full screen, and
     * out of anything else back to normal. The button asked which of three to use on every
     * press, two of which differ only on a device with a notch; the third is still there on a
     * long press.
     */
    public static int nextFullScreenMode(int currentMode) {
        return currentMode == AppState.FULL_SCREEN_NORMAL ? AppState.FULL_SCREEN_FULLSCREEN :
                AppState.FULL_SCREEN_NORMAL;
    }

    public static void showFullScreenPopup(Activity a, View v, IntegerResponse response, int currentMode) {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && a.getWindow()
                                                               .getDecorView()
                                                               .getRootWindowInsets()
                                                               .getDisplayCutout() != null) {
            // Full screen runs under the camera on every version now - see keptClearOf - so the
            // mode with the cut-out is the same as it and is no longer offered.
            List<Integer> ids = Arrays.asList(AppState.FULL_SCREEN_FULLSCREEN, AppState.FULL_SCREEN_NORMAL);

            MyPopupMenu popup = new MyPopupMenu(a, v);
            for (int id : ids) {
                popup.getMenu()
                     .add(DocumentController.getFullScreenName(a, id))
                     .setOnMenuItemClickListener(item -> {
                         response.onResultRecive(id);
                         return false;
                     });
                popup.show();
            }
        } else {
            if (currentMode == AppState.FULL_SCREEN_NORMAL) {
                response.onResultRecive(AppState.FULL_SCREEN_FULLSCREEN);
            } else {
                response.onResultRecive(AppState.FULL_SCREEN_NORMAL);
            }

        }
    }

    private static void applyTheme(final Activity a) {
        if (AppState.get().appTheme == AppState.THEME_LIGHT) {
            a.setTheme(R.style.StyledIndicatorsWhite);
        } else {
            a.setTheme(R.style.StyledIndicatorsBlack);
        }
    }

    public static void applyEdgeToEdge(final Activity a) {
        applyEdgeToEdge(a, false, TintUtil.color);
    }

    public static void applyEdgeToEdge(final Activity a, final boolean underStatusBar) {
        applyEdgeToEdge(a, underStatusBar, TintUtil.color);
    }

    /**
     * The page is laid out under the system's bars on every version, not only from Android 15
     * on where the system insists on it, and keeps itself clear of them - see keptClearOf.
     *
     * @param underStatusBar the page runs up behind the status bar instead of stopping
     * below a strip of its own, so that a header floating at the top of the page and the
     * status bar over it read as one surface.
     * @param barColor what the strip kept for the status bar is painted with, where one is
     * kept at all - the chrome below it is painted in the same colour.
     */
    public static void applyEdgeToEdge(final Activity a, final boolean underStatusBar, final int tint) {
        // On Ink the chrome is paper white, and the system's icons over it dark
        final boolean ink = AppState.get().appTheme == AppState.THEME_INK;
        final int barColor = ink ? Color.WHITE : tint;
        if (ink && a instanceof ComponentActivity) {
            EdgeToEdge.enable((ComponentActivity) a,
                              SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                              SystemBarStyle.light(barColor, barColor));
            a.getWindow().getDecorView().setTag(R.id.navigationBarPaint, barColor);
        } else if (a instanceof ComponentActivity) {
            // Both bars take the app's own colour, with the light icons they always had: the
            // strip kept for the status bar is painted by the app, and the strip the buttons
            // at the foot stand on is painted here. The system's scrim would leave that strip
            // black under chrome that is not, which reads as a band cut off the screen.
            EdgeToEdge.enable((ComponentActivity) a,
                              SystemBarStyle.dark(Color.TRANSPARENT),
                              SystemBarStyle.dark(barColor));
            a.getWindow().getDecorView().setTag(R.id.navigationBarPaint, barColor);
        }
        // From Android 10 on, the style above leaves the bar clear and lets the system put its
        // own scrim over whatever shows through. The colour is set here instead, and the scrim
        // turned off, so the strip is the app's colour under buttons and under a gesture bar
        // alike rather than a dark band on one and the page on the other.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            a.getWindow().setNavigationBarColor(barColor);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            a.getWindow().setNavigationBarContrastEnforced(false);
        }
        View parentParent = a.findViewById(R.id.parentParent);
        View statusBarHack = a.findViewById(R.id.systemBarHack);

        if (parentParent != null) {
            ViewCompat.setOnApplyWindowInsetsListener(parentParent, (v, windowInsets) -> {
                Insets insets = keptClearOf(a, windowInsets);
                final int stripColor = stripColor(a, barColor);

                ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) v.getLayoutParams();
                // Where the chrome floats it carries the bars itself, and the page runs
                // the whole height of the screen - under the buttons at the foot as well
                // as under the clock at the head.
                int bottom = underStatusBar ? 0 : insets.bottom;
                if (mlp.leftMargin != insets.left || mlp.rightMargin != insets.right || mlp.bottomMargin != bottom) {
                    mlp.leftMargin = insets.left;
                    mlp.bottomMargin = bottom;
                    mlp.rightMargin = insets.right;
                    v.setLayoutParams(mlp);
                }

                if (statusBarHack != null) {
                    ViewGroup.LayoutParams statusBarHackLayoutParams = statusBarHack.getLayoutParams();
                    int top = underStatusBar ? 0 : insets.top;
                    if (statusBarHackLayoutParams.height != top) {
                        statusBarHackLayoutParams.height = top;
                        statusBarHack.setLayoutParams(statusBarHackLayoutParams);
                    }
                    // With the status bar put away, all the strip could still keep clear of is
                    // the camera - only in normal screen up to Android 14 - boxed off in black.
                    statusBarHack.setBackgroundColor(barsShown(a, windowInsets).top > 0 ? stripColor : Color.BLACK);
                }

                if (isReader(a)) {
                    // What of the bars lies over the page rather than beside it: the panels at
                    // the head and the foot carry it, in their own colour.
                    Insets over = Insets.max(Insets.subtract(barsShown(a, windowInsets), insets), Insets.NONE);
                    View top = a.findViewById(R.id.actionBar);
                    if (top == null) {
                        // The whole row at the head - musician's name and close button with the
                        // title bar between - so all of it moves down together
                        top = a.findViewById(R.id.underLayout);
                    }
                    if (top == null) {
                        top = a.findViewById(R.id.titleBar);
                    }
                    View bottomPanel = a.findViewById(R.id.bottomBar1);
                    if (bottomPanel == null) {
                        bottomPanel = a.findViewById(R.id.bottomBar);
                    }
                    padUnderBars(top, over.left, over.top, over.right, 0);
                    padUnderBars(bottomPanel, over.left, 0, over.right, over.bottom);

                    // Nothing over the buttons at the foot while the panel is under them, so
                    // they stand on the panel's own colour; once the panel goes, the strip is
                    // painted in the app's colour rather than left to the system's scrim.
                    boolean overPanel = over.bottom > 0 || over.left > 0 || over.right > 0;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        a.getWindow().setNavigationBarContrastEnforced(false);
                    }
                    // Left clear, the panel shows through it as see-through as the panel is
                    paintNavigationBar(a, overPanel ? Color.TRANSPARENT : stripColor);
                }

                // Only the page runs up behind the status bar. The drawer slides over
                // the page, so it starts below the bar or its own title would be read
                // through the clock.
                View drawer = a.findViewById(R.id.left_drawer);
                if (drawer != null) {
                    drawer.setPadding(drawer.getPaddingLeft(),
                                      underStatusBar ? insets.top : 0,
                                      drawer.getPaddingRight(),
                                      underStatusBar ? insets.bottom : 0);
                    // The strip it keeps is left clear: the page shows through it, and
                    // the bar's own light icons stay readable over that rather than
                    // being lost on the drawer's white ground.
                    drawer.setBackgroundColor(underStatusBar ? Color.TRANSPARENT : Color.WHITE);
                }

                return WindowInsetsCompat.CONSUMED;
            });
        }
    }

    /** Has the strips kept for the bars painted again, after the panels' colour changed. */
    public static void repaintBarStrips(final Activity a) {
        final View parentParent = a.findViewById(R.id.parentParent);
        if (parentParent != null) {
            ViewCompat.requestApplyInsets(parentParent);
        }
    }

    /**
     * What the strips kept for the bars are painted. A reader's are its panels' colour, as
     * see-through as the panels, over the page's own colour: there is no page under them to
     * show, so they look like the panels over blank paper rather than a solid band beside them.
     */
    private static int stripColor(final Activity a, final int barColor) {
        if (!isReader(a)) {
            return barColor;
        }
        return ColorUtils.compositeColors(ColorUtils.setAlphaComponent(barColor, AppState.get().transparencyUI),
                                          ColorUtils.setAlphaComponent(MagicHelper.getBgColor(), 255));
    }

    /**
     * Paints the strip the navigation bar's buttons stand on. Up to Android 14 that is the
     * window's own colour for the bar. From Android 15 on the window's colour is ignored and
     * EdgeToEdge paints the strip itself, in a layer over the whole window - over a panel
     * reaching in under the bar too - so it is EdgeToEdge that is told. Only on a change: set
     * up again, it has the window's insets sent round once more.
     */
    private static void paintNavigationBar(final Activity a, final int color) {
        final View decor = a.getWindow().getDecorView();
        final Object painted = decor.getTag(R.id.navigationBarPaint);
        if (painted instanceof Integer && (Integer) painted == color) {
            return;
        }
        decor.setTag(R.id.navigationBarPaint, color);
        if (Build.VERSION.SDK_INT >= 35 && a instanceof ComponentActivity) {
            if (AppState.get().appTheme == AppState.THEME_INK) {
                // Ink's chrome is white: the system's icons over it are dark
                EdgeToEdge.enable((ComponentActivity) a,
                                  SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                                  SystemBarStyle.light(color, color));
            } else {
                EdgeToEdge.enable((ComponentActivity) a,
                                  SystemBarStyle.dark(Color.TRANSPARENT),
                                  SystemBarStyle.dark(color));
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            a.getWindow().setNavigationBarColor(color);
        }
    }

    /**
     * The room at the edges of the screen the page keeps clear of: the bars while they are
     * up, and - up to Android 14, in normal screen only - the camera's cut-out. In full screen
     * the page runs the full height of the screen, camera and all, on every version; from
     * Android 15 on it does in normal screen as well, as the system itself has it there.
     */
    public static Insets keptClearOf(Activity a, WindowInsetsCompat windowInsets) {
        if (windowInsets == null) {
            return Insets.NONE;
        }
        Insets bars = barsShown(a, windowInsets);
        int mode = a instanceof MainTabs2 ? AppState.get().fullScreenMainMode : AppState.get().fullScreenMode;
        // A reader in full screen has the bars only while its panels are up, and lays them
        // over the page rather than making room - see isBarsWithPanels.
        if (mode != AppState.FULL_SCREEN_NORMAL && isReader(a) && !barsStayUp(a)) {
            bars = Insets.NONE;
        }
        // In full screen the page runs under the camera on every version, as Android 15 has it:
        // kept clear of it, the strip it took was boxed off in black over the top of the page.
        if (Build.VERSION.SDK_INT >= 35 || mode != AppState.FULL_SCREEN_NORMAL) {
            return bars;
        }
        return Insets.max(bars, windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout()));
    }

    /**
     * Whether the system keeps its bars up whatever the app asks: beside another app, or in a
     * window of its own smaller than the screen. A Samsung DeX window opened to the whole
     * screen is in multi-window mode as well, yet its bars - the DeX title bar among them - go
     * away and come back the way a phone's do, so it is the same full screen as a phone's.
     */
    private static boolean barsStayUp(Activity a) {
        if (!a.isInMultiWindowMode()) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                WindowManager wm = a.getWindowManager();
                Rect window = wm.getCurrentWindowMetrics().getBounds();
                Rect screen = wm.getMaximumWindowMetrics().getBounds();
                return !window.equals(screen);
            } catch (Exception e) {
                LOG.e(e);
            }
        }
        return true;
    }

    /**
     * What the system's bars take while they are up. Up to Android 10 the room of a bar that
     * has been put away goes on being reported - the page is laid out stable - so there it is
     * the flags it was put away with that are asked. Beside another app the bars stay up.
     */
    private static Insets barsShown(Activity a, WindowInsetsCompat windowInsets) {
        Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
        if (a == null || Build.VERSION.SDK_INT >= Build.VERSION_CODES.R || a.isInMultiWindowMode()) {
            return bars;
        }
        boolean statusAway = statusBarHidden;
        boolean navigationAway = navigationBarHidden;
        return Insets.of(navigationAway ? 0 : bars.left,
                         statusAway ? 0 : bars.top,
                         navigationAway ? 0 : bars.right,
                         navigationAway ? 0 : bars.bottom);
    }

    public static void doRotation(final Activity a) {
        try {
            // LOG.d("isSystemAutoRotation isSystemAutoRotation",
            // Dips.isSystemAutoRotation(a));
            // LOG.d("isSystemAutoRotation geUserRotation", Dips.geUserRotation(a));
            a.setRequestedOrientation(AppState.get().orientation);
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public static void doContextMenu(Activity a) {
        PackageManager pm = a.getApplicationContext().getPackageManager();
        ComponentName
                compName =
                new ComponentName(a.getPackageName(), "com.foobnix.zipmanager.SendReceiveActivityAlias");
        if (AppState.get().isMenuIntegration) {
            pm.setComponentEnabledSetting(compName, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
            LOG.d("COMPONENT_ENABLED_STATE_ENABLED");
        } else {
            pm.setComponentEnabledSetting(compName, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
            LOG.d("COMPONENT_ENABLED_STATE_DISABLED");
        }

    }

    public boolean isPasswordProtected() {
        try {
            return TxtUtils.isNotEmpty(activity.getIntent().getStringExtra(EXTRA_PASSWORD));
        } catch (Exception e) {
            return false;
        }
    }

    public synchronized void runTimer(int timeout, Runnable run) {
        this.timeout = timeout;
        this.timerTask = run;
        stopTimer();
        if (handler != null) {
            handler.post(timer);
        }
    }

    public void stopTimer() {
        if (handler != null) {
            handler.removeCallbacks(timer);
        }

    }

    public abstract void onGoToPage(int page);

    public abstract void onSrollLeft();

    public abstract void onSrollRight();

    public abstract void onScrollUp();

    public abstract void onScrollDown();

    public abstract void onNextPage(boolean animate);

    public abstract void onPrevPage(boolean animate);

    public abstract void onNextScreen(boolean animate);

    public abstract void onPrevScreen(boolean animate);

    public abstract void onZoomInc();

    public abstract void onZoomDec();

    public abstract void onZoomInOut(int x, int y);

    public abstract void onCloseActivityAdnShowInterstial();

    public abstract void onCloseActivityFinal(Runnable run);

    public abstract void onNightMode();

    public abstract void onCrop();

    public abstract boolean hasPDFAnnotations();

    public abstract void onFullScreen();

    public abstract int getCurentPage();

    public abstract int getCurentPageFirst1();

    public abstract int getPageCount();

    public abstract void onScrollY(int value);

    public abstract void onScrollYPercent(float value);

    public abstract void onAutoScroll();

    public abstract void clearSelectedText();

    public abstract void saveChanges(List<PointF> points, int color);

    public abstract void deleteAnnotation(long pageHander, int page, int index);

    /** The annotation of the document picked out on the page, which the drawing panel can erase. */
    public Annotation selectedAnnotation;

    /**
     * Picks out the annotation of the document under a point on screen, or lets go of the one
     * picked out when there is none there.
     *
     * @return the annotation now picked out, or null
     */
    public Annotation selectAnnotationAt(float x, float y) {
        return null;
    }

    /** Lets go of the annotation picked out, if any, and shows the page without the mark. */
    public void clearAnnotationSelection() {
        selectedAnnotation = null;
    }

    /** Where the annotation picked out stands on screen, for it to be taken and moved; or null. */
    public RectF selectedAnnotationOnScreen() {
        return null;
    }

    /** Moves the drawing picked out by as far as it was dragged on screen, and lets go of it. */
    public void moveSelectedAnnotation(float dx, float dy) {
        clearAnnotationSelection();
    }

    /**
     * How many screen pixels one unit of the page under the point is, as it is shown now: what
     * a line as wide as the pen keeps it (in page units) is wide on screen. 0 when not known.
     */
    public float pageUnitOnScreen(float x, float y) {
        return 0;
    }

    /**
     * Gives the drawing picked out a colour (unless null) and the pen's width in page units
     * (when above 0); it stays picked out, to change the other too.
     */
    public void styleSelectedAnnotation(Integer color, float width) {
    }

    /**
     * The annotations the selection tool has picked out together, each with where it stood on
     * screen when picked, to be erased at once. The page does not move meanwhile: the drawing
     * layer over it takes the finger while a tool is picked.
     */
    public final List<Pair<Annotation, RectF>> pickedAnnotations = new ArrayList<>();

    /**
     * Whether the selection tool takes an annotation: drawings, marks on words and notes, not
     * the links and form fields a page lists with them.
     */
    public static boolean isPickable(Annotation annotation) {
        return annotation != null && annotation.type != AnnotationType.LINK
                && annotation.type != AnnotationType.POPUP && annotation.type != AnnotationType.WIDGET;
    }

    /** The annotations a box on screen reaches, each with where it stands on screen. */
    public List<Pair<Annotation, RectF>> annotationsIn(RectF screen) {
        return new ArrayList<>();
    }

    /** Erases the annotations picked out together, and lets go of them. */
    public void deletePickedAnnotations() {
        final List<Annotation> annotations = new ArrayList<>();
        for (Pair<Annotation, RectF> picked : pickedAnnotations) {
            annotations.add(picked.first);
        }
        pickedAnnotations.clear();
        if (!annotations.isEmpty()) {
            deleteAnnotations(annotations);
            saveAnnotationsToFile();
        }
    }

    /** Erases several annotations of the document at once. */
    public void deleteAnnotations(List<Annotation> annotations) {
    }

    /**
     * Annotations by the page they are on, from 1, each page's indexes highest first: an
     * annotation erased moves down those after it on its page.
     */
    public static Map<Integer, List<Integer>> indexesByPage(List<Annotation> annotations) {
        final Map<Integer, List<Integer>> byPage = new TreeMap<>();
        for (Annotation a : annotations) {
            List<Integer> indexes = byPage.get(a.getPage());
            if (indexes == null) {
                indexes = new ArrayList<>();
                byPage.put(a.getPage(), indexes);
            }
            if (!indexes.contains(a.getIndex())) {
                indexes.add(a.getIndex());
            }
        }
        for (List<Integer> indexes : byPage.values()) {
            Collections.sort(indexes, Collections.reverseOrder());
        }
        return byPage;
    }

    /** Erases the annotation picked out from the document, and lets go of it. */
    public void deleteSelectedAnnotation() {
        final Annotation annotation = selectedAnnotation;
        clearAnnotationSelection();
        if (annotation != null) {
            deleteAnnotation(annotation.getPageHandler(), annotation.getPage(), annotation.getIndex());
            saveAnnotationsToFile();
        }
    }

    public abstract void underlineText(int color, float width, AnnotationType type);

    public abstract void getOutline(ResultResponse<List<OutlineLinkWrapper>> outline, boolean forse);

    public abstract String getFootNote(String text, String chapter);

    /**
     * The footnote a tapped link leads to, as "[1]", when the word it was tapped on ends in the
     * number of one, else null: any other link just goes to its page.
     */
    public String getTappedNote(String word) {
        final String label = TxtUtils.getNoteLabel(word);
        if (label == null || !isTextFormat()) {
            return null;
        }
        try {
            return TxtUtils.isNotEmpty(getFootNote(label, getCurrentChapterFile())) ? label : null;
        } catch (Exception e) {
            LOG.e(e);
            return null;
        }
    }

    public abstract List<String> getMediaAttachments();

    public abstract PageUrl getPageUrl(int page);

    public abstract void saveAnnotationsToFile();

    public abstract int getBookWidth();

    public abstract int getBookHeight();

    public void saveSettings() {

    }

    public float getPercentage() {
        return MyMath.percent(getCurentPageFirst1(), getPageCount());
    }

    /**
     * In a debuggable build, the reading mode's name in the bottom bar is followed by the engine
     * that lays the book out - [MuPDF], [HTML+JS], [PDFium], [libtiff] - to tell at a glance which one is
     * at work, as the engine asked for can fall back to MuPDF. Once the book is open, and again
     * on every update, so the name is kept whatever rewrote it meanwhile.
     */
    public static void showEngineInDebug(TextView modeName, DocumentController dc) {
        if (modeName == null || dc == null || dc.getActivity() == null
                || (dc.getActivity().getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) {
            return;
        }
        String engine = dc.getEngineName();
        if (engine == null) {
            return;
        }
        String text = modeName.getText().toString().replaceAll(" \\[[^\\]]*\\]$", "");
        modeName.setText(text + " [" + engine + "]");
    }

    /**
     * The place TTS goes on from is its own until the reader moves. Play in the notification has
     * no reader to ask, so while TTS is quiet the reader keeps that place, and the page size it
     * is laid out at, on the page on screen.
     */
    public void syncTtsPlace() {
        if (TTSEngine.get().isPlaying() || getCodecDocument() == null) {
            return;
        }
        AppSP.get().lastBookPage = getCurentPageFirst1() - 1;
        AppSP.get().lastBookPageCount = getPageCount();
        AppSP.get().lastBookWidth = getBookWidth();
        AppSP.get().lastBookHeight = getBookHeight();
    }

    /** The engine that laid this book out, or null while no document is open. */
    public String getEngineName() {
        CodecDocument doc = getCodecDocument();
        if (doc == null) {
            return null;
        }
        if (doc instanceof FoliateDocument) {
            return "HTML+JS";
        }
        if (doc instanceof PdfiumDocument) {
            return "PDFium";
        }
        if (doc instanceof DjvuDocument) {
            return "DjVu";
        }
        if (doc instanceof ComicDocument) {
            return "Comic";
        }
        if (doc instanceof TiffDocument) {
            return "libtiff";
        }
        return "MuPDF";
    }

    public CodecDocument getCodecDocument() {
        return null;
    }

    public String getBookmarkText() {
        try {
            CodecDocument doc = getCodecDocument();
            return doc != null && !AppSP.get().isCut ? doc.getBookmarkText(getCurentPageFirst1()) : null;
        } catch (Exception e) {
            LOG.e(e);
            return null;
        }
    }

    /** The exact place the reader is, when the engine can name one; null otherwise. */
    public String getLocation() {
        try {
            CodecDocument doc = getCodecDocument();
            return doc != null ? doc.getLocation(getCurentPageFirst1()) : null;
        } catch (Exception e) {
            LOG.e(e);
            return null;
        }
    }

    /**
     * The page a saved location names, or -1.
     *
     * A location written by one engine means nothing to another - a CFI from foliate-js is not
     * something MuPDF can resolve - and the engine says so rather than guessing, which is why the
     * percentage is always saved beside it.
     */
    public int findLocationPage(String location) {
        try {
            CodecDocument doc = getCodecDocument();
            if (doc != null && TxtUtils.isNotEmpty(location)) {
                return doc.findLocationPage(location);
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return -1;
    }

    /**
     * Whether a mark on this book belongs inside the document itself.
     *
     * A PDF has carried its own annotations since long before this, and keeps doing so - another
     * reader opening the file sees them. Everything else has nowhere inside the file to put one,
     * so Librera keeps it: see {@link com.foobnix.model.AppAnnotation}. Two PDFs fall back to
     * Librera's store as well - one with nothing to write the annotation with (no MuPDF, and
     * PDFium's own annotations not to be had), and one that is encrypted, which is not a file to
     * be rewriting.
     */
    public boolean isAnnotationsInsideDocument() {
        try {
            return (Engines.IS_MUPDF || AppState.get().getPdfEngine() == AppState.PDF_ENGINE_PDFIUM && PdfiumAnnots.isAvailable())
                    && BookType.PDF.is(getCurrentBook().getPath())
                    && !isPasswordProtected();
        } catch (Exception e) {
            LOG.e(e);
            return false;
        }
    }

    /** Writes the annotations changed in the open document into the file at a path. */
    public interface AnnotationsSaver {
        void save(String path, Runnable done);
    }

    /**
     * Writes the annotations drawn into a PDF before the book closes: straight away when they
     * are saved automatically, otherwise after asking - into the book itself or, renamed, into a
     * copy of it. Scroll and paged mode both close through here once they have changes.
     */
    /** Writes the annotations changed in the open PDF into the file at a path, then runs done. */
    public void saveAnnotations(final String path, final Runnable done) {
        done.run();
    }

    /**
     * Opens the book again, as {@link #restartActivity()}, writing - or asking about - the
     * strokes drawn on a PDF first: the reader opened anew would not have them.
     */
    public void restartWithAnnotationsSaved() {
        if (hasPDFAnnotations()) {
            saveAnnotationsAndClose(this::saveAnnotations, this::restartActivity);
        } else {
            restartActivity();
        }
    }

    /**
     * Closes the book, as {@link #onCloseActivityFinal(Runnable)}, writing - or asking about -
     * the strokes drawn on a PDF first: whatever opens next - the book in another mode, another
     * book, the book in another app - would not have them.
     */
    public void closeWithAnnotationsSaved(final Runnable run) {
        if (hasPDFAnnotations()) {
            saveAnnotationsAndClose(this::saveAnnotations, () -> onCloseActivityFinal(run));
        } else {
            onCloseActivityFinal(run);
        }
    }

    public void saveAnnotationsAndClose(final AnnotationsSaver saver, final Runnable close) {
        saveAnnotationsThen(saver, file -> {
            close.run();
            return false;
        });
    }

    /**
     * Runs then with the book's file holding the annotations drawn, as {@link
     * AppState#annotationsSaveMode} says: written, asked about, or left out. The book stays open,
     * so sending it sends what is on screen. then gets the file written - the copy, when it was
     * saved under another name - or the book as it was.
     */
    public void withAnnotationsSaved(final ResultResponse<File> then) {
        if (hasPDFAnnotations()) {
            saveAnnotationsThen(this::saveAnnotations, then);
        } else {
            then.onResultRecive(getCurrentBook());
        }
    }

    private void saveAnnotationsThen(final AnnotationsSaver saver, final ResultResponse<File> then) {
        final File book = getCurrentBook();
        final StringBuilder path = new StringBuilder(getCurrentBook().getAbsolutePath());
        final Runnable save = new Runnable() {
            @Override
            public void run() {
                final MyProgressDialog progress = MyProgressDialog.show(getActivity(), getActivity().getString(R.string.saving_));
                progress.setCancelable(false);
                progress.show();
                saver.save(path.toString(), new Runnable() {

                    @Override
                    public void run() {
                        LOG.d("saveAnnotations return 1");
                        progress.dismiss();
                        LOG.d("saveAnnotations return 2");
                        then.onResultRecive(new File(path.toString()));
                    }
                });
            }
        };

        final int mode = AppState.get().annotationsSaveMode;
        if (mode == AppState.ANNOTATIONS_SAVE_AUTO) {
            save.run();
            return;
        }
        if (mode == AppState.ANNOTATIONS_DONT_SAVE) {
            then.onResultRecive(book);
            return;
        }

        final AlertDialog.Builder builder = new AlertDialog.Builder(getActivity());
        builder.setTitle(R.string.save_changes);

        builder.setMessage(getCurrentBook().getAbsolutePath());
        builder.setPositiveButton(R.string.yes, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int id) {
                if (!path.toString().equals(getCurrentBook().getAbsolutePath())) {
                    LOG.d("Save TO new file", path.toString());
                    File newBook = new File(path.toString());
                    try {
                        // Never over another file: the name was free when it was chosen
                        if (!newBook.createNewFile()) {
                            throw new IOException(activity.getString(R.string.the_file_already_exists_));
                        }
                        copy(getCurrentBook(), newBook);

                    } catch (IOException e) {
                        LOG.e(e);
                        Toast.makeText(activity, e.getMessage(), Toast.LENGTH_SHORT).show();
                        // Nothing is saved yet: the question again, about the book itself
                        path.setLength(0);
                        path.append(book.getAbsolutePath());
                        builder.setMessage(path.toString());
                        builder.show();
                        return;
                    }

                }
                save.run();
            }
        });
        builder.setNegativeButton(R.string.no, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int id) {
                dialog.dismiss();
                then.onResultRecive(book);
            }
        });
        builder.setNeutralButton(R.string.rename, new DialogInterface.OnClickListener() {

            @Override
            public void onClick(DialogInterface dialog, int which) {
                PrefDialogs.selectFileDialog(activity, Arrays.asList(".pdf"), getCurrentBook(), new ResultResponse<String>() {

                    @Override
                    public boolean onResultRecive(String result) {
                        // Another book of that name was deleted, and this one written in its place.
                        // Compared as text: storage that ignores letter case calls BOOK.pdf there too.
                        if (!result.equals(book.getAbsolutePath()) && new File(result).exists()) {
                            Toast.makeText(activity, R.string.the_file_already_exists_, Toast.LENGTH_LONG).show();
                            return true;
                        }

                        path.setLength(0);
                        path.append(result);

                        builder.setMessage(result);
                        builder.show();
                        return false;
                    }
                });

            }
        });
        builder.show();
    }

    public void copy(File src, File dst) throws IOException {
        InputStream in = new FileInputStream(src);
        OutputStream out = new FileOutputStream(dst);

        // Transfer bytes from in to out
        byte[] buf = new byte[1024];
        int len;
        while ((len = in.read(buf)) > 0) {
            out.write(buf, 0, len);
        }
        in.close();
        out.close();
    }

    /**
     * Stores a mark on the words the reader selected, in Librera's own store.
     *
     * The anchor depends on what the engine laying this book out can promise - see
     * {@link com.foobnix.model.AppAnnotation}. Asking for one means asking the engine, so this
     * belongs off the UI thread; the caller already has a thread for it.
     *
     * @param page0 the page the selection is on, 0-based
     * @param rects the selected rectangles, each normalized to the page
     */
    public AppAnnotation createAnnotation(final int page0, final List<RectF> rects, final String text,
                                          final AnnotationType type, final String color) {
        if (rects == null || rects.isEmpty()) {
            return null;
        }
        final AppAnnotation annotation = new AppAnnotation(getCurrentBook().getPath());
        annotation.setType(type);
        annotation.color = color;
        annotation.text = TxtUtils.isNotEmpty(text) ? text.trim() : "";
        annotation.page = page0;
        annotation.p = getPercentage();
        if (isTextFormat()) {
            // Reflowable: the rectangles mean nothing at another font size, so the characters
            // have to be named instead - exactly if the engine can, by the page's text if not.
            final CodecDocument doc = getCodecDocument();
            final String cfi = doc != null ? doc.getLocation(page0 + 1, rects) : null;
            if (TxtUtils.isNotEmpty(cfi)) {
                annotation.cfi = cfi;
            } else if (doc != null) {
                annotation.pt = TxtUtils.nullToEmpty(doc.getBookmarkText(page0 + 1));
            }
        } else {
            annotation.rects = AnnotationsFinder.write(rects);
        }
        AnnotationsData.get().add(annotation);
        AnnotationsFinder.invalidate();
        LOG.d("createAnnotation", annotation);
        return annotation;
    }

    // page is estimated by percent, returns the nearest page (+-10) with the text, else with the page text
    // saved at the position (finds the page after re-layout, font size change), else the page
    public int findBookmarkPage(int page, String text, String pageText) {
        return findBookmarkPage(page, text, pageText, null);
    }

    /**
     * The same, given an exact place to try first.
     *
     * The exact place wins when the engine understands it; otherwise this is what it always was -
     * the page the percentage points at, corrected by searching the saved page text around it.
     */
    public int findBookmarkPage(int page, String text, String pageText, String location) {
        final int exact = findLocationPage(location);
        if (exact > 0) {
            LOG.d("findBookmarkPage by location", exact, "instead of", page);
            return exact;
        }
        try {
            CodecDocument doc = getCodecDocument();
            if (doc != null && (TxtUtils.isNotEmpty(text) || TxtUtils.isNotEmpty(pageText))) {
                int found = doc.findBookmarkPage(page, text, pageText);
                if (found > 0) {
                    return found;
                }
                // Off the main thread the search goes on further out: another device's layout or
                // engine can put the text well past the usual ten pages from its percentage
                if (Looper.myLooper() != Looper.getMainLooper()) {
                    found = doc.findBookmarkPage(page, text, pageText, ReadingPlace.WIDE_RANGE);
                    if (found > 0) {
                        LOG.d("findBookmarkPage wide", page, "->", found);
                        return found;
                    }
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return page;
    }

    public int getBookmarkPage(AppBookmark bookmark) {
        String text = bookmark.text;
        if (getString(R.string.fast_bookmark).equals(text)) {
            text = null; // a label, not text of the page
        }
        return findBookmarkPage(bookmark.getPage(getPageCount()), text, bookmark.pt, bookmark.getLocation());
    }

    /**
     * The page, counted from 1, a saved reading position is on: the page its percentage points
     * at, corrected by its place or page text. Opening the book and coming back to it both ask
     * this, so the two land on the same page.
     */
    public int getSavedPage(AppBook bs) {
        return findBookmarkPage(bs.getCurrentPage(getPageCount()).viewIndex + 1, null, bs.pt, bs.cfi);
    }

    /**
     * Goes to a bookmark. foliate-js finds a place by asking the WebView, which answers on the main
     * thread and refuses to be waited for there: asked from there it gives nothing, and the bookmark
     * lands wherever its percentage does in today's layout.
     */
    public void goToBookmark(final AppBookmark bookmark, final Runnable after) {
        if (!(getCodecDocument() instanceof FoliateDocument)) {
            onGoToPage(getBookmarkPage(bookmark));
            after.run();
            return;
        }
        AppsConfig.executorService.execute(() -> {
            final int page = getBookmarkPage(bookmark);
            activity.runOnUiThread(() -> {
                onGoToPage(page);
                after.run();
            });
        });
    }

    // the book is opened on a bookmark from the library bookmarks, see ExtUtils.showDocumentWithoutDialog2
    public int getBookmarkPage(float percent, String text, String pageText) {
        AppBookmark bookmark = new AppBookmark();
        bookmark.p = percent;
        bookmark.text = text;
        bookmark.pt = pageText;
        return getBookmarkPage(bookmark);
    }

    /**
     * Where the selected text is.
     *
     * @return the page, 0-based, and how many times the text comes before it on that page, or
     *         null with nothing selected
     */
    public int[] getSelectionPlace(final String text) {
        return null;
    }

    /** Draws the pages on screen again, as they are. */
    public void redrawPage() {
    }

    public abstract void updateRendering();

    public void goToPageByTTS() {
        try {
            if (TTSEngine.get().isPlaying()) {

                AppBook bs = SettingsManager.refreshBookSettings(getCurrentBook().getPath());

                if (getCurrentBook().getPath().equals(AppSP.get().lastBookPath)) {
                    onGoToPage(bs.getCurrentPage(getPageCount()).viewIndex + 1);
                    LOG.d("goToPageByTTS", AppSP.get().lastBookPage + 1);
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public abstract void cleanImageMatrix();

    AlertDialog alertDialog;

    public void closeActivity() {
        handler2.removeCallbacksAndMessages(null);
        handler.removeCallbacksAndMessages(null);
    }

    public void saveCurrentPage() {
        AppBook bs = SettingsManager.getBookSettings();
        if (bs != null) {
            bs.updateFromAppState();
            bs.currentPageChanged(getCurentPageFirst1(), getPageCount());

            handler2.removeCallbacks(saveCurrentPageRunnable);
            handler2.postDelayed(saveCurrentPageRunnable, 1000);
        }
    }

    public void saveCurrentPageAsync() {
        // int page = PageUrl.fakeToReal(currentPage);
        LOG.d("_PAGE", "saveCurrentPage", getCurentPageFirst1(), getPageCount());
        try {
            if (getPageCount() <= 0) {
                LOG.d("_PAGE", "saveCurrentPage skip");
                return;
            }
            AppBook bs = SettingsManager.getBookSettings();
            bs.updateFromAppState();
            if (placeStale(bs) && bs.getCurrentPage(getPageCount()).viewIndex + 1 == getCurentPageFirst1()) {
                // On the main thread the page text and the place are read on a thread of their own
                // and written after: they need the document, whose lock a page being drawn holds -
                // a page MuPDF or PDFium takes minutes over froze the reader ("not responding").
                // foliate answers only off the main thread anyway.
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    savePlaceInBackground(bs, getCurentPageFirst1());
                } else {
                    final float p = bs.p;
                    final float y = bs.y;
                    final String pt = readingText(getCodecDocument(), getCurentPageFirst1(), y);
                    // The exact place, when the engine can name one. It is written beside the
                    // percentage and the page text, never instead of them: another engine, an older
                    // version or another device has to be able to restore the position without it.
                    final String cfi = getLocation();
                    // Not if the main thread turned the page while they were read (issue 1710)
                    if (bs.setPlaceIfStillAt(p, y, pt, cfi)) {
                        anchoredY = y;
                    }
                }
            }
            SharedBooks.save(bs);
            // The row the shelves are drawn from is brought up to the file straight away, so a
            // book closed shows where it was left without waiting for the shelf to be scanned.
            SharedBooks.syncToDbInBackground(bs);

            //AppBook bs = SettingsManager.getBookSettings(getCurrentBook().getPath());
            //bs.updateFromAppState();
            //bs.currentPageChanged(getCurentPageFirst1(), getPageCount());
            //SharedBooks.save(bs);
        } catch (Exception e) {
            LOG.e(e);
        }

    }

    private static final long PLACE_READ_DELAY_MS = 2000;
    private static final ScheduledExecutorService placeReader =
            Executors.newSingleThreadScheduledExecutor(r -> new Thread(r, "@T PlaceRead"));
    private ScheduledFuture<?> placeRead;

    // Read once the page has stood still: a turn, and the next page drawn ahead of it, need the
    // same renderer and are not kept waiting on this. A newer page cancels the read still to come.
    private void savePlaceInBackground(final AppBook bs, final int page) {
        final float p = bs.p;
        final float y = bs.y;
        if (placeRead != null) {
            placeRead.cancel(false);
        }
        placeRead = placeReader.schedule(() -> {
            try {
                final CodecDocument doc = getCodecDocument();
                if (doc == null || bs.p != p || bs.y != y) {
                    return;
                }
                final String pt = readingText(doc, page, y);
                final String cfi = doc.getLocation(page);
                // The page turned or the reader scrolled on meanwhile: a newer read is coming.
                // Checked and written in one step with the page turn (issue 1710): checked
                // apart, a turn landing between the two left the old page's text beside the
                // new page's percentage, and as the text was no longer missing the new page's
                // was never read - the book reopened on the page left behind.
                if ((pt == null && cfi == null) || !bs.setPlaceIfStillAt(p, y, pt, cfi)) {
                    return;
                }
                anchoredY = y;
                SharedBooks.save(bs);
            } catch (Exception e) {
                LOG.e(e);
            }
        }, PLACE_READ_DELAY_MS, TimeUnit.MILLISECONDS);
    }

    /** How far down its page the saved page text was taken; NaN until it has been. */
    private volatile float anchoredY = Float.NaN;

    /**
     * The saved page text no longer says where the reader is: there is none yet, or in the
     * scroll mode the reader has scrolled on down the page since it was taken.
     */
    private boolean placeStale(AppBook bs) {
        if (bs.pt == null) {
            return true;
        }
        return isScrollMode() && !(Math.abs(bs.y - anchoredY) < 0.03f);
    }

    /**
     * The text at the top of what is on screen. In the book mode that is the start of the page;
     * in the scroll mode it is where the reader has scrolled to, which may well be part way down
     * the page - or in the page above, when the page counted as the current one starts lower
     * down the screen. See {@link ReadingPlace}.
     *
     * @param page1 the 1-based current page
     * @param y     how far down it the top of the screen is, a fraction of its height
     */
    public String readingText(CodecDocument doc, int page1, float y) {
        if (doc == null || AppSP.get().isCut) {
            // No page text while the page is cut in two, as getBookmarkText()
            return null;
        }
        if (!isScrollMode() || Math.abs(y) < ReadingPlace.INSIDE_PAGE) {
            return ReadingPlace.shorter(doc.getBookmarkText(page1));
        }
        if (y < 0 && page1 > 1) {
            page1 = page1 - 1;
            y = 1 + y;
        }
        final String text = ReadingPlace.textFrom(ReadingPlace.words(doc, page1 - 1), y);
        if (text == null || text.length() < 20) {
            // Near the foot of the page: the next page's start is what is in view
            final String next = ReadingPlace.shorter(doc.getBookmarkText(page1 + 1));
            if (TxtUtils.isNotEmpty(next)) {
                return next;
            }
        }
        return text != null ? text : ReadingPlace.shorter(doc.getBookmarkText(page1));
    }

    private final Runnable placeSettled = () -> {
        final AppBook bs = SettingsManager.getBookSettings();
        if (bs != null && placeStale(bs)) {
            saveCurrentPageAsync();
        }
    };

    /**
     * The scroll mode moved the book. Once it has stood still for a moment the place is taken
     * again: scrolling within a page turns no page, and nothing else would.
     */
    public void onPositionMoved() {
        if (!isScrollMode()) {
            return;
        }
        handler2.removeCallbacks(placeSettled);
        handler2.postDelayed(placeSettled, 1500);
    }

    public boolean isBookMode() {
        return AppSP.get().readingMode == AppState.READING_MODE_BOOK;
    }

    public boolean isScrollMode() {
        return AppSP.get().readingMode == AppState.READING_MODE_SCROLL;
    }

    public boolean isMusicianMode() {
        return AppSP.get().readingMode == AppState.READING_MODE_MUSICIAN;
    }

    /**
     * Writes the position the moment the reader leaves the screen - locked, sent to the
     * background, or closed.
     *
     * Nothing was written on pause: a page turned only queued a write a second later, so a
     * phone locked straight after a page turn kept the new page only in memory, for a process
     * the system may kill in the background before it ever comes back to the front.
     */
    public void saveCurrentPageOnPause() {
        handler2.removeCallbacks(saveCurrentPageRunnable);
        if (activity.isFinishing()) {
            // The document may already be closed, so its text cannot be asked for: what is in
            // memory - the page, kept up to date on every page turn - is what is written.
            final AppBook bs = SettingsManager.getBookSettings();
            if (bs != null && bs.pt == null) {
                // Closed within moments of a page turn, before the page's text was read: without
                // it another device has only the percentage, which on its layout can be pages
                // away. MuPDF gives it here or gives up within a moment, never blocking;
                // foliate gives nothing on this thread.
                try {
                    final CodecDocument doc = getCodecDocument();
                    if (doc != null && !doc.isRecycled() && !AppSP.get().isCut) {
                        bs.pt = ReadingPlace.shorter(doc.getBookmarkText(getCurentPageFirst1()));
                    }
                } catch (Exception e) {
                    LOG.e(e);
                }
            }
            SharedBooks.save(bs);
        } else {
            saveCurrentPageAsync();
        }
    }

    public void onResume() {
        resetReadTimer();

        try {
            if (getPageCount() != 0) {
                final AppBook held = SettingsManager.getBookSettings();
                final AppBook bs = SettingsManager.refreshBookSettings(getCurrentBook().getPath());
                // Both pages counted from 1. The book mode's getCurentPage() counts from 0, so it
                // never equalled the saved page, and every return to the front searched the
                // page text and turned the page, on the main thread, even with nothing to do.
                final int onScreen = getCurentPageFirst1();
                final int estimated = bs.getCurrentPage(getPageCount()).viewIndex + 1;
                // A position from elsewhere - another device, another layout - can point its
                // percentage at the page already open while its text is on the page next to it:
                // a changed record is looked up even then, as opening the book would
                if (onScreen != estimated || !AppBook.samePlace(held, bs)) {
                    // Off the main thread, as on opening: foliate answers nothing on it, and
                    // MuPDF searches only ten pages around the percentage there
                    AppsConfig.executorService.execute(() -> {
                        final CodecDocument doc = getCodecDocument();
                        if (doc == null || doc.isRecycled()) {
                            return;
                        }
                        final int page = getSavedPage(bs);
                        activity.runOnUiThread(() -> {
                            // the page was turned meanwhile (read aloud, by hand): that one stays
                            if (activity.isFinishing() || getCurentPageFirst1() != onScreen) {
                                return;
                            }
                            if (page != onScreen) {
                                LOG.d("onResume page", onScreen, "->", page);
                                onGoToPage(page);
                            }
                        });
                    });
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public FileMeta getBookFileMeta() {
        return AppDB.get().getOrCreate(getCurrentBook().getPath());
    }

    public String getBookFileMetaName() {
        return TxtUtils.getFileMetaBookName(getBookFileMeta());
    }

    public void loadOutline(final ResultResponse<List<OutlineLinkWrapper>> resultTop) {
        getOutline(new ResultResponse<List<OutlineLinkWrapper>>() {

            @Override
            public boolean onResultRecive(List<OutlineLinkWrapper> result) {
                outline = result;
                if (resultTop != null) {
                    resultTop.onResultRecive(result);
                }
                return false;
            }
        }, false);
    }

    public void initAnchor(FrameLayout anchor) {
        this.anchor = anchor;
    }

    public List<OutlineLinkWrapper> getCurrentOutline() {
        return outline;
    }

    public Boolean isEpub3;

    public String getCurrentChapter() {
        return OutlineHelper.getCurrentChapterAsString(this);
    }

    public String getCurrentChapterFile() {
        return OutlineHelper.getCurrentChapterFile(this);
    }

    public boolean isTextFormat() {
        try {
            boolean textFomat = ExtUtils.isTextFomat(getCurrentBook().getPath());
            LOG.d("isTextFormat", getCurrentBook().getPath(), textFomat);
            return textFomat;
        } catch (Exception e) {
            LOG.e(e);
            return false;
        }
    }

    public boolean isVisibleDialog() {
        return anchor != null && anchor.getVisibility() == View.VISIBLE;
    }

    public boolean closeDialogs() {

        if (anchor == null) {
            LOG.d("closeDialogs", "anchor false");
            return false;
        }

        boolean isVisible = anchor.getVisibility() == View.VISIBLE;
        LOG.d("closeDialogs", "isVisible", isVisible);
        if (isVisible) {
            try {
                if (activity.findViewById(R.id.closePopup) != null) {
                    activity.findViewById(R.id.closePopup).performClick();
                }
                anchor.setVisibility(View.GONE);
                LOG.d("closeDialogs", "performClick");
            } catch (Exception e) {
                LOG.e(e);
            }
            clearSelectedText();
        }
        return isVisible;
    }

    public abstract boolean isCropCurrentBook();

    public float getOffsetX() {
        return -1;
    }

    public float getOffsetY() {
        return -1;
    }

    public void onGoToPage(final int page, final float offsetX, final float offsetY) {

    }

    public void addRecent(final String path) {
        // The list is a file written whole, and the widgets and shortcuts follow it: not on the
        // main thread, where it froze the book's opening (ANR, 10.2.51). On the thread the strip
        // of covers is read on, so it finds the book already there
        AppsConfig.executorServiceSingle.execute(() -> AppDB.get().addRecent(path));
        // BookmarksData.get().addRecent(uri);
    }

    public void onClickTop() {

    }

    public String getString(int resId) {
        try {
            return activity.getString(resId);
        }catch (Exception e){
            return  "";
        }
    }

    public void onLinkHistory() {
        if (!getLinkHistory().isEmpty()) {
            final int last = getLinkHistory().removeLast();
            onScrollY(last);
            LOG.d("onLinkHistory", last);

        }
    }

    public void restartActivity() {
        // A settings panel restarts the reader when it closes with a setting changed, and a
        // reader being torn down closes its panels. By then the next reader is open on the shared
        // document, and clearing it here leaves that reader on a recycled one, with no contents
        // and no search, while its pages go on drawing from the copy they open for themselves.
        if (activity.isFinishing()) {
            return;
        }
        //IMG.clearMemoryCache();
        saveAppState();
        TTSEngine.get().stop();

        Views.handler.post(new Runnable() {

            @Override
            public void run() {
                if (activity.isFinishing()) {
                    return;
                }
                ImageExtractor.closeInBackground(ImageExtractor::clearCodeDocument);
                activity.finish();
                // The same book opened again for a setting - the font size - stays where it was
                final Intent intent = activity.getIntent();
                intent.putExtra(EXTRA_REOPENED, true);
                activity.startActivity(intent);
            }
        });
    }

    /**
     * Whether the book goes to page 1 as it opens: with the setting on, when the reader opens it,
     * and not when it is opened again from the reader - for a setting changed in it, the font
     * size, or for the other reading mode - which kept those and lost the place.
     */
    /** Set by a switch of the reading mode: the next reader opened is the same book again. */
    private static volatile boolean reopenNext;

    /** The next reader opened shows the book that is open now: a switch of the reading mode. */
    public static void reopenNext() {
        reopenNext = true;
    }

    /** Marks the intent of a reader opened as {@link #reopenNext()} asked, once. */
    public static void markReopened(Intent intent) {
        if (reopenNext) {
            reopenNext = false;
            intent.putExtra(EXTRA_REOPENED, true);
        }
    }

        public static boolean openOnPage1(Activity a) {
        if (!AppState.get().isAlwaysOpenOnPage1) {
            return false;
        }
        return a == null || a.getIntent() == null || !a.getIntent().getBooleanExtra(EXTRA_REOPENED, false);
    }

        public void saveAppState() {
        AppBook bs = SettingsManager.getBookSettings();
        bs.updateFromAppState();
        SharedBooks.save(bs);

        AppProfile.save(activity);
    }

    public void onLeftPress() {
        if (AppState.get().tapZoneLeft == AppState.TAP_DO_NOTHING) {
            return;
        }
        if (AppState.get().tapZoneLeft == AppState.TAP_PREV_PAGE) {
            ui.prevChose(false);
        } else {
            ui.nextChose(false);
        }
    }

    public void onTopPress() {
        if (AppState.get().tapZoneTop == AppState.TAP_DO_NOTHING) {
            return;
        }
        if (AppState.get().tapZoneTop == AppState.TAP_PREV_PAGE) {
            ui.prevChose(false);
        } else {
            ui.nextChose(false);
        }
    }

    public void onBottomPress() {
        if (AppState.get().tapZoneBottom == AppState.TAP_DO_NOTHING) {
            return;
        }
        if (AppState.get().tapZoneBottom == AppState.TAP_NEXT_PAGE) {
            ui.nextChose(false);
        } else {
            ui.prevChose(false);
        }
    }

    public void onRightPress() {
        if (AppState.get().tapZoneRight == AppState.TAP_DO_NOTHING) {
            return;
        }
        if (AppState.get().tapZoneRight == AppState.TAP_NEXT_PAGE) {
            ui.nextChose(false);
        } else {
            ui.prevChose(false);
        }
    }

    public void onLeftPressAnimate() {
        ui.prevChose(true);
    }

    public void onRightPressAnimate() {
        ui.nextChose(true);
    }

    public void showAnnotation(Annotation annotation) {
        if (TxtUtils.isNotEmpty(annotation.text)) {
            Dialogs.showTextDialog(activity, annotation.text);
        }
        //Toast.makeText(activity, "" + annotation.text, Toast.LENGTH_SHORT).show();
    }

    public void onSingleTap() {
        ui.onSingleTap();
    }

    /** Shows the book's panels, or puts them away, as a tap in the middle of the page does. */
    public void togglePanels() {
        if (ui != null) {
            ui.doShowHideWrapperControlls();
        }
    }

    public void onDoubleTap(int x, int y) {
        ui.doDoubleTap(x, y);
    }

    public abstract String getTextForPage(int page);

    public abstract String getPageHtml();

    public abstract List<PageLink> getLinksForPage(int page);

    public void onAnnotationTap(long pageHander, int page, int index) {
        deleteAnnotation(pageHander, page, index);
        showEditDialogIfNeed();
        saveAnnotationsToFile();
    }

    /** Removes one of Librera's own marks, the way tapping a PDF annotation removes that. */
    public void removeAnnotation(final AppAnnotation annotation) {
        if (annotation == null) {
            return;
        }
        AnnotationsData.get().remove(annotation);
        AnnotationsFinder.invalidate();
        updateShownMark(annotation, null);
        LOG.d("removeAnnotation", annotation);
    }

    /** After a mark's colour or kind was changed away from the page: the pages show it so. */
    public void markChanged(final AppAnnotation annotation) {
        if (annotation == null) {
            return;
        }
        AnnotationsFinder.invalidate();
        updateShownMark(annotation, annotation);
    }

    /**
     * Puts a changed mark on the pages already showing it, or with null takes a removed one off,
     * and draws them again.
     *
     * A page works out its marks once, when it is decoded, and keeps them: a mark removed or
     * changed from the list of bookmarks, away from the page, stayed drawn as it was until the
     * page was decoded again.
     */
    protected void updateShownMark(final AppAnnotation annotation, final AppAnnotation replacement) {
    }

    /** The marks a page shows, with one replaced or, for null, left out; the same list if absent. */
    protected static List<AnnotationsFinder.Drawn> replaced(final List<AnnotationsFinder.Drawn> marks,
                                                           final AppAnnotation annotation,
                                                           final AppAnnotation replacement) {
        if (marks == null || marks.isEmpty()) {
            return marks;
        }
        boolean found = false;
        final List<AnnotationsFinder.Drawn> result = new ArrayList<AnnotationsFinder.Drawn>(marks.size());
        for (AnnotationsFinder.Drawn mark : marks) {
            if (!annotation.equals(mark.annotation)) {
                result.add(mark);
                continue;
            }
            found = true;
            if (replacement != null) {
                result.add(new AnnotationsFinder.Drawn(replacement, mark.rects));
            }
        }
        return found ? result : marks;
    }

    public void showEditDialogIfNeed() {
        ui.showEditDialogIfNeed();
    }

    public void onLongPress(MotionEvent ev) {
        ui.onLongPress(ev);
    }

    public abstract void doSearch(String text, ResultResponse<Integer> result, int firstPage, int lastPage);

    public Activity getActivity() {
        return activity;
    }

    public void toast(final String text) {
        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }

    public DocumentWrapperUI getUi() {
        return ui;
    }

    public void setUi(final DocumentWrapperUI ui) {
        this.ui = ui;
    }

    public boolean showContent(final ListView contentList) {
        return false;
    }

    public File getCurrentBook() {
        return currentBook;
    }

    public void setCurrentBook(final File currentBook) {
        this.currentBook = currentBook;
        AppSP.get().lastBookPath = currentBook.getPath();
        TempHolder.get().loadingCancelled.set(false);
        LOG.d("setCurrentBook",currentBook);
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(final String title) {
        this.title = title;
    }

    public LinkedList<Integer> getLinkHistory() {
        return linkHistory;
    }

    public void toPageDialog() {

    }

    public abstract void alignDocument();

    public abstract void centerHorizontal();

    public abstract void recyclePage(int page);

    public boolean checkReadingTimer() {
        long timeout = System.currentTimeMillis() - readTimeStart;
        LOG.d("readTimeStart  checkReadingTimer", timeout, TimeUnit.MINUTES.toMillis(AppState.get().remindRestTime));
        boolean
                needToRest =
                AppState.get().remindRestTime != -1 && timeout >= TimeUnit.MINUTES.toMillis(AppState.get().remindRestTime);
        if (alertDialog != null && alertDialog.isShowing()) {
            return needToRest;
        }
        if (needToRest) {
            alertDialog =
                    AlertDialogs.showOkDialog(activity, getString(R.string.remind_msg), R.string.read_a_book, () -> {
                        LOG.d("checkReadingTimer action");
                        resetReadTimer();
                    }, () -> {
                        LOG.d("checkReadingTimer dismiss");
                    });
        }
        return needToRest;

    }

}
