package com.foobnix.ui2;

import android.annotation.TargetApi;
import android.content.res.Configuration;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.MotionEvent;

import androidx.activity.OnBackPressedCallback;
import androidx.fragment.app.FragmentActivity;

import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.LOG;
import com.foobnix.model.AppState;
import com.foobnix.pdf.info.TintUtil;
import com.foobnix.pdf.info.ADS;
import com.foobnix.pdf.info.AppsConfig;
import com.foobnix.pdf.info.IMG;
import com.foobnix.pdf.info.R;
import com.foobnix.sys.TempHolder;
import com.foobnix.tts.TTSEngine;
import com.foobnix.tts.TTSNotification;
import com.google.android.gms.ads.OnUserEarnedRewardListener;

@TargetApi(Build.VERSION_CODES.JELLY_BEAN)
public abstract class AdsFragmentActivity extends FragmentActivity {

    Handler handler;

    boolean doubleBackToExitPressedOnce = false;

    public abstract void onFinishActivity();

    /**
     * A touch handler that empties a layout while a second finger is down on another of its
     * children leaves the platform's dispatch loop holding a target it has just recycled, and the
     * next step of that loop reads its null child (ViewGroup.resetCancelNextUpFlag). The layout has
     * already let go of its targets by then, so dropping this one event is all it costs.
     */
    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        try {
            return super.dispatchTouchEvent(ev);
        } catch (NullPointerException e) {
            LOG.e(e);
            return true;
        }
    }

    long timeActivityCreated = 0;

    /**
     * The system keeps a saved state across an app update, and it names each Parcelable by class.
     * A build that renamed one (R8 made FragmentManagerState pl0 in 10.2.51) cannot read the
     * other's state: BadParcelableException in onCreate. Read every value now, and start fresh if
     * one fails, instead of crashing on launch.
     */
    @SuppressWarnings("deprecation")
    static boolean isReadable(Bundle bundle, int depth) {
        try {
            for (String key : bundle.keySet()) {
                Object value = bundle.get(key);
                if (value instanceof Bundle && depth < 8 && !isReadable((Bundle) value, depth + 1)) {
                    return false;
                }
            }
            return true;
        } catch (RuntimeException e) {
            LOG.e(e);
            return false;
        }
    }

    @Override
    protected void onCreate(Bundle arg0) {
        if (AppState.get().isSystemThemeColor) {
            AppState.get().appTheme = Dips.isDarkThemeOn() ? AppState.THEME_DARK : AppState.THEME_LIGHT;
        }

        if (AppState.get().appTheme == AppState.THEME_LIGHT || AppState.get().appTheme == AppState.THEME_INK) {
            setTheme(R.style.StyledIndicatorsWhite);
        } else {
            setTheme(R.style.StyledIndicatorsBlack);
        }
        TintUtil.applyInkTheme(this);
        if (arg0 != null && !isReadable(arg0, 0)) {
            arg0.clear();
        }
        super.onCreate(arg0);

        handler = new Handler(Looper.getMainLooper());
        timeActivityCreated = System.currentTimeMillis();

        getOnBackPressedDispatcher().addCallback(new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                onBackPressedAction();
            }
        });
    }

    @Override
    protected void onPostCreate(Bundle savedInstanceState) {
        super.onPostCreate(savedInstanceState);
        FocusRing.install(getWindow());
//           // if (this instanceof HorizontalViewActivity || this instanceof VerticalViewActivity) {
//                ADS.get().loadRewardedAd(this, onRewardLoaded);
//                ADS.get().loadInterstitial(this);
//            //}
//        }
    }

    Runnable onRewardLoaded = new Runnable() {
        @Override
        public void run() {
            onRewardLoaded();
        }
    };

    public void onRewardLoaded() {

    }

    public void showRewardVideo(OnUserEarnedRewardListener listener) {
        if (AppsConfig.isShowAdsInApp(this)) {
            ADS.get().showRewardedAd(this, listener);
        }
    }

    public boolean isRewardLoaded() {
        return ADS.get().isRewardsLoaded();
    }

    public boolean isRewardActivated() {
        if (!AppsConfig.isShowAdsInApp(this)) {
            return true;
        }
        return ADS.get().isRewardActivated();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (AppsConfig.isShowAdsInApp(this) ) {

            if (this instanceof MainTabs2) {
                ADS.get().onResumeBanner(this);
            }

            ADS.get().loadRewardedAd(this, onRewardLoaded);
            ADS.get().loadInterstitial(this);

        } else if (this instanceof MainTabs2) {
            // The Pro version was installed while the banner stood here
            ADS.get().onDestroyBanner();
        }

    }

    @Override
    protected void onPause() {
        super.onPause();
        if (this instanceof MainTabs2) {
            ADS.get().onPauseBanner();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

    }

    protected void onDestroyBanner() {
        ADS.get().onDestroyBanner();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // The library and the readers turn themselves, in a context made for the app's language:
        // without this they go on measuring - dialogs, panels - as on the screen they opened on
        MyContextWrapper.onConfigurationChanged(this, newConfig);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        LOG.d("AdsFragmentActivity onSaveInstanceState before", outState);

        if (outState != null) {
            outState.clear();
        }
        LOG.d("AdsFragmentActivity onSaveInstanceState after", outState);
        super.onSaveInstanceState(outState);

    }

    @Override
    protected void onRestoreInstanceState(Bundle savedInstanceState) {
        LOG.d("AdsFragmentActivity onRestoreInstanceState before", savedInstanceState);

        if (savedInstanceState != null) {
            savedInstanceState.clear();
        }
        LOG.d("AdsFragmentActivity onRestoreInstanceState after", savedInstanceState);

        super.onRestoreInstanceState(savedInstanceState);
    }

    public void showInterstitial() {
        TempHolder.get().loadingCancelled.set(true);
        IMG.pauseRequests(this);
        TTSNotification.hideNotification();
        TTSEngine.get().shutdown();
//        if (ADS.secondsRemain(timeActivityCreated) > FULL_SCREEN_TIMEOUT_SEC) {
//
//        } else {
//            LOG.d("ADS1 showInterstitial skip",ADS.secondsRemain(timeActivityCreated));
//        }
        ADS.get().showInterstitial(this);
        onFinishActivity();
    }

    public void showInterstitialNoFinish() {
        if (AppsConfig.isShowAdsInApp(this)) {
            ADS.get().showInterstitial(this);
        }
    }

    public void onBackPressedAction() {

        LOG.d("onBackPressed", "doubleBackToExitPressedOnce", doubleBackToExitPressedOnce);
        // A reader takes each Back on its own: a dialog closed, a link gone back from, the book
        // closed. The flag below was set there too and never cleared, so from the second Back on
        // the book closed, whatever the first had done - over open dialogs and link history
        if (!(this instanceof MainTabs2)) {
            onBackPressedImpl();
            return;
        }
        if (doubleBackToExitPressedOnce) {
            handler.removeCallbacksAndMessages(null);
            onBackPressedFinishImpl();
            return;
        }
        this.doubleBackToExitPressedOnce = true;

        if (handler != null) {
            handler.postDelayed(() -> {
                doubleBackToExitPressedOnce = false;
                LOG.d("onBackPressed", "timer", doubleBackToExitPressedOnce);
                onBackPressedImpl();
            }, 500);
        }
    }

    public abstract void onBackPressedImpl();

    public abstract void onBackPressedFinishImpl();
}
