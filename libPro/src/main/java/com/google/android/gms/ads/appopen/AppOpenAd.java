package com.google.android.gms.ads.appopen;

import android.app.Activity;
import android.content.Context;

import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;

public class AppOpenAd {

    public static void load(Context c, String adUnitId, AdRequest request, AppOpenAdLoadCallback callback) {

    }

    public void setFullScreenContentCallback(FullScreenContentCallback callback) {

    }

    public void show(Activity a) {

    }

    public abstract static class AppOpenAdLoadCallback {

        public void onAdLoaded(AppOpenAd ad) {

        }

        public void onAdFailedToLoad(LoadAdError error) {

        }
    }
}
