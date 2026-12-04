package com.foobnix.drive.webdav;

import android.os.Build;

import com.foobnix.android.utils.TxtUtils;
import com.foobnix.opds.OPDS;

import org.json.JSONObject;

import java.io.IOException;
import java.util.concurrent.TimeUnit;

import okhttp3.Credentials;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Turns what the user typed into a working {@link WebDavAccount}.
 *
 * A Nextcloud (or ownCloud) server is recognised by its status.php. For those the address of the
 * server is enough: the files live under remote.php/dav/files/&lt;user id&gt;/, and without a
 * password the user signs in through Nextcloud's Login Flow v2 in the browser, which hands the
 * app its own app password that can be revoked from the Nextcloud security settings. Any other
 * server is taken as the WebDAV folder the user typed, with their user name and password.
 */
public class NextcloudLogin {

    private static final String TAG = "NextcloudLogin";

    /** Nextcloud names the app password after this, in its list of devices and sessions. */
    public static final String USER_AGENT = "Librera Reader (" + Build.MANUFACTURER + " " + Build.MODEL + ")";

    /** How long the browser sign-in is waited for: Nextcloud keeps the token for 20 minutes. */
    public static final long LOGIN_TIMEOUT_MS = TimeUnit.MINUTES.toMillis(20);

    /** Set by tests, which have no OPDS client (it needs the app's cache folder). */
    static OkHttpClient baseForTests;

    /** The client WebDAV requests start from: the app's own, with the proxy set for OPDS. */
    static OkHttpClient base() {
        return baseForTests != null ? baseForTests : OPDS.client;
    }

    private static OkHttpClient client() {
        return base().newBuilder()
                .cache(null)
                .authenticator(okhttp3.Authenticator.NONE)
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build();
    }

    /** "cloud.example.com" → "https://cloud.example.com/" */
    public static String normalize(String url) {
        String u = url == null ? "" : url.trim();
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = "https://" + u;
        }
        if (!u.endsWith("/")) {
            u += "/";
        }
        return u;
    }

    /**
     * @return the server's base URL (ending in '/', after any http→https redirect) when it is a
     *         Nextcloud or ownCloud, else null
     */
    public static String findNextcloud(String url) {
        final String base = normalize(url);
        final Request request = new Request.Builder()
                .url(base + "status.php")
                .header("User-Agent", USER_AGENT)
                .build();
        try (Response response = client().newCall(request).execute()) {
            if (!response.isSuccessful()) {
                return null;
            }
            final JSONObject status = new JSONObject(response.body().string());
            if (!status.has("installed") || !status.has("version")) {
                return null;
            }
            final String finalUrl = response.request().url().toString();
            return finalUrl.substring(0, finalUrl.length() - "status.php".length());
        } catch (Exception e) {
            WebDavLog.d(TAG, "not a Nextcloud", base, e.getMessage());
            return null;
        }
    }

    /** Sign in with a user name and a password (or app password). Checks they work. */
    public static WebDavAccount connect(String url, String user, String password) throws IOException {
        final String nextcloud = findNextcloud(url);
        final WebDavAccount account = new WebDavAccount();
        account.user = user;
        account.password = password;
        if (nextcloud != null) {
            account.isNextcloud = true;
            final String id = userId(nextcloud, user, password);
            account.davRoot = nextcloud + "remote.php/dav/files/" + WebDavClient.encode(id) + "/";
            account.display = user + " @ " + HttpUrl.parse(nextcloud).host();
        } else {
            account.isNextcloud = false;
            account.davRoot = normalize(url);
            account.display = user + " @ " + HttpUrl.parse(account.davRoot).host();
        }
        // Throws on wrong credentials or a URL that is no WebDAV folder
        account.rootClient().stat("");
        return account;
    }

    /**
     * The user id the files are kept under. It differs from the login name when people sign in
     * with their e-mail address or through LDAP.
     */
    static String userId(String base, String user, String password) throws IOException {
        final Request request = new Request.Builder()
                .url(base + "ocs/v1.php/cloud/user?format=json")
                .header("Authorization", Credentials.basic(user, password, java.nio.charset.Charset.forName("UTF-8")))
                .header("OCS-APIRequest", "true")
                .header("User-Agent", USER_AGENT)
                .build();
        try (Response response = client().newCall(request).execute()) {
            if (response.code() == 401) {
                throw new WebDavClient.HttpException(401, "Unauthorized");
            }
            if (!response.isSuccessful()) {
                return user;
            }
            final JSONObject json = new JSONObject(response.body().string());
            final String id = json.getJSONObject("ocs").getJSONObject("data").optString("id", user);
            return TxtUtils.isEmpty(id) ? user : id;
        } catch (WebDavClient.HttpException e) {
            throw e;
        } catch (Exception e) {
            WebDavLog.e(e);
            return user;
        }
    }

    // ---- Login Flow v2 ----

    public static class Flow {
        public String loginUrl;
        public String pollEndpoint;
        public String token;
    }

    /** Asks the server for a browser sign-in: the page to open and where to wait for the answer. */
    public static Flow startFlow(String base) throws IOException {
        final Request request = new Request.Builder()
                .url(base + "index.php/login/v2")
                .header("User-Agent", USER_AGENT)
                .post(RequestBody.create(null, new byte[0]))
                .build();
        try (Response response = client().newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new WebDavClient.HttpException(response.code(), "login/v2");
            }
            final JSONObject json = new JSONObject(response.body().string());
            final Flow flow = new Flow();
            flow.loginUrl = json.getString("login");
            flow.pollEndpoint = json.getJSONObject("poll").getString("endpoint");
            flow.token = json.getJSONObject("poll").getString("token");
            return flow;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        }
    }

    /**
     * One look at whether the user finished in the browser.
     *
     * @return the account once they did, null while they have not yet (the server answers 404)
     */
    public static WebDavAccount pollFlow(Flow flow) throws IOException {
        final Request request = new Request.Builder()
                .url(flow.pollEndpoint)
                .header("User-Agent", USER_AGENT)
                .post(new FormBody.Builder().add("token", flow.token).build())
                .build();
        final String server;
        final String login;
        final String appPassword;
        try (Response response = client().newCall(request).execute()) {
            if (response.code() == 404) {
                return null;
            }
            if (!response.isSuccessful()) {
                throw new WebDavClient.HttpException(response.code(), "login/v2/poll");
            }
            final JSONObject json = new JSONObject(response.body().string());
            server = json.getString("server");
            login = json.getString("loginName");
            appPassword = json.getString("appPassword");
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException(e);
        }
        final String base = normalize(server);
        if (HttpUrl.parse(base) == null) {
            throw new IOException("Bad server address: " + server);
        }
        return connect(base, login, appPassword);
    }
}
