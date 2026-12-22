package com.foobnix.drive.webdav;


import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringReader;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

import okhttp3.Credentials;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * A small WebDAV client: the six verbs a folder mirror needs (PROPFIND, GET, PUT, MKCOL, DELETE)
 * on the app's own OkHttp, which also brings the proxy set in the OPDS settings.
 *
 * Works against any WebDAV server. Two Nextcloud/ownCloud extensions are sent everywhere and
 * simply ignored by servers that do not know them: {@code X-OC-MTime} on PUT keeps the file's own
 * modification time on the server, and {@code oc:fileid} is asked for in listings.
 *
 * Paths given to the methods are relative to {@link #root} and are '/'-separated, unencoded.
 */
public class WebDavClient {

    public static final String TAG = "WebDavClient";

    /** Thrown for any answer that is not 2xx, carrying the status so callers can tell 401/404/412 apart. */
    public static class HttpException extends IOException {
        public final int code;

        public HttpException(int code, String message) {
            super(code + " " + message);
            this.code = code;
        }
    }

    public static class Entry {
        /** Relative to the client's root, no leading or trailing '/'. "" is the root itself. */
        public String path;
        public boolean isFolder;
        public long size;
        /** Milliseconds; 0 when the server did not say. */
        public long modified;
        /** Without quotes or the weak "W/" prefix; may be null on servers that do not send one. */
        public String etag;

        @Override public String toString() {
            return path + (isFolder ? "/" : "") + " " + size + " " + modified + " " + etag;
        }
    }

    private static final MediaType XML = MediaType.parse("application/xml; charset=utf-8");
    private static final MediaType OCTET = MediaType.parse("application/octet-stream");

    private static final String PROPFIND_BODY = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
            + "<d:propfind xmlns:d=\"DAV:\" xmlns:oc=\"http://owncloud.org/ns\"><d:prop>"
            + "<d:resourcetype/><d:getcontentlength/><d:getlastmodified/><d:getetag/>"
            + "</d:prop></d:propfind>";

    /** Folder URL, always ending in '/'. */
    public final String root;
    private final String rootPath;
    private final String authorization;
    private final OkHttpClient client;

    public WebDavClient(String rootUrl, String user, String password) {
        this(rootUrl, user, password, NextcloudLogin.base());
    }

    /** @param base the client whose proxy and TLS settings are used; tests pass a plain one */
    public WebDavClient(String rootUrl, String user, String password, OkHttpClient base) {
        this.root = rootUrl.endsWith("/") ? rootUrl : rootUrl + "/";
        this.rootPath = decode(okhttp3.HttpUrl.parse(this.root).encodedPath());
        this.authorization = Credentials.basic(user == null ? "" : user, password == null ? "" : password, java.nio.charset.Charset.forName("UTF-8"));
        this.client = base.newBuilder()
                .cache(null)
                .authenticator(okhttp3.Authenticator.NONE)
                // Redirects on WebDAV usually mean a wrong URL; following them turns a PUT into a GET.
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                .writeTimeout(120, TimeUnit.SECONDS)
                .build();
    }

    public String url(String path) {
        if (path == null || path.isEmpty()) {
            return root;
        }
        final StringBuilder b = new StringBuilder(root);
        final String[] parts = path.split("/");
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].isEmpty()) {
                continue;
            }
            b.append(encode(parts[i]));
            if (i < parts.length - 1) {
                b.append('/');
            }
        }
        return b.toString();
    }

    private Request.Builder request(String url) {
        return new Request.Builder()
                .url(url)
                .header("Authorization", authorization)
                .header("User-Agent", NextcloudLogin.USER_AGENT);
    }

    private Response execute(Request request) throws IOException {
        Response response = client.newCall(request).execute();
        if (response.isRedirect() || response.code() == 308) {
            final okhttp3.HttpUrl target = slashRedirect(request.url(), response.header("Location"));
            if (target != null && "PROPFIND".equals(request.method())) {
                response.close();
                response = client.newCall(request.newBuilder().url(target).build()).execute();
            }
        }
        if (!response.isSuccessful()) {
            final int code = response.code();
            final String message = response.message();
            response.close();
            throw new HttpException(code, request.method() + " " + request.url().encodedPath() + " " + message);
        }
        return response;
    }

    /**
     * Where a redirect points when it only adds or drops the folder's trailing slash, else null.
     * Any other redirect is refused: it usually means a wrong URL, and the request carries the
     * account, which no other server may be sent.
     */
    private static okhttp3.HttpUrl slashRedirect(okhttp3.HttpUrl from, String location) {
        final okhttp3.HttpUrl to = location == null ? null : from.resolve(location);
        if (to == null || !to.scheme().equals(from.scheme()) || !to.host().equals(from.host()) || to.port() != from.port()) {
            return null;
        }
        final String a = from.encodedPath();
        final String b = to.encodedPath();
        return !a.equals(b) && trim(a).equals(trim(b)) ? to : null;
    }

    /** {@link #stat} of a folder, asked for with the slash servers expect a folder's address to end in. */
    public Entry statFolder(String path) throws IOException {
        final List<Entry> list = propfind(trim(path).isEmpty() ? root : url(trim(path)) + "/", "0");
        return list.isEmpty() ? null : list.get(0);
    }

    /** Depth 0 on the root: does the folder exist and do the credentials work. */
    public Entry stat(String path) throws IOException {
        final List<Entry> list = propfind(url(path), "0");
        return list.isEmpty() ? null : list.get(0);
    }

    /** Lists one folder (Depth 1). The folder itself is not in the result. */
    public List<Entry> list(String path) throws IOException {
        // The trailing slash: servers such as Apache mod_dav answer a folder without it with a redirect
        final List<Entry> all = propfind(trim(path).isEmpty() ? root : url(path) + "/", "1");
        final String self = trim(path);
        final List<Entry> res = new ArrayList<>(all.size());
        for (Entry e : all) {
            if (!e.path.equals(self)) {
                res.add(e);
            }
        }
        return res;
    }

    private List<Entry> propfind(String url, String depth) throws IOException {
        final Request request = request(url)
                .header("Depth", depth)
                .method("PROPFIND", RequestBody.create(XML, PROPFIND_BODY))
                .build();
        try (Response response = execute(request)) {
            return parseMultistatus(response.body().string());
        }
    }

    public void mkcol(String path) throws IOException {
        final Request request = request(url(path) + "/").method("MKCOL", null).build();
        try (Response ignored = execute(request)) {
            // created
        }
    }

    /** Creates the folder and any missing parents; existing ones are fine. */
    public void mkdirs(String path) throws IOException {
        final String[] parts = trim(path).split("/");
        String current = "";
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            current = current.isEmpty() ? part : current + "/" + part;
            try {
                mkcol(current);
            } catch (HttpException e) {
                // 405: it exists already. Anything else is a real failure.
                if (e.code != 405) {
                    throw e;
                }
            }
        }
    }

    public void delete(String path) throws IOException {
        final Request request = request(url(path)).delete().build();
        try {
            try (Response ignored = execute(request)) {
                // deleted
            }
        } catch (HttpException e) {
            if (e.code != 404) {
                throw e;
            }
        }
    }

    public InputStream get(String path) throws IOException {
        final Request request = request(url(path)).get().build();
        final Response response = execute(request);
        return response.body().byteStream();
    }

    /**
     * A part of a file. A server that knows no ranges answers with the whole file; the stream then
     * is skipped forward to {@code from}, so it starts at the same byte either way.
     */
    public InputStream getRange(String path, long from, long length) throws IOException {
        final Request request = request(url(path))
                .header("Range", "bytes=" + from + "-" + (from + length - 1))
                .get().build();
        final Response response = execute(request);
        final InputStream is = response.body().byteStream();
        if (response.code() != 206) {
            for (long left = from; left > 0; ) {
                final long skipped = is.skip(left);
                if (skipped <= 0) {
                    if (is.read() < 0) {
                        break;
                    }
                    left--;
                } else {
                    left -= skipped;
                }
            }
        }
        return is;
    }

    /**
     * Uploads a file.
     *
     * @param ifMatch the ETag the remote copy had when it was last seen; the server refuses (412)
     *                when someone changed it since. null with {@code mustBeNew} sends
     *                {@code If-None-Match: *}, so a file another device just created is not
     *                overwritten either.
     * @return the new ETag when the server sent one, else null
     */
    public String put(String path, File local, String ifMatch, boolean mustBeNew) throws IOException {
        final Request.Builder b = request(url(path))
                .put(RequestBody.create(OCTET, local))
                // Nextcloud/ownCloud: keep the file's own time instead of the upload time
                .header("X-OC-MTime", String.valueOf(local.lastModified() / 1000));
        if (ifMatch != null) {
            b.header("If-Match", "\"" + ifMatch + "\"");
        } else if (mustBeNew) {
            b.header("If-None-Match", "*");
        }
        try (Response response = execute(b.build())) {
            String etag = response.header("OC-ETag");
            if (etag == null) {
                etag = response.header("ETag");
            }
            return cleanEtag(etag);
        }
    }

    // ---- multistatus parsing ----

    List<Entry> parseMultistatus(String xml) throws IOException {
        final List<Entry> res = new ArrayList<>();
        try {
            final XmlPullParserFactory factory = XmlPullParserFactory.newInstance();
            factory.setNamespaceAware(true);
            final XmlPullParser p = factory.newPullParser();
            p.setInput(new StringReader(xml));

            Entry current = null;
            boolean okPropstat = true;
            Entry pending = null; // props of the propstat being read
            String text = null;
            for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
                final String name = p.getName();
                if (ev == XmlPullParser.START_TAG) {
                    text = null;
                    if ("response".equals(name)) {
                        current = new Entry();
                    } else if ("propstat".equals(name)) {
                        pending = new Entry();
                        okPropstat = true;
                    } else if ("collection".equals(name) && pending != null) {
                        pending.isFolder = true;
                    }
                } else if (ev == XmlPullParser.TEXT) {
                    text = p.getText();
                } else if (ev == XmlPullParser.END_TAG && current != null) {
                    final String value = text == null ? null : text.trim();
                    if ("href".equals(name) && current.path == null) {
                        current.path = relative(value);
                    } else if ("status".equals(name) && pending != null) {
                        okPropstat = value != null && value.contains(" 200");
                    } else if (pending != null && value != null && !value.isEmpty()) {
                        if ("getcontentlength".equals(name)) {
                            try {
                                pending.size = Long.parseLong(value);
                            } catch (NumberFormatException ignored) {
                            }
                        } else if ("getlastmodified".equals(name)) {
                            pending.modified = parseDate(value);
                        } else if ("getetag".equals(name)) {
                            pending.etag = cleanEtag(value);
                        }
                    }
                    if ("propstat".equals(name) && pending != null) {
                        if (okPropstat) {
                            current.isFolder |= pending.isFolder;
                            if (pending.size != 0) current.size = pending.size;
                            if (pending.modified != 0) current.modified = pending.modified;
                            if (pending.etag != null) current.etag = pending.etag;
                        }
                        pending = null;
                    } else if ("response".equals(name)) {
                        if (current.path != null) {
                            res.add(current);
                        }
                        current = null;
                    }
                    text = null;
                }
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Bad WebDAV answer: " + e.getMessage(), e);
        }
        return res;
    }

    /**
     * href (absolute path or full URL, encoded) to a path relative to the root. null if outside,
     * and for a path with "." or ".." in it: the sync makes a local file of what this returns, and
     * a server must not be able to name one outside the synced folder.
     */
    String relative(String href) {
        if (href == null) {
            return null;
        }
        String path = href;
        final int scheme = path.indexOf("://");
        if (scheme >= 0) {
            final int slash = path.indexOf('/', scheme + 3);
            path = slash >= 0 ? path.substring(slash) : "/";
        }
        path = decode(path);
        if (!path.startsWith(rootPath)) {
            // Some servers answer with the root without its trailing slash
            if ((path + "/").equals(rootPath)) {
                return "";
            }
            return null;
        }
        return safePath(path.substring(rootPath.length()));
    }

    /** The path without empty parts, or null when it could lead out of the folder it is in. */
    static String safePath(String path) {
        if (path.indexOf('\0') >= 0) {
            return null;
        }
        final StringBuilder b = new StringBuilder();
        for (String part : path.split("/")) {
            if (part.isEmpty()) {
                continue;
            }
            if (part.equals(".") || part.equals("..")) {
                return null;
            }
            if (b.length() > 0) {
                b.append('/');
            }
            b.append(part);
        }
        return b.toString();
    }

    static String trim(String path) {
        if (path == null) {
            return "";
        }
        int start = 0;
        int end = path.length();
        while (start < end && path.charAt(start) == '/') start++;
        while (end > start && path.charAt(end - 1) == '/') end--;
        return path.substring(start, end);
    }

    static String cleanEtag(String etag) {
        if (etag == null) {
            return null;
        }
        String e = etag.trim();
        if (e.startsWith("W/")) {
            e = e.substring(2);
        }
        if (e.length() >= 2 && e.startsWith("\"") && e.endsWith("\"")) {
            e = e.substring(1, e.length() - 1);
        }
        return e.isEmpty() ? null : e;
    }

    static long parseDate(String value) {
        final String[] formats = {"EEE, dd MMM yyyy HH:mm:ss zzz", "yyyy-MM-dd'T'HH:mm:ss'Z'", "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'"};
        for (String f : formats) {
            try {
                final SimpleDateFormat format = new SimpleDateFormat(f, Locale.US);
                format.setTimeZone(TimeZone.getTimeZone("GMT"));
                final Date date = format.parse(value);
                if (date != null) {
                    return date.getTime();
                }
            } catch (ParseException ignored) {
            }
        }
        return 0;
    }

    static String encode(String segment) {
        try {
            return URLEncoder.encode(segment, "UTF-8").replace("+", "%20");
        } catch (Exception e) {
            return segment;
        }
    }

    static String decode(String path) {
        try {
            // URLDecoder turns '+' into a space, which is wrong for paths
            return URLDecoder.decode(path.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return path;
        }
    }
}
