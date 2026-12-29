package org.ebookdroid.ui.viewer;

import static com.foobnix.pdf.info.ExtUtils.finishOtherViewer;

import android.app.ActionBar.LayoutParams;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.KeyEvent;
import android.view.View;
import android.view.MotionEvent;
import android.view.WindowManager;
import android.widget.FrameLayout;

import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.Intents;
import com.foobnix.android.utils.Keyboards;
import com.foobnix.android.utils.LOG;
import com.foobnix.drive.GFile;
import com.foobnix.drive.OpenBookSync;
import com.foobnix.model.AppBook;
import com.foobnix.model.AppProfile;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.TintUtil;
import com.foobnix.pdf.info.Android6;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.PasswordDialog;
import com.foobnix.pdf.info.R;
import com.foobnix.pdf.info.TempBook;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.pdf.info.view.BrightnessHelper;
import com.foobnix.pdf.info.view.LandscapeSplit;
import com.foobnix.pdf.info.wrapper.DocumentController;
import com.foobnix.pdf.info.wrapper.DocumentWrapperUI;
import com.foobnix.pdf.search.activity.HorizontalViewActivity;
import com.foobnix.pdf.search.activity.ViewBinder;
import com.foobnix.pdf.search.view.CloseAppDialog;
import com.foobnix.sys.TempHolder;
import com.foobnix.tts.TTSNotification;
import com.foobnix.ui2.FileMetaCore;
import com.foobnix.ui2.MainTabs2;
import com.foobnix.ui2.MyContextWrapper;
import com.foobnix.ui2.ReaderRemote;

import org.ebookdroid.common.settings.SettingsManager;
import org.ebookdroid.core.DecodeService;
import org.ebookdroid.ui.viewer.viewers.PdfSurfaceView;
import org.emdev.ui.AbstractActionActivity;

public class VerticalViewActivity extends AbstractActionActivity<VerticalViewActivity, ViewerActivityController>
        implements OpenBookSync.Host {

    /** The open book kept in step with the other devices it is read on. */
    private final OpenBookSync openBookSync = new OpenBookSync(this, () -> {
        try {
            return getController() == null ? null : getController().getListener();
        } catch (Exception e) {
            return null;
        }
    });

    @Override public OpenBookSync getOpenBookSync() {
        return openBookSync;
    }

    public static final DisplayMetrics DM = new DisplayMetrics();

    IView view;

    private FrameLayout frameLayout;

    /**
     * Instantiates a new base viewer activity.
     */
    public VerticalViewActivity() {
        super();
    }

    @Override
    protected void onNewIntent(final Intent intent) {
        finishOtherViewer(this, HorizontalViewActivity.class);
        LOG.d("VerticalViewActivity", "onNewIntent");
        if (TTSNotification.ACTION_TTS.equals(intent.getAction())) {
            return;
        }
        if (!intent.filterEquals(getIntent())) {
            finish();
            startActivity(intent);
        }

    }
    @Override
    public void onRewardLoaded() {
        super.onRewardLoaded();
        ViewBinder.hideShowRewardButton(this,findViewById(R.id.showRewardVideo));
    }

    /**
     * {@inheritDoc}
     *
     * @see org.emdev.ui.AbstractActionActivity#createController()
     */
    @Override
    protected ViewerActivityController createController() {
        return new ViewerActivityController(this);
    }

    private Handler handler;
    private String tempBook;

    /**
     * Called when the activity is first created.
     */

    @Override
    public void onCreate(final Bundle savedInstanceState) {
        // Started again with no book, as after the app went down: nothing to show
        if (getIntent() == null || getIntent().getData() == null) {
            super.onCreate(savedInstanceState);
            finish();
            return;
        }
        finishOtherViewer(this, HorizontalViewActivity.class);
        // Another app's book: its copy stays while a reader has it open
        tempBook = getIntent().getData().getPath();
        TempBook.readerOpened(tempBook);
        DocumentController.doRotation(this);
        DocumentController.doContextMenu(this);

        FileMetaCore.checkOrCreateMetaInfo(this);

        if (getIntent().getData() != null) {
            String path = getIntent().getData().getPath();
            final AppBook bs = SettingsManager.getBookSettings(path);
            // AppState.get().setNextScreen(bs.isNextScreen);
            if (bs != null) {
                // AppState.get().l = bs.l;
                AppState.get().autoScrollSpeed = bs.s;
                final boolean isTextFormat = ExtUtils.isTextFomat(bs.path);
                // Restore the per-book reading direction, the same way HorizontalModeController
                // does. Without this the scroll mode keeps whatever direction the previously
                // opened book left behind, so the setting never sticks per book.
                LOG.d("isRTL", "AppBook.rtl", bs.rtl);
                AppSP.get().isRTL = bs.rtl;
                AppSP.get().isCut = isTextFormat ? false : bs.sp; //important!!!
                AppSP.get().isCrop = bs.cp;
                AppSP.get().isDouble = false;
                AppSP.get().isDoubleCoverAlone = false;
                AppSP.get().isLocked = bs.getLock(isTextFormat, AppState.get().lockBooksByDefault);
                TempHolder.get().pageDelta = bs.d;
                if (AppState.get().isCropPDF && !AppSP.get().isCut && !isTextFormat) {
                    AppSP.get().isCrop = true;
                }
            }

            BookCSS.get().detectLang(path);
        }

        getController().beforeCreate(this);

        BrightnessHelper.applyBrigtness(this);

        if (AppState.get().isDayNotInvert) {
            setTheme(R.style.StyledIndicatorsWhite);
        } else {
            setTheme(R.style.StyledIndicatorsBlack);
        }
        TintUtil.applyInkTheme(this);
        super.onCreate(savedInstanceState);

        //FirebaseAnalytics.getInstance(this);

        if (PasswordDialog.isNeedPasswordDialog(this)) {
            return;
        }
        setContentView(R.layout.activity_vertical_view);
        DocumentController.applyEdgeToEdge(this);

//        if (!Android6.canWrite(this)) {
//            Android6.checkPermissions(this, true);
//            return;
//        }

        getController().createWrapper(this);
        frameLayout = (FrameLayout) findViewById(R.id.documentView);

        view = new PdfSurfaceView(getController());

        frameLayout.addView(view.getView());

        getController().afterCreate(this);

        // ADS.activate(this, adView);

        handler = new Handler(Looper.getMainLooper());

        getController().onBookLoaded(new Runnable() {

            @Override
            public void run() {
                handler.postDelayed(new Runnable() {

                    @Override
                    public void run() {
                        isInitPosition = Dips.screenHeight() > Dips.screenWidth();
                        isInitOrientation = AppState.get().orientation;
                    }
                }, 1000);

            }
        });

    }

    @Override
    protected void attachBaseContext(Context context) {
        super.attachBaseContext(MyContextWrapper.wrap(context));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        Android6.onRequestPermissionsResult(this, requestCode, permissions, grantResults);
    }

    @Override
    protected void onResume() {
        super.onResume();
        TempHolder.isReaderOnScreen = true;
        DocumentController.doRotation(this);

        if (AppState.get().fullScreenMode == AppState.FULL_SCREEN_FULLSCREEN) {
            Keyboards.hideNavigation(this);
        }
        getController().onResume();
        openBookSync.onResume();
        if (handler != null) {
            handler.removeCallbacks(closeRunnable);
        }
        if (AppState.get().inactivityTime != -1) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            LOG.d("FLAG clearFlags", "FLAG_KEEP_SCREEN_ON", "add", AppState.get().inactivityTime);
        }

        if (handler != null) {
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (view != null) {
                        view.redrawView();
                    }
                }
            }, 50);
        }

    }

    @Override
    protected void onActivityResult(final int requestCode, final int resultCode, final Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        // The library dialog opens over the reader, and the folder it asks for is handed back
        // here rather than to the main screen. It says nothing about which page to turn to.
        if (MainTabs2.onAddLibraryStorageResult(this, requestCode, resultCode, data, true)) {
            return;
        }
        if (resultCode == RESULT_OK) {
            int
                    page =
                    Math.round(getController().getDocumentModel().getPageCount() * Intents.getFloatAndClear(data,
                            DocumentController.EXTRA_PERCENT));
            getController().getDocumentController().goToPage(page);
        }
    }

    boolean needToRestore = false;

    @Override
    protected void onPause() {
        super.onPause();
        TempHolder.isReaderOnScreen = false;
        LOG.d("onPause", this.getClass());
        getController().onPause();
        try {
            getController().getListener().saveCurrentPageOnPause();
        } catch (Exception e) {
            LOG.e(e);
        }
        needToRestore = AppState.get().isAutoScroll;
        AppState.get().isAutoScroll = false;
        AppProfile.save(this);
        TempHolder.isSeaching = false;
        TempHolder.isActiveSpeedRead.set(false);

        if (handler != null) {
          //  handler.postDelayed(closeRunnable, AppState.APP_CLOSE_AUTOMATIC);
        }
        openBookSync.onPause();
        GFile.runSyncService(this);

    }

    @Override
    protected void onStart() {
        super.onStart();
        // Analytics.onStart(this);
        stopped = false;
        try {
            getController().getDocumentModel().decodeService.restore();
            if (pagesReleased) {
                pagesReleased = false;
                getController().getDocumentController().updateMemorySettings();
            }
        } catch (Exception e) {
            LOG.e(e);
        }

        if (needToRestore) {
            AppState.get().isAutoScroll = true;
            getController().getListener().onAutoScroll();
        }

    }

    @Override
    protected void onStop() {
        try {
            // Google Play counts the bitmaps of a process in the background. The page on screen
            // stays, so coming back from a dictionary does not show it being drawn again.
            getController().getDocumentController().recycleHiddenPages();
            final DecodeService service = getController().getDocumentModel().decodeService;
            stopped = true;
            // Closing a page waits for the one being drawn, which can take many seconds: on the
            // main thread that froze the app as it left the screen (ANR in onStop, 10.2.51)
            new Thread(() -> {
                if (stopped) {
                    service.releasePages();
                }
            }, "@T ReleasePages").start();
            pagesReleased = true;
            getController().getDocumentModel().decodeService.shutdown();
        } catch (Exception e) {
            LOG.e(e);
        }
        super.onStop();
    }

    private boolean pagesReleased;
    /** Whether the reader is off the screen: back on it before its pages were closed, they stay. */
    private volatile boolean stopped;

    Runnable closeRunnable = new Runnable() {

        @Override
        public void run() {
            LOG.d("Close App");
            getController().closeActivityFinal(null);
            MainTabs2.closeApp(VerticalViewActivity.this);
        }
    };

    @Override
    protected void onDestroy() {
        super.onDestroy();
        TempBook.readerClosed(tempBook);
        tempBook = null;
        if (handler != null) {
            handler.removeCallbacksAndMessages(null);
        }

    }

    Dialog rotationDialog;
    Boolean isInitPosition;
    int isInitOrientation;

    @Override
    public void onConfigurationChanged(final Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // The bottom panel's rows side by side on its side, one above the other upright
        LandscapeSplit.footer(this);
        // The reading controls are always there on its side, upright only while speech runs
        if (getController() != null && getController().getWrapperControlls() != null) {
            getController().getWrapperControlls().showTtsControls();
        }
        TempHolder.isActiveSpeedRead.set(false);
        if (isInitPosition == null) {
            return;
        }

        final boolean currentPosition = Dips.screenHeight() > Dips.screenWidth();

        if (ExtUtils.isTextFomat(getIntent()) && isInitOrientation == AppState.get().orientation) {

            if (rotationDialog != null) {
                try {
                    rotationDialog.dismiss();
                } catch (Exception e) {
                    LOG.e(e);
                }
            }

            if (isInitPosition != currentPosition) {
                AlertDialog.Builder dialog = new AlertDialog.Builder(this);
                dialog.setCancelable(false);
                dialog.setMessage(R.string.apply_a_new_screen_orientation_);
                dialog.setPositiveButton(R.string.yes, new AlertDialog.OnClickListener() {

                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        doConfigChange();
                        isInitPosition = currentPosition;
                    }
                });
                rotationDialog = dialog.show();
                rotationDialog.getWindow().setLayout((int) (Dips.screenMinWH() * 0.8f), LayoutParams.WRAP_CONTENT);

            }
        } else {
            doConfigChange();
        }

        isInitOrientation = AppState.get().orientation;
    }

    public void doConfigChange() {
        try {
            if (!getController().getDocumentController().isInitialized()) {
                LOG.d("Skip onConfigurationChanged");
                return;
            }
        } catch (Exception e) {
            LOG.e(e);
            return;
        }

        AppProfile.save(this);

        if (ExtUtils.isTextFomat(getIntent())) {

            //float value = getController().getDocumentModel().getPercentRead();
            //Intents.putFloat(getIntent(),DocumentController.EXTRA_PERCENT, value);

            //LOG.d("READ PERCEnt", value);

            getController().closeActivityFinal(new Runnable() {

                @Override
                public void run() {
                    startActivity(getIntent());
                }
            });

        } else {
            getController().onConfigChanged();

        }
    }

    @Override
    protected void onPostCreate(final Bundle savedInstanceState) {
        super.onPostCreate(savedInstanceState);
        getController().afterPostCreate();
    }

    @Override
    public boolean onGenericMotionEvent(final MotionEvent event) {
        if (Build.VERSION.SDK_INT >= 12) {
            return GenericMotionEvent12.onGenericMotionEvent(event, this);
        }
        return false;
    }

    @Override
    public boolean onKeyLongPress(final int keyCode, final KeyEvent event) {
        // Toast.makeText(this, "onKeyLongPress", Toast.LENGTH_SHORT).show();
        if (CloseAppDialog.checkLongPress(this, event)) {
            CloseAppDialog.showOnLongClickDialog(getController().getActivity(), null, getController().getListener());
            return true;
        }
        return super.onKeyLongPress(keyCode, event);
    }

    @Override
    public void onBackPressedFinishImpl() {
        //getController().closeActivityFinal(null);
        showInterstitial();
    }

    @Override
    public void onBackPressedImpl() {

        if (getController()
                .getWrapperControlls()
                .checkBack(new KeyEvent(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BACK))) {
            return;
        }

        try {
            if (AppState.get().isShowLongBackDialog) {
                CloseAppDialog.showOnLongClickDialog(getController().getActivity(),
                        null,
                        getController().getListener());
            } else {
                //showInterstial();
                getController().getListener().onCloseActivityAdnShowInterstial();
            }
        } catch (Exception e) {
            LOG.e(e);
        }

    }

    private volatile boolean isMyKey = false;
    private ReaderRemote remote;

    /** The remote's keys in this reader: see ReaderRemote. Made once the panels are there. */
    private ReaderRemote remote() {
        if (remote != null) {
            return remote;
        }
        final DocumentWrapperUI ui = getController() == null ? null : getController().getWrapperControlls();
        View page = findViewById(R.id.parentParent);
        if (ui == null || page == null) {
            return null;
        }
        remote = new ReaderRemote(this, page,
                new View[]{findViewById(R.id.titleBar), findViewById(R.id.menuLayout)},
                new View[]{findViewById(R.id.bottomBar)},
                new ReaderRemote.Host() {
                    @Override
                    public boolean arePanelsShown() {
                        return AppState.get().isEditMode;
                    }

                    @Override
                    public void togglePanels() {
                        ui.doShowHideWrapperControlls();
                    }

                    // UP and DOWN scroll this reader, as they always have
                    @Override
                    public boolean nextPage() {
                        return false;
                    }

                    @Override
                    public boolean prevPage() {
                        return false;
                    }
                });
        page.getViewTreeObserver().addOnTouchModeChangeListener(inTouchMode -> {
            if (!inTouchMode && remote != null) {
                remote.focusPage();
            }
        });
        return remote;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        View anchor = findViewById(R.id.anchor);
        if (ReaderRemote.keepFocusIn(anchor, event)) {
            return true;
        }
        ReaderRemote r = remote();
        if (r != null && (anchor == null || anchor.getVisibility() != View.VISIBLE) && r.dispatchKeyEvent(event)) {
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private static boolean isArrow(int keyCode) {
        return keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN;
    }

    @Override
    public boolean onKeyUp(final int keyCode, final KeyEvent event) {
        LOG.d("onKeyUp");
        if (isMyKey) {
            return true;
        }

        if (getController().getWrapperControlls().dispatchKeyEventUp(event)) {
            return true;
        }
        return super.onKeyUp(keyCode, event);
    }

    long keyTimeout = 0;

    @Override
    public boolean onKeyDown(final int keyCode, final KeyEvent event) {
        LOG.d("onKeyDown");
        isMyKey = false;
        // Focus on a panel's button or in a dialog: the arrows move it there, they turn no page
        ReaderRemote r = remote();
        if (isArrow(keyCode) && r != null && !r.isPageFocused()) {
            return super.onKeyDown(keyCode, event);
        }
        int repeatCount = event.getRepeatCount();
        if (repeatCount >= 1 && repeatCount < DocumentController.REPEAT_SKIP_AMOUNT) {
            isMyKey = true;
            return true;
        }

        if (repeatCount == 0 && System.currentTimeMillis() - keyTimeout < 250) {
            LOG.d("onKeyDown timeout", System.currentTimeMillis() - keyTimeout);
            isMyKey = true;
            return true;
        }

        keyTimeout = System.currentTimeMillis();

        if (getController().getWrapperControlls().dispatchKeyEventDown(event)) {
            isMyKey = true;
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onFinishActivity() {
        getController().closeActivityFinal(null);

    }

}
