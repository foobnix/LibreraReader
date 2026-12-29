package com.foobnix.tts;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.os.Process;

import com.foobnix.android.utils.LOG;

import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Who may browse the recent books and control the reading through {@link TTSService}: any app can
 * connect to a media browser service, and the service has to choose. Allowed are Librera itself,
 * the system (the media controls, Bluetooth) and Google's apps for the car, the watch and the
 * assistant.
 */
final class MediaBrowserCallers {

    /**
     * SHA-256 of the certificates Google signs these apps with, from allowed_media_browser_callers.xml
     * of Android's sample player (github.com/android/uamp); the Pixel Watch app, which is not in
     * that file, from the app itself.
     */
    private static final Map<String, List<String>> GOOGLE = new HashMap<>();

    static {
        // Android Auto
        GOOGLE.put("com.google.android.projection.gearhead", Arrays.asList(
                "fdb00c43dbde8b51cb312aa81d3b5fa17713adb94b28f598d77f8eb89daceedf",
                "1ca8dcc0bed3cbd872d2cb791200c0292ca9975768a82d676b8b424fb65b5295"));
        // Wear OS, and the Pixel Watch
        GOOGLE.put("com.google.android.wearable.app", Collections.singletonList(
                "85cd5973541be6f477d847a0bcc6aa2527684b819cd5968529664cb07157b6fe"));
        GOOGLE.put("com.google.android.apps.wear.companion", Collections.singletonList(
                "48ed0058d1b6638e39a6e4c2df1c4d5fdf593f696bf31b09a88f93141eaf600f"));
        // Assistant, on the phone and in the car
        GOOGLE.put("com.google.android.googlequicksearchbox", Collections.singletonList(
                "f0fd6c5b410f25cb25c3b53346c8972fae30f8ee7411df910480ad6b2d60db83"));
        GOOGLE.put("com.google.android.carassistant", Collections.singletonList(
                "74b6fbf710e8d90d44d340125889b42306a62c4379d0e5a66220e3a68abf90e2"));
    }

    private MediaBrowserCallers() {
    }

    static boolean isAllowed(Context c, String packageName, int uid) {
        // The system's own uids - Bluetooth runs as one of them, and is not signed as the
        // platform on every phone - are never an app's
        if (uid == Process.myUid() || uid < Process.FIRST_APPLICATION_UID) {
            return true;
        }
        try {
            final PackageManager pm = c.getPackageManager();
            // The name comes from the caller: it has to be one of its own
            final String[] own = pm.getPackagesForUid(uid);
            if (own == null || !Arrays.asList(own).contains(packageName)) {
                return false;
            }
            if (pm.checkSignatures("android", packageName) == PackageManager.SIGNATURE_MATCH) {
                return true;
            }
            if (!GOOGLE.containsKey(packageName)) {
                return false;
            }
            return (pm.getApplicationInfo(packageName, 0).flags & ApplicationInfo.FLAG_SYSTEM) != 0
                    || isSignedByGoogle(pm, packageName);
        } catch (Exception e) {
            LOG.e(e);
        }
        return false;
    }

    /** Whether one of Google's apps above is signed as Google signs it, installed from the store. */
    static boolean isSignedByGoogle(PackageManager pm, String packageName) throws Exception {
        final List<String> certificates = GOOGLE.get(packageName);
        if (certificates == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= 28) {
            for (String sha256 : certificates) {
                if (pm.hasSigningCertificate(packageName, bytes(sha256), PackageManager.CERT_INPUT_SHA256)) {
                    return true;
                }
            }
            return false;
        }
        // Android 7 and 8, where Android Auto is an app from the store
        final MessageDigest digest = MessageDigest.getInstance("SHA-256");
        for (Signature signature : pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures) {
            if (certificates.contains(hex(digest.digest(signature.toByteArray())))) {
                return true;
            }
        }
        return false;
    }

    private static byte[] bytes(String hex) {
        final byte[] out = new byte[hex.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static String hex(byte[] bytes) {
        final StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            out.append(String.format("%02x", b));
        }
        return out.toString();
    }
}
