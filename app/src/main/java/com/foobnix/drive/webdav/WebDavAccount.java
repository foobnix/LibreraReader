package com.foobnix.drive.webdav;

import android.content.Context;
import android.content.SharedPreferences;

import com.foobnix.android.utils.TxtUtils;

/**
 * The WebDAV / Nextcloud account the sync uses.
 *
 * Kept in the app's private preferences, never in AppState or the Librera folder: those sit on
 * shared storage, are synced between devices, and the password (a Nextcloud app password, or the
 * account's own on other servers) must stay on this device.
 */
public class WebDavAccount {

    private static final String PREFS = "WebDavAccount";

    /** Folder the "Librera" folder is created in, ending in '/'. */
    public String davRoot = "";
    public String user = "";
    public String password = "";
    /** What the settings show: "user @ host". */
    public String display = "";
    public boolean isNextcloud;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static WebDavAccount get(Context c) {
        if (c == null) {
            return null;
        }
        final SharedPreferences sp = prefs(c);
        final String root = sp.getString("davRoot", "");
        if (TxtUtils.isEmpty(root)) {
            return null;
        }
        final WebDavAccount a = new WebDavAccount();
        a.davRoot = root;
        a.user = sp.getString("user", "");
        a.password = sp.getString("password", "");
        a.display = sp.getString("display", "");
        a.isNextcloud = sp.getBoolean("isNextcloud", false);
        return a;
    }

    public static boolean isActive(Context c) {
        return get(c) != null;
    }

    public static String getDisplayInfo(Context c) {
        final WebDavAccount a = get(c);
        return a == null ? "" : a.display;
    }

    public void save(Context c) {
        prefs(c).edit()
                .putString("davRoot", davRoot)
                .putString("user", user)
                .putString("password", password)
                .putString("display", display)
                .putBoolean("isNextcloud", isNextcloud)
                .apply();
    }

    /** Signs out. What the old account had synced means nothing to the next one. */
    public static void clear(Context c) {
        if (c == null) {
            return;
        }
        prefs(c).edit().clear().apply();
        WebDavSync.clearState(c);
    }

    /** "cloud.example.com", with the port when it is not the scheme's own: "localhost:8089". */
    public String serverLabel() {
        final okhttp3.HttpUrl url = okhttp3.HttpUrl.parse(davRoot);
        if (url == null) {
            return davRoot;
        }
        final boolean defaultPort = url.port() == okhttp3.HttpUrl.defaultPort(url.scheme());
        return defaultPort ? url.host() : url.host() + ":" + url.port();
    }

    /** The service shown beside the account: Nextcloud, or any other WebDAV server. */
    public String serviceLabel() {
        return isNextcloud ? "Nextcloud" : "WebDAV";
    }

    /** The client for the Librera folder of this account. */
    public WebDavClient libreraClient() {
        return new WebDavClient(davRoot + WebDavSync.REMOTE_FOLDER + "/", user, password);
    }

    public WebDavClient rootClient() {
        return new WebDavClient(davRoot, user, password);
    }
}
