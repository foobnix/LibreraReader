package com.foobnix.pdf.info;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.ConcatAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.foobnix.LibreraApp;
import com.foobnix.android.utils.Apps;
import com.foobnix.android.utils.Dips;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.Views;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.google.android.gms.ads.AdListener;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.AdSize;
import com.google.android.gms.ads.AdView;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.RequestConfiguration;
import com.google.android.gms.ads.initialization.InitializationStatus;
import com.google.android.gms.ads.initialization.OnInitializationCompleteListener;
import com.google.android.gms.ads.OnUserEarnedRewardListener;
import com.google.android.gms.ads.interstitial.InterstitialAd;
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;
import com.google.android.gms.ads.rewarded.RewardedAd;
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public class ADS {
    //public static int FULL_SCREEN_TIMEOUT_SEC = 15;
    public static int ADS_LIVE_SEC = 60 * 60;//60 min
    public static int INTERSTITIAL_DELAY_SEC = 60 * 5;//4 min

    public static int REWARDS_HOURS_IN_SECONDS = 3 * 60 * 60;//3 hours

    private InterstitialAd interstitialAd;
    private RewardedAd rewardedAd;

    private AdView adView;

    private final static ADS instance = new ADS();

    public static synchronized ADS get() {
        return instance;
    }

    private ADS() {

    }

    /**
     * The last request of each kind of ad waiting for the ads library to start: the first screen
     * resumes more than once meanwhile. Null once it has started. Under {@link #startLock}.
     */
    private static Map<String, Runnable> waiting = new LinkedHashMap<>();
    private static boolean starting;
    private static final Object startLock = new Object();

    /**
     * Starts the ads library as the app starts, on a thread of its own: it is loaded out of Google
     * Play services, and a phone slow to answer kept the app from showing its first screen
     * (ANR in LibreraApp.onCreate, 10.2.51).
     */
    public static void start(final Context c) {
        new Thread(() -> {
            try {
                if (AppsConfig.isShowAdsInApp(c)) {
                    initialize(c);
                }
            } catch (Exception e) {
                LOG.e(e);
            }
        }, "@T ADS start").start();
    }

    private static void initialize(final Context c) {
        synchronized (startLock) {
            if (starting) {
                return;
            }
            starting = true;
        }
        try {
            LOG.d("ADS1", "MobileAds.initialize", "test device", AppsConfig.IS_TEST_DEVICE);
            MobileAds.initialize(c, new OnInitializationCompleteListener() {
                @Override public void onInitializationComplete(@NonNull InitializationStatus status) {
                    LOG.d("ADS1", "ads-complete");
                }
            });
        } catch (Exception e) {
            LOG.e(e);
        }
        final Map<String, Runnable> ready;
        synchronized (startLock) {
            ready = waiting;
            waiting = null;
        }
        for (Runnable task : ready.values()) {
            Views.handler.post(task);
        }
    }

    private static Boolean testAdsSet;

    /** A developer's phone, or any with "Testing books" on in the Favorites menu, is given test ads. */
    public static boolean isTestAds() {
        return AppsConfig.IS_TEST_DEVICE || AppState.get().isShowTestBooks;
    }

    /**
     * Tells the ads library whether this device is a test one, when that has changed. Before each
     * ad is asked for and not once as the app starts: the setting is the profile's, which is read
     * later, and it can be switched at any time.
     */
    static void applyTestAds() {
        final boolean test = isTestAds();
        if (testAdsSet != null && testAdsSet == test) {
            return;
        }
        final List<String> devices = new ArrayList<>();
        if (test) {
            devices.addAll(AppsConfig.testDevices);
            devices.add(getByTestID(LibreraApp.context));
        }
        MobileAds.setRequestConfiguration(new RequestConfiguration.Builder().setTestDeviceIds(devices).build());
        testAdsSet = test;
        LOG.d("ADS1", "test ads", test, devices);
    }

    /** "Testing books" was switched: the ads already loaded are of the other kind, new ones are asked for. */
    public void onTestAdsChanged(final Activity a) {
        interstitialAd = null;
        rewardedAd = null;
        if (AppsConfig.isShowAdsInApp(a)) {
            showBanner(a);
            loadRewardedAd(a, null);
            loadInterstitial(a);
        }
    }

    /**
     * Whether an ad may be asked for now. If the library has not started yet the request is made
     * again, on the main thread, once it has - and it is started here when nothing did it before:
     * the app may have started while no ads were to be shown.
     */
    static boolean isStarted(final String kind, final Runnable again) {
        synchronized (startLock) {
            if (waiting == null) {
                return true;
            }
            waiting.put(kind, again);
            if (starting) {
                return false;
            }
        }
        new Thread(() -> initialize(LibreraApp.context), "@T ADS start").start();
        return false;
    }

    public static long secondsRemain(long time) {
        return TimeUnit.MILLISECONDS.toSeconds(System.currentTimeMillis() - time);

    }

    public static void hideAdsTemp(Activity a) {
    }

    Handler handler;

    public void showInterstitial(Activity a) {
        if (a == null || a.isDestroyed() || a.isFinishing()) {
            return;
        }
        if (isRewardActivated()) {
            return;
        }
        if (secondsRemain(AppSP.get().interstitialLoadAdTime) > ADS_LIVE_SEC * 2L) {
            interstitialAd = null;
            LOG.d("ADS1", "showInterstitial interstitialLoadAdTime > ADS_LIVE_SEC");
            return;
        }

        if (secondsRemain(AppSP.get().interstitialAdShowTime) < INTERSTITIAL_DELAY_SEC) {
            LOG.d("ADS1", "showInterstitial delay timeout");
            return;
        }

        if (interstitialAd != null) {
            LOG.d("ADS1", "showInterstitial");
            interstitialAd.show(a);
            AppSP.get().interstitialAdShowTime = System.currentTimeMillis();
            interstitialAd = null;
            //loadInterstitial(a);
        }
    }

    public boolean isRewardActivated() {
        try {
            boolean activated = secondsRemain(AppSP.get().rewardShowTime) < REWARDS_HOURS_IN_SECONDS;
            LOG.d("ADS1", "isRewardActivated", activated);
            return activated;
        } catch (Exception e) {
            LOG.e(e);
        }
        return true;
    }

    /** When the hours without ads a video was watched for are over, or 0 if there are none now. */
    public long rewardEnds(final Context c) {
        if (!AppsConfig.isShowAdsInApp(c) || !isRewardActivated()) {
            return 0;
        }
        return AppSP.get().rewardShowTime + TimeUnit.SECONDS.toMillis(REWARDS_HOURS_IN_SECONDS);
    }

    public void showRewardedAd(Activity a, OnUserEarnedRewardListener listener) {
        if (a == null || a.isDestroyed() || a.isFinishing()) {
            return;
        }

        if (rewardedAd != null) {
            LOG.d("ADS1", "showRewardedAd");
            rewardedAd.show(a, listener);
            rewardedAd = null;
            AppSP.get().rewardShowTime = System.currentTimeMillis();
        }
    }

    public boolean isRewardsLoaded() {
        return rewardedAd != null;
    }

    public void loadRewardedAd(Activity a, Runnable onRewardLoaded) {

        if (a == null || a.isDestroyed() || a.isFinishing()) {
            return;
        }

        if (isRewardActivated()) {
            return;
        }
        if (rewardedAd != null && secondsRemain(AppSP.get().rewardedAdLoadedTime) < ADS_LIVE_SEC) {
            LOG.d("ADS1", "loadRewardedAd in cache", secondsRemain(AppSP.get().rewardedAdLoadedTime));
            if (onRewardLoaded != null) {
                onRewardLoaded.run();
            }
            return;
        }
        if (!isStarted("rewarded", () -> loadRewardedAd(a, onRewardLoaded))) {
            return;
        }
        LOG.d("ADS1", "RewardedAd load started...");

        String adUnitId = Apps.getMetaData(LibreraApp.context, "librera.ADMOB_REWARD");
        if(adUnitId==null){
            return;
        }
        applyTestAds();
        final boolean test = isTestAds();
        RewardedAd.load(a, adUnitId, new AdRequest.Builder().build(), new RewardedAdLoadCallback() {
            @Override public void onAdLoaded(@NonNull RewardedAd rewardedAdLoaded) {
                if (test != isTestAds()) {
                    return; // asked for before "Testing books" was switched
                }
                rewardedAd = rewardedAdLoaded;
                AppSP.get().rewardedAdLoadedTime = System.currentTimeMillis();
                if (onRewardLoaded != null) {
                    onRewardLoaded.run();
                }
                LOG.d("ADS1", "RewardedAd loaded");
            }

            @Override public void onAdFailedToLoad(@NonNull LoadAdError loadAdError) {
                rewardedAd = null;
                LOG.d("ADS1", "RewardedAd failed", loadAdError);
            }
        });
    }

    public void loadInterstitial(Activity a) {

        if (a == null || a.isDestroyed() || a.isFinishing()) {
            LOG.d("ADS1", "Interstitial destroyed");
            return;
        }
        if (interstitialAd != null && secondsRemain(AppSP.get().interstitialLoadAdTime) < ADS_LIVE_SEC) {
            LOG.d("ADS1", "loadInterstitial in cache", secondsRemain(AppSP.get().interstitialLoadAdTime));
            return;
        }
        if (isRewardActivated()) {
            return;
        }

        if (!isStarted("interstitial", () -> loadInterstitial(a))) {
            return;
        }

        LOG.d("ADS1", "Interstitial try show");

        try {
            LOG.d("ADS1", "Interstitial loading...");
            try {
                if (Apps.isNight(a)) {
                    MobileAds.setAppVolume(0.1f);
                } else {
                    MobileAds.setAppVolume(0.6f);
                }
            } catch (Exception e) {
                LOG.e(e);
            }

            String adUnitId = Apps.getMetaData(LibreraApp.context, "librera.ADMOB_FULLSCREEN_ID");
            if(adUnitId==null){
                return;
            }
            applyTestAds();
            final boolean test = isTestAds();
            InterstitialAd.load(LibreraApp.context, adUnitId, ADS.getAdRequest(a), new InterstitialAdLoadCallback() {
                @Override public void onAdFailedToLoad(@NonNull LoadAdError loadAdError) {
                    super.onAdFailedToLoad(loadAdError);
                    LOG.d("ADS1", "Interstitial LoadAdError", loadAdError);
                    interstitialAd = null;
                }

                @Override public void onAdLoaded(@NonNull InterstitialAd interstitialAd) {
                    super.onAdLoaded(interstitialAd);
                    if (test != isTestAds()) {
                        return; // asked for before "Testing books" was switched
                    }
                    LOG.d("ADS1", "Interstitial loaded");
                    ADS.this.interstitialAd = interstitialAd;
                    AppSP.get().interstitialLoadAdTime = System.currentTimeMillis();

                }
            });
        } catch (Exception e) {
            LOG.e(e);
        }

    }

    /** Switches the banner over the list of the first tab; rewarded and interstitial ads do not depend on it. */
    public static final boolean IS_BANNER_ENABLED = true;

    /** The highest the banner may be, in dp: it stands among the books and is not to push them off. */
    private static final int BANNER_MAX_HEIGHT = 100;
    /** Kept clear above it, under the buttons of the top bar, in dp: AdMob asks for room between an ad and what is tapped. */
    private static final int BANNER_GAP_TOP = 8;
    /** Kept clear below it, over the books, in dp. */
    private static final int BANNER_GAP_BOTTOM = 6;

    /** The list with a row for the banner: the first tab's, see MainTabs2.isBannerTab. */
    private RecyclerView bannerList;
    private int bannerWidth;
    private boolean bannerLoaded;
    private boolean bannerFailed;
    private boolean bannerCovered;

    /**
     * The list has a row for the banner, which stays there from now on. The ad is asked for at
     * once, even with another tab on the screen: swiped to, the list has it in place already.
     */
    public void setBannerList(final Activity a, final RecyclerView list) {
        if (bannerList == list) {
            return;
        }
        bannerList = list;
        list.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            // The window was resized or the screen turned: the ad was made for another width.
            // Waited out, so that dragging a window's edge does not ask for an ad at every step.
            if (bannerList == v && adView != null && bannerWidth != bannerWidth()) {
                Views.handler.removeCallbacks(resizeBanner);
                Views.handler.postDelayed(resizeBanner, 500);
            }
        });
        showBanner(a);
    }

    /** The ad of the app's opening is over the lists: the banner is not to be under it. */
    void setBannerCovered(final Activity a, final boolean covered) {
        if (bannerCovered == covered) {
            return;
        }
        bannerCovered = covered;
        if (adView != null) {
            adView.setVisibility(covered ? View.INVISIBLE : bannerLoaded ? View.VISIBLE : View.GONE);
        } else if (!covered) {
            showBanner(a);
        }
    }

    /** The list is gone, and the banner with it if it was there. */
    public void removeBannerList(final RecyclerView list) {
        if (bannerList == list) {
            bannerList = null;
            onDestroyBanner();
        }
    }

    private final Runnable resizeBanner = () -> {
        if (bannerList != null && adView != null && bannerWidth != bannerWidth()
                && bannerList.getContext() instanceof Activity) {
            showBanner((Activity) bannerList.getContext());
        }
    };

    /** The width of the list in dp - of the window while the list is not laid out yet. */
    private int bannerWidth() {
        final int width = bannerList.getWidth() - bannerList.getPaddingLeft() - bannerList.getPaddingRight();
        return width > 0 ? Dips.pxToDp(width) : bannerList.getResources().getConfiguration().screenWidthDp;
    }

    /**
     * Puts the banner into the row the list has for it. The row has its full height while the ad
     * is still on its way: rows pushed down by one coming late would have it tapped by mistake.
     * Where there is no ad to come, or nothing under it, the row is a pixel high - see BannerAdapter.
     */
    public void attachBanner(final FrameLayout frame, final RecyclerView list, final boolean hasContent) {
        final boolean room = adView != null && !bannerFailed && hasContent;
        final int top = room ? Dips.dpToPx(BANNER_GAP_TOP) : 0;
        final int bottom = room ? Dips.dpToPx(BANNER_GAP_BOTTOM) : 0;
        frame.setPadding(0, top, 0, bottom);
        frame.setMinimumHeight(room ? Dips.dpToPx(BANNER_MAX_HEIGHT) + top + bottom : 1);
        if (!room || list != bannerList) {
            frame.removeAllViews();
            return;
        }
        if (adView.getParent() == frame) {
            return;
        }
        if (adView.getParent() != null) {
            ((ViewGroup) adView.getParent()).removeView(adView);
        }
        frame.removeAllViews();
        frame.addView(adView);
    }

    /** The first row is bound anew, and shown if the list stands at its top. */
    private void updateBannerRow() {
        final RecyclerView list = bannerList;
        if (list == null) {
            return;
        }
        list.post(() -> {
            if (!(list.getAdapter() instanceof ConcatAdapter)) {
                return;
            }
            final boolean atTop = !list.canScrollVertically(-1);
            // With a payload the row is filled anew as it stands, not replaced by another
            list.getAdapter().notifyItemChanged(0, "banner");
            if (atTop) {
                list.scrollToPosition(0);
            }
        });
    }

    public synchronized void showBanner(final Activity a) {
        if (!IS_BANNER_ENABLED || bannerList == null || bannerCovered) {
            return;
        }
        if (a == null || a.isDestroyed() || a.isFinishing()) {
            return;
        }
        if (isRewardActivated() || !AppsConfig.isShowAdsInApp(a)) {
            return;
        }
        if (!isStarted("banner", () -> showBanner(a))) {
            return;
        }
        try {
            final String adUnitId = Apps.getMetaData(a, "librera.ADMOB_BANNER_ID");
            if (adUnitId == null) {
                return;
            }
            onDestroyBanner();

            bannerWidth = bannerWidth();
            LOG.d("ADS1", "Banner-show", bannerWidth);
            final AdView banner = new AdView(a);
            adView = banner;
            banner.setAdSize(AdSize.getInlineAdaptiveBannerAdSize(bannerWidth, BANNER_MAX_HEIGHT));
            banner.setAdUnitId(adUnitId);
            banner.setVisibility(View.GONE);
            FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT);
            params.gravity = Gravity.CENTER;
            banner.setLayoutParams(params);

            banner.setAdListener(new AdListener() {
                @Override public void onAdFailedToLoad(@NonNull LoadAdError arg0) {
                    // An ad shown already stays when the next one does not come
                    LOG.d("ADS1", "Banner LoadAdError", arg0);
                    if (adView == banner && !bannerLoaded && !bannerFailed) {
                        bannerFailed = true;
                        updateBannerRow();
                    }
                }

                @Override public void onAdLoaded() {
                    LOG.d("ADS1", "Banner loaded");
                    if (adView != banner) {
                        return;
                    }
                    banner.setVisibility(bannerCovered ? View.INVISIBLE : View.VISIBLE);
                    if (!bannerLoaded) {
                        bannerLoaded = true;
                        bannerFailed = false;
                        updateBannerRow();
                    }
                }
            });
            applyTestAds();
            banner.loadAd(getAdRequest(a));
            updateBannerRow();
        } catch (Throwable e) {
            LOG.e(e);
        }
    }

    public void onPauseBanner() {
        if (adView != null) {
            adView.pause();
            LOG.d("ADS1", "Banner pause");
        }
    }

    public void onResumeBanner(Activity a) {
        if (a == null || a.isDestroyed() || a.isFinishing()) {
            return;
        }
        if (isRewardActivated()) {
            LOG.d("ADS1", "RewardActivated");
            onDestroyBanner();
            return;
        }

        if (adView != null) {
            adView.resume();
            LOG.d("ADS1", "Banner resume");
        } else {
            if (AppsConfig.isShowAdsInApp(a)) {
                showBanner(a);
            }
        }
    }

    public void onDestroyBanner() {
        try {
            if (adView != null) {
                adView.setVisibility(View.GONE);
                LOG.d("ADS1", "Banner destroy");
                if (adView.getParent() != null) {
                    ((ViewGroup) adView.getParent()).removeView(adView);
                }
                adView.destroy();
                adView = null;
                bannerLoaded = false;
                bannerFailed = false;
                updateBannerRow();
            }
        } catch (Exception e) {
            LOG.e(e);
        }

    }

    public static String getByTestID(Context c) {
        String android_id = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
        String upperCase = md5_2(android_id).toUpperCase();
        Log.d("device_id", upperCase);
        return upperCase;
    }

    public static final String md5_2(final String s) {
        try {
            // Create MD5 Hash
            MessageDigest digest = java.security.MessageDigest.getInstance("MD5");
            digest.update(s.getBytes());
            byte messageDigest[] = digest.digest();

            // Create Hex String
            StringBuffer hexString = new StringBuffer();
            for (int i = 0; i < messageDigest.length; i++) {
                String h = Integer.toHexString(0xFF & messageDigest[i]);
                while (h.length() < 2) {
                    h = "0" + h;
                }
                hexString.append(h);
            }
            return hexString.toString();
        } catch (NoSuchAlgorithmException e) {
        }
        return "";
    }

    public static AdRequest getAdRequest(Context a) {
        return new AdRequest.Builder().build();//
    }
}
