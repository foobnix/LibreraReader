package com.foobnix.drive.webdav;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;
import java.util.TreeMap;

/** A WebDAV server in memory whose habits - times, ETags, errors, redirects - a test can choose. */
class FakeDavServer implements Closeable {

    static class Node {
        byte[] data; // null: a folder
        long modified;
        int version;
    }

    final TreeMap<String, Node> nodes = new TreeMap<>(); // "Librera/a.txt", "" is the root
    /** "PUT Librera/a.txt" to the codes it answers with, one after another; the last one stays if forever. */
    final Map<String, List<Integer>> failOnce = new HashMap<>();
    final Map<String, Integer> failAlways = new HashMap<>();
    final List<String> requests = Collections.synchronizedList(new ArrayList<String>());

    /** Keeps the client's file time (X-OC-MTime), as Nextcloud does; else stamps the upload. */
    boolean keepsTimes;
    /** The same bytes always have the same ETag. */
    boolean contentEtags;
    boolean noRanges;
    /** Answers an upload without an ETag, as Apache does. */
    boolean noPutEtags;
    /** Runs right after an upload is answered for: another client is quick. */
    java.util.function.Consumer<String> afterPut;
    int redirectFoldersWithoutSlash;
    String redirectHost;
    /** Added to every listing of the Librera folder. */
    String extraResponses = "";
    long now = 1_700_000_000_000L;

    private int versions;
    private final ServerSocket socket;
    private volatile boolean closed;

    FakeDavServer() throws IOException {
        socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        put("", (byte[]) null);
        final Thread t = new Thread(() -> {
            while (!closed) {
                try {
                    final Socket s = socket.accept();
                    final Thread w = new Thread(() -> serve(s));
                    w.setDaemon(true);
                    w.start();
                } catch (IOException e) {
                    return;
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    String url() {
        return "http://127.0.0.1:" + socket.getLocalPort() + "/dav/";
    }

    synchronized void put(String path, byte[] data) {
        final Node n = new Node();
        n.data = data;
        n.modified = now;
        n.version = ++versions;
        nodes.put(path, n);
        touchParents(path);
    }

    void put(String path, String text) {
        put(path, text.getBytes(StandardCharsets.UTF_8));
    }

    synchronized String read(String path) {
        final Node n = nodes.get(path);
        return n == null || n.data == null ? null : new String(n.data, StandardCharsets.UTF_8);
    }

    synchronized List<String> files() {
        final List<String> res = new ArrayList<>();
        for (Map.Entry<String, Node> e : nodes.entrySet()) {
            if (e.getValue().data != null) res.add(e.getKey());
        }
        return res;
    }

    private void touchParents(String path) {
        String p = path;
        while (!p.isEmpty()) {
            final int slash = p.lastIndexOf('/');
            p = slash < 0 ? "" : p.substring(0, slash);
            final Node n = nodes.get(p);
            if (n != null) n.version = ++versions;
        }
    }

    private String etag(Node n) {
        if (!contentEtags || n.data == null) {
            return "v" + n.version;
        }
        try {
            final StringBuilder b = new StringBuilder();
            for (byte x : MessageDigest.getInstance("MD5").digest(n.data)) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static String readLine(InputStream in) throws IOException {
        final ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) >= 0 && c != '\n') {
            if (c != '\r') b.write(c);
        }
        return b.toString("UTF-8");
    }

    private void serve(Socket s) {
        try (Socket ignored = s) {
            final InputStream in = new BufferedInputStream(s.getInputStream());
            final String[] first = readLine(in).split(" ");
            if (first.length < 2) return;
            final Map<String, String> headers = new HashMap<>();
            for (String line = readLine(in); !line.isEmpty(); line = readLine(in)) {
                final int colon = line.indexOf(':');
                headers.put(line.substring(0, colon).toLowerCase(Locale.US), line.substring(colon + 1).trim());
            }
            final String length = headers.get("content-length");
            final byte[] body = new byte[length == null ? 0 : Integer.parseInt(length)];
            for (int off = 0; off < body.length; ) {
                final int n = in.read(body, off, body.length - off);
                if (n < 0) return;
                off += n;
            }
            final OutputStream out = s.getOutputStream();
            answer(first[0], first[1], headers, body, out);
            out.flush();
        } catch (IOException e) {
            // the client went away
        }
    }

    private synchronized void answer(String method, String target, Map<String, String> headers, byte[] body, OutputStream out) throws IOException {
        final String decoded = WebDavClient.decode(target);
        if (!decoded.startsWith("/dav")) {
            // Where a path with ".." in it ends up: a hostile server has something to give there too
            send(out, 200, "", "evil".getBytes(StandardCharsets.UTF_8));
            return;
        }
        final String path = WebDavClient.trim(decoded.substring("/dav".length()));
        requests.add(method + " " + target);
        final String key = method + " " + path;

        final List<Integer> once = failOnce.get(key);
        if (once != null && !once.isEmpty()) {
            send(out, once.remove(0), "", new byte[0]);
            return;
        }
        if (failAlways.containsKey(key)) {
            send(out, failAlways.get(key), "", new byte[0]);
            return;
        }

        final Node n = nodes.get(path);
        if (redirectFoldersWithoutSlash != 0 && n != null && n.data == null && !target.endsWith("/")) {
            final String host = redirectHost != null ? redirectHost : "http://127.0.0.1:" + socket.getLocalPort();
            send(out, redirectFoldersWithoutSlash, "Location: " + host + target + "/\r\n", new byte[0]);
            return;
        }
        switch (method) {
            case "PROPFIND": {
                if (n == null) {
                    send(out, 404, "", new byte[0]);
                    return;
                }
                final StringBuilder xml = new StringBuilder("<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\">");
                response(xml, path, n);
                if (!"0".equals(headers.get("depth"))) {
                    final String prefix = path.isEmpty() ? "" : path + "/";
                    for (Map.Entry<String, Node> e : nodes.entrySet()) {
                        final String p = e.getKey();
                        if (!p.isEmpty() && !p.equals(path) && p.startsWith(prefix) && p.indexOf('/', prefix.length()) < 0) {
                            response(xml, p, e.getValue());
                        }
                    }
                    if (path.equals("Librera")) xml.append(extraResponses);
                }
                xml.append("</d:multistatus>");
                send(out, 207, "Content-Type: application/xml\r\n", xml.toString().getBytes(StandardCharsets.UTF_8));
                return;
            }
            case "GET": {
                if (n == null || n.data == null) {
                    send(out, 404, "", new byte[0]);
                    return;
                }
                final String range = headers.get("range");
                if (range != null && !noRanges) {
                    final String[] ends = range.substring("bytes=".length()).split("-");
                    final int from = Integer.parseInt(ends[0]);
                    final int to = Math.min(Integer.parseInt(ends[1]), n.data.length - 1);
                    send(out, 206, "Content-Range: bytes " + from + "-" + to + "/" + n.data.length + "\r\n",
                            java.util.Arrays.copyOfRange(n.data, from, to + 1));
                    return;
                }
                send(out, 200, "", n.data);
                return;
            }
            case "PUT": {
                final String match = headers.get("if-match");
                if (("*".equals(headers.get("if-none-match")) && n != null)
                        || (match != null && (n == null || !match.equals("\"" + etag(n) + "\"")))) {
                    send(out, 412, "", new byte[0]);
                    return;
                }
                put(path, body);
                final Node created = nodes.get(path);
                if (keepsTimes && headers.containsKey("x-oc-mtime")) {
                    created.modified = Long.parseLong(headers.get("x-oc-mtime")) * 1000;
                }
                final String tag = noPutEtags ? "" : "ETag: \"" + etag(created) + "\"\r\n";
                if (afterPut != null) {
                    afterPut.accept(path);
                }
                send(out, 201, tag, new byte[0]);
                return;
            }
            case "MKCOL":
                if (n != null) {
                    send(out, 405, "", new byte[0]);
                    return;
                }
                put(path, (byte[]) null);
                send(out, 201, "", new byte[0]);
                return;
            case "DELETE":
                if (n == null) {
                    send(out, 404, "", new byte[0]);
                    return;
                }
                for (String p : new ArrayList<>(nodes.keySet())) {
                    if (p.equals(path) || p.startsWith(path + "/")) nodes.remove(p);
                }
                touchParents(path);
                send(out, 204, "", new byte[0]);
                return;
            default:
                send(out, 405, "", new byte[0]);
        }
    }

    private void response(StringBuilder xml, String path, Node n) {
        final StringBuilder href = new StringBuilder("/dav/");
        for (String part : path.split("/")) {
            if (!part.isEmpty()) href.append(WebDavClient.encode(part)).append('/');
        }
        if (n.data != null) href.setLength(href.length() - 1);
        final SimpleDateFormat format = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("GMT"));
        xml.append("<d:response><d:href>").append(href).append("</d:href><d:propstat><d:prop>")
                .append(n.data == null ? "<d:resourcetype><d:collection/></d:resourcetype>" : "<d:getcontentlength>" + n.data.length + "</d:getcontentlength>")
                .append("<d:getlastmodified>").append(format.format(new Date(n.modified))).append("</d:getlastmodified>")
                .append("<d:getetag>\"").append(etag(n)).append("\"</d:getetag>")
                .append("</d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>");
    }

    private static void send(OutputStream out, int code, String headers, byte[] body) throws IOException {
        out.write(("HTTP/1.1 " + code + " X\r\n" + headers
                + (code == 204 ? "" : "Content-Length: " + body.length + "\r\n")
                + "Connection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        out.write(body);
    }

    @Override public void close() throws IOException {
        closed = true;
        socket.close();
    }
}
