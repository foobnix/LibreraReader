package com.foobnix.ext;

import com.BaseExtractor;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.hypen.HypenUtils;
import com.foobnix.model.AppData;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.model.SimpleMeta;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.FileMetaComparators;
import com.foobnix.sys.ArchiveEntry;
import com.foobnix.sys.TempHolder;
import com.foobnix.sys.ZipArchiveInputStream;
import com.foobnix.sys.Zips;

import net.lingala.zip4j.model.AbstractFileHeader;
import net.lingala.zip4j.model.FileHeader;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.parser.Parser;
import org.jsoup.select.Elements;
import org.librera.JSONArray;
import org.librera.JSONException;
import org.librera.LinkedJSONObject;
import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.RandomAccessFile;
import java.io.StringReader;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public class EpubExtractor extends BaseExtractor {

    final static EpubExtractor inst = new EpubExtractor();

    private EpubExtractor() {

    }

    public static EpubExtractor get() {
        return inst;
    }

    /**
     * Writes the converted book to {@code output} only once it is whole.
     *
     * Whoever opens the book next takes a file at {@code output} as a finished conversion and
     * opens it from then on. Written there directly, an app killed half way - by a crash in the
     * reader, the system, or the reader closing it during the open - left a truncated zip that
     * every later open reused, and the book never opened again. So it is written beside it and
     * renamed into place when the conversion ran to the end; otherwise nothing is left at
     * {@code output}, and the next open converts again.
     */
    public static void proccessHypens(String input, String output, Map<String, String> notes) {
        final File partial = new File(output + ".part");
        try {
            // proccessHypensDefault(input, output);
            LOG.d("proccessHypens begin");
            partial.delete();
            proccessHypensApache(input, partial.getPath(), notes);
            if (TempHolder.get().loadingCancelled.get()) {
                LOG.d("proccessHypens cancelled");
            } else if (!partial.renameTo(new File(output))) {
                LOG.d("proccessHypens could not move", partial, output);
            }
            LOG.d("proccessHypens end");
        } catch (Exception e) {
            LOG.e(e);
        } finally {
            partial.delete();
        }

    }

    /**
     * The threads a book is converted on. Measured on 100 EPUBs and a 5593-file Bible
     * (HyphenThreadsBenchmarkTest, 2026-12-02), with untouched files copied as they are: against
     * one thread, 4 converted them 1.9x faster on a Galaxy S23, and 2 and 3 threads less so. More
     * would only add start-up cost: a book's files are few and most convert in milliseconds.
     */
    private static final int CONVERT_THREADS = 4;

    /**
     * How many threads to convert on: {@link #CONVERT_THREADS}, or one per core on a device with
     * fewer. 1 converts on the calling thread.
     */
    public static int convertThreads() {
        return Math.max(1, Math.min(CONVERT_THREADS, Runtime.getRuntime().availableProcessors()));
    }

    /**
     * How much read but not yet written the conversion may hold. The files are written in the
     * book's order, so everything after a file still being converted waits in memory for it.
     */
    private static final long MAX_PENDING_BYTES = 32L * 1024 * 1024;

    public static void proccessHypensApache(String input, String output, final Map<String, String> notes) throws Exception {
        proccessHypensApache(input, output, notes, convertThreads());
    }

    /**
     * A file of the book on its way to the output, in the order the book has them: its new
     * content, or - for a file that is not changed - where it is in the original, to be copied
     * from there compressed as it is.
     */
    private static final class Pending {
        final String name;
        final Future<byte[]> content;
        final AbstractFileHeader original;
        final int dosTime;
        final long size;

        Pending(String name, Future<byte[]> content, AbstractFileHeader original, int dosTime, long size) {
            this.name = name;
            this.content = content;
            this.original = original;
            this.dosTime = dosTime;
            this.size = size;
        }

        /** A copy is ready whenever its turn comes; new content once it is made. */
        boolean isReady() {
            return original != null || content.isDone();
        }
    }

    private static Future<byte[]> done(byte[] bytes) {
        final FutureTask<byte[]> task = new FutureTask<>(() -> bytes);
        task.run();
        return task;
    }

    /** Whether the converter rewrites a file: a stylesheet, or a page of the book. */
    private static boolean isRewritten(String nameLow) {
        return nameLow.endsWith(".css") || nameLow.endsWith("html") || nameLow.endsWith("htm")
                || nameLow.endsWith("xml");
    }

    /** Whether an entry is the book's package document: the one the container names, else any. */
    private static boolean isPackage(ArchiveEntry entry, String nameLow, String opf) {
        return opf != null ? opf.equals(entry.getHeader().getFileName()) : nameLow.endsWith(".opf");
    }

    /**
     * The table of contents is written as it is. It is what the package says it is, or a file
     * called just that: any name with "nav" or "toc" in it was taken for it, and a chapter in
     * protocol.xhtml or stockholm.xhtml was left without hyphens and notes.
     */
    private static boolean isNavigation(String name, Set<String> navigation) {
        if (navigation.contains(name)) {
            return true;
        }
        String file = name.substring(name.lastIndexOf('/') + 1).toLowerCase(Locale.US);
        final int dot = file.indexOf('.');
        file = dot < 0 ? file : file.substring(0, dot);
        return file.equals("nav") || file.equals("toc");
    }

    /** The manifest's items with the property "nav", by their names in the zip. */
    private static Set<String> navigationDocuments(String input, String opf) {
        final Set<String> res = new HashSet<>();
        if (opf == null) {
            return res;
        }
        try (net.lingala.zip4j.ZipFile zip = new net.lingala.zip4j.ZipFile(input);
             InputStream in = zip.getInputStream(zip.getFileHeader(opf))) {
            final XmlPullParser xpp = XmlParser.buildPullParser();
            xpp.setInput(in, null);
            for (int event = xpp.getEventType(); event != XmlPullParser.END_DOCUMENT; event = xpp.next()) {
                if (event == XmlPullParser.START_TAG && xpp.getName().endsWith("item")) {
                    final String properties = xpp.getAttributeValue(null, "properties");
                    final String href = xpp.getAttributeValue(null, "href");
                    if (properties != null && href != null && (" " + properties + " ").contains(" nav ")) {
                        res.add(resolvePath(opf, href));
                    }
                } else if (event == XmlPullParser.END_TAG && xpp.getName().endsWith("manifest")) {
                    break;
                }
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return res;
    }

    private static byte[] readEntry(InputStream in) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buffer = new byte[16 * 1024];
        int read;
        while ((read = in.read(buffer)) != -1) {
            out.write(buffer, 0, read);
        }
        return out.toByteArray();
    }

    private static void writePending(EpubZipWriter zos, RandomAccessFile source, String input, Pending pending)
            throws Exception {
        if (pending.original != null) {
            if (!zos.copy(pending.name, pending.original, source)) {
                // Not where the zip's directory says: read it the way zip4j finds it instead
                zos.stored(pending.name, readOriginal(input, pending.original), pending.dosTime);
            }
            return;
        }
        final byte[] bytes;
        try {
            bytes = pending.content.get();
        } catch (ExecutionException e) {
            // As if the file had been converted here: the conversion of the whole book fails
            final Throwable cause = e.getCause();
            throw cause instanceof Exception ? (Exception) cause : new Exception(cause);
        }
        zos.stored(pending.name, bytes, pending.dosTime);
    }

    private static byte[] readOriginal(String input, AbstractFileHeader header) throws IOException {
        try (InputStream in = new net.lingala.zip4j.ZipFile(input).getInputStream((FileHeader) header)) {
            return readEntry(in);
        }
    }

    /**
     * Converts an EPUB, its HTML files on {@code threads} threads at once.
     *
     * The zip is read in order and written in that order too, so the converted book holds the very
     * files one thread makes. This thread reads each file and hands an HTML one to the pool; the
     * files are written out as those before them are done. An EPUB's files do not depend on each
     * other: the hyphenator's place in the markup is kept per thread and reset per file, and the
     * words it has hyphenated are shared. A file that is not rewritten - a picture, a font - is
     * copied compressed as it is (EpubZipWriter), and one that is, is written stored.
     */
    public static void proccessHypensApache(String input, String output, final Map<String, String> notes,
                                            final int threads) throws Exception {
        final long started = System.currentTimeMillis();

        Fb2Extractor.epub3Pages.clear();

        LOG.d("proccessHypens2", input, output);

        ZipArchiveInputStream zipInputStream = Zips.buildZipArchiveInputStream(input);

        ArchiveEntry nextEntry = null;

        File outputFile = new File(output);

        try {
            Objects.requireNonNull(outputFile.getParentFile())
                   .mkdirs();
        }catch (Exception ignored){

        }

        final EpubZipWriter zos = new EpubZipWriter(outputFile);
        final RandomAccessFile source = new RandomAccessFile(input, "r");

        HypenUtils.applyLanguage(AppSP.get().hypenLang);

        List<String> spine = new ArrayList<>();
        Map<String, String> manifest = new HashMap<>();
        final String opf = zipInputStream.getPackagePath();
        final Set<String> navigation = navigationDocuments(input, opf);
        if (AppState.get().isReferenceMode) {
            while ((nextEntry = zipInputStream.getNextEntry()) != null) {
                String name = nextEntry.getName().toLowerCase(Locale.US);
                if (isPackage(nextEntry, name, opf)) {

                    XmlPullParser xpp = XmlParser.buildPullParser();
                    xpp.setInput(zipInputStream, "utf-8");

                    int eventType = xpp.getEventType();

                    while (eventType != XmlPullParser.END_DOCUMENT) {
                        if (eventType == XmlPullParser.START_TAG) {
                            if ("item".equals(xpp.getName())) {
                                String id = xpp.getAttributeValue(null, "id");
                                String href = xpp.getAttributeValue(null, "href");
                                String nav = xpp.getAttributeValue(null, "properties");

                                manifest.put(href, id);
                                LOG.d("isReferenceMode-manifest", id, href);

                            } else if ("itemref".equals(xpp.getName())) {
                                final String idref = xpp.getAttributeValue(null, "idref");
                                final String linear = xpp.getAttributeValue(null, "linear");
                                if ("no".equals(linear)) {
                                    LOG.d("isReferenceMode-itemref skip", idref);
                                } else {
                                    spine.add(idref);
                                }
                                LOG.d("isReferenceMode-itemref", idref);
                            }
                        }
                        eventType = xpp.next();
                    }
                }
            }
            zipInputStream.close();
            zipInputStream = Zips.buildZipArchiveInputStream(input);
        }

        final List<SimpleMeta> replacements = AppData.get().getAllTextReplaces();

        final AtomicInteger threadNumber = new AtomicInteger();
        final ExecutorService pool = threads <= 1 ? null : Executors.newFixedThreadPool(threads, runnable -> {
            final Thread thread = new Thread(runnable, "EpubConvert-" + threadNumber.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        final ArrayDeque<Pending> queue = new ArrayDeque<>();
        long queuedBytes = 0;
        int converted = 0;

        try {
            while ((nextEntry = zipInputStream.getNextEntry()) != null) {
                if (TempHolder.get().loadingCancelled.get()) {
                    break;
                }
                final String name = nextEntry.getName();
                String nameLow = name.toLowerCase(Locale.US);

                final AbstractFileHeader header = nextEntry.getHeader();
                final int dosTime = (int) header.getLastModifiedTime();
                Future<byte[]> content = null;
                AbstractFileHeader original = null;
                final long size;
                if (nameLow.contains("encryption.xml") || //
                        nameLow.contains("container.xml") || //
                        isNavigation(header.getFileName(), navigation) || //
                        !isRewritten(nameLow)
                ) {
                    // Written as it is
                    if (EpubZipWriter.canCopy(header)) {
                        if (queue.isEmpty() && zos.copy(name, header, source)) {
                            continue;
                        }
                        if (!queue.isEmpty()) {
                            original = header;
                        }
                    }
                    if (original == null) {
                        final byte[] bytes = readEntry(zipInputStream);
                        if (queue.isEmpty()) {
                            zos.stored(name, bytes, dosTime);
                            continue;
                        }
                        content = done(bytes);
                    }
                    // A copy is read when written and holds no memory meanwhile
                    size = original != null ? 0 : nextEntry.getSize();
                } else if (nameLow.endsWith(".css")) {
                    BufferedReader in = new BufferedReader(new StringReader(decode(readEntry(zipInputStream))));
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    PrintWriter writer = new PrintWriter(out);
                    String line;
                    boolean skipInvalidCss = false;

                    while ((line = in.readLine()) != null) {
                        if (line.indexOf('.', 200) > 0) {
                            skipInvalidCss = true;
                            break;
                        }
                        writer.println(line);
                    }
                    writer.close();

                    LOG.d("Skip skipInvalidCss", name, skipInvalidCss);
                    if (skipInvalidCss) {
                        continue;
                    }
                    final byte[] bytes = out.toByteArray();
                    content = done(bytes);
                    size = bytes.length;
                } else if (nameLow.endsWith("html") || nameLow.endsWith("htm") || nameLow.endsWith("xml")) {

                    int count = 0;
                    if (AppState.get().isReferenceMode) {
                        String ch = "";
                        for (String key : manifest.keySet()) {
                            if (name.contains(key)) {
                                ch = manifest.get(key);
                                break;
                            }
                        }

                        count = spine.indexOf(ch) + 1;
                        LOG.d("isReferenceMode ok", name, ch, count);
                    }

                    final byte[] raw = readEntry(zipInputStream);
                    final int number = count;
                    final Callable<byte[]> convert = () -> {
                        ByteArrayOutputStream hStream = new ByteArrayOutputStream(raw.length + raw.length / 4);
                        Fb2Extractor.generateHyphenFileEpub(new StringReader(pageText(raw)),
                                notes, hStream, name, number, replacements);
                        return hStream.toByteArray();
                    };
                    if (pool != null) {
                        content = pool.submit(convert);
                    } else {
                        final FutureTask<byte[]> here = new FutureTask<>(convert);
                        here.run();
                        content = here;
                    }
                    // What it is held as until written, the converted copy being a little bigger
                    size = 2L * raw.length;
                    converted++;
                } else {
                    throw new IllegalStateException(name);
                }

                queue.addLast(new Pending(name, content, original, dosTime, size));
                queuedBytes += size;

                // Out with whatever is done at the head; and when too much is waiting behind a file
                // still being converted, wait for it rather than read on
                while (!queue.isEmpty() && (queue.peekFirst().isReady()
                        || queue.size() > 4 * threads || queuedBytes > MAX_PENDING_BYTES)) {
                    final Pending head = queue.pollFirst();
                    queuedBytes -= head.size;
                    writePending(zos, source, input, head);
                }
            }

            while (!queue.isEmpty()) {
                writePending(zos, source, input, queue.pollFirst());
            }
        } finally {
            if (pool != null) {
                pool.shutdownNow();
            }
            zipInputStream.close();
            source.close();
            zos.close();
        }
        LOG.d("proccessHypens converted", converted, "files on", threads, "threads in",
                (System.currentTimeMillis() - started) + "ms");

    }

    public static File extractAttachment(File bookPath, String attachmentName) {
        LOG.d("Begin extractAttachment", bookPath.getPath(), attachmentName);
        try {

            InputStream in = new FileInputStream(bookPath);
            ZipInputStream zipInputStream = new ZipInputStream(in);

            ZipEntry nextEntry = null;
            while ((nextEntry = zipInputStream.getNextEntry()) != null) {
                if (TempHolder.get().loadingCancelled.get()) {
                    break;
                }
                if (nextEntry.getName().equals(attachmentName)) {
                    if (attachmentName.contains("/")) {
                        attachmentName = attachmentName.substring(attachmentName.lastIndexOf("/") + 1);
                    }
                    File extractMedia = new File(CacheZipUtils.ATTACHMENTS_CACHE_DIR, attachmentName);

                    LOG.d("Begin extractAttachment extract", extractMedia.getPath());

                    FileOutputStream fileOutputStream = new FileOutputStream(extractMedia);
                    OutputStream out = new BufferedOutputStream(fileOutputStream);
                    writeToStream(zipInputStream, out);
                    return extractMedia;
                }
                // zipInputStream.closeEntry();
            }

            return null;
        } catch (Exception e) {
            LOG.e(e);
            return null;
        }
    }

    public static void writeToStream(InputStream zipInputStream, OutputStream out) throws IOException {

        byte[] bytesIn = new byte[BUFFER_SIZE];
        int read = 0;
        while ((read = zipInputStream.read(bytesIn)) != -1) {
            out.write(bytesIn, 0, read);
        }
        out.close();
    }

    public static List<String> getAttachments(String inputPath) throws IOException {
        List<String> attachments = new ArrayList<String>();
        try {
            ArchiveEntry nextEntry = null;
            ZipArchiveInputStream zipInputStream = Zips.buildZipArchiveInputStream(inputPath);
            while ((nextEntry = zipInputStream.getNextEntry()) != null) {
                if (TempHolder.get().loadingCancelled.get()) {
                    return new ArrayList<>();
                }
                String name = nextEntry.getName();
                LOG.d("getAttachments", name,"finished",TempHolder.get().loadingCancelled.get());
                if (ExtUtils.isMediaContent(name)) {
                    if (nextEntry.getSize() > 0) {
                        name = name + "," + nextEntry.getSize();
                    } else if (nextEntry.getCompressedSize() > 0) {
                        name = name + "," + nextEntry.getCompressedSize();
                    } else {
                        name = name + "," + 0;
                    }
                    attachments.add(name);
                }
            }
            zipInputStream.close();
        } catch (Exception e) {
            LOG.e(e);
        }
        return attachments;
    }



    @Override
    public String getBookOverview(String path) {
        String info = "";
        try {
            ZipArchiveInputStream zipInputStream = Zips.buildZipArchiveInputStream(path);

            ArchiveEntry nextEntry = null;
            final String opf = zipInputStream.getPackagePath();

            while ((nextEntry = zipInputStream.getNextEntry()) != null) {
                String name = nextEntry.getName().toLowerCase(Locale.US);
                if (isPackage(nextEntry, name, opf)) {

                    XmlPullParser xpp = XmlParser.buildPullParser();
                    xpp.setInput(zipInputStream, "utf-8");

                    int eventType = xpp.getEventType();

                    while (eventType != XmlPullParser.END_DOCUMENT) {
                        if (eventType == XmlPullParser.START_TAG) {
                            if ("dc:description".equals(xpp.getName()) || "dcns:description".equals(xpp.getName())) {
                                info = xpp.nextText();
                                break;
                            }
                        }
                        if (eventType == XmlPullParser.END_TAG) {
                            if ("metadata".equals(xpp.getName())) {
                                break;
                            }
                        }
                        eventType = xpp.next();
                    }
                }
            }
            zipInputStream.close();
        } catch (Exception e) {
            LOG.e(e);
        }
        return info;
    }

    @Override
    public EbookMeta getBookMetaInformation(String path) {
        try {
            LOG.d("getBookMetaInformation path", path);
            ZipArchiveInputStream zipInputStream = Zips.buildZipArchiveInputStream(path);

            ArchiveEntry nextEntry = null;

            String title = null;
            String author = "";
            String subject = "";
            String series = null;
            String number = null;
            String lang = null;
            String genre = "";
            // Every date the package gives, with what it says it is the date of: the edition,
            // the original, the file's own making — the first one is not always the one meant.
            List<String[]> dates = new ArrayList<>();
            String calibreTimestamp = null;
            String publisher = "";
            String ibsn = "";
            final String opf = zipInputStream.getPackagePath();

            while ((nextEntry = zipInputStream.getNextEntry()) != null) {
                String name = nextEntry.getName().toLowerCase(Locale.US);

                if (isPackage(nextEntry, name, opf) || (opf == null && name.endsWith("meta.xml"))) {

                    XmlPullParser xpp = XmlParser.buildPullParser();
                    xpp.setInput(zipInputStream, "utf-8");

                    int eventType = xpp.getEventType();

                    while (eventType != XmlPullParser.END_DOCUMENT) {
                        if (eventType == XmlPullParser.START_TAG) {
                            if ("dc:title".equals(xpp.getName()) || "dcns:title".equals(xpp.getName())) {
                                if (title == null) {
                                    title = xpp.nextText();
                                } else {
                                    title = title + " - " + xpp.nextText();
                                }
                            }

                            if ("dc:creator".equals(xpp.getName()) || "dcns:creator".equals(xpp.getName())) {
                                author = author + ", " + xpp.nextText();
                            }

                            if ("dc:date".equals(xpp.getName()) || "dcns:date".equals(xpp.getName())) {
                                String event = PubDate.event(xpp);
                                dates.add(new String[]{event, xpp.nextText()});
                            }

                            if ("dc:subject".equals(xpp.getName()) || "dcns:subject".equals(xpp.getName())) {
                                subject = xpp.nextText() + "," + subject;
                            }

                            if ("dc:publisher".equals(xpp.getName()) || "dcns:publisher".equals(xpp.getName())) {
                                publisher = xpp.nextText();
                            }

                            if ("dc:identifier".equals(xpp.getName()) || "dcns:identifier".equals(xpp.getName())) {
                                ibsn = xpp.nextText() + "," + ibsn;
                            }

                            if (lang == null && ("dc:language".equals(xpp.getName()) || "dcns:language".equals(xpp.getName()))) {
                                lang = xpp.nextText();
                            }

                            if ("meta".equals(xpp.getName()) || "opf:meta".equals(xpp.getName())) {

                                String nameAttr = TxtUtils.nullToEmpty(xpp.getAttributeValue(null, "name"));
                                String propertyAttr = TxtUtils.nullToEmpty(xpp.getAttributeValue(null, "property"));
                                String value = TxtUtils.nullToEmpty(xpp.getAttributeValue(null, "content"));


                                if (propertyAttr.equals("belongs-to-collection")) {
                                    series = xpp.nextText();
                                    LOG.d("belongs-to-collection series", series);
                                } else if (propertyAttr.equals("group-position")) {
                                    number = xpp.nextText();
                                    LOG.d("belongs-to-collection group-position number", number);
                                } else if (nameAttr.endsWith(":series")) {
                                    series = value;
                                } else if (nameAttr.endsWith(":series_index")) {
                                    number = value;
                                } else if ("calibre:timestamp".equals(nameAttr)) {
                                    calibreTimestamp = value;
                                } else if ("calibre:user_metadata:#genre".equals(nameAttr)) {
                                    LOG.d("userGenre", value);
                                    try {
                                        LinkedJSONObject obj = new LinkedJSONObject(value);
                                        try {
                                            genre = obj.getString("#value#");
                                        } catch (JSONException e) {
                                            JSONArray jsonArray = obj.getJSONArray("#value#");
                                            String res = "";
                                            for (int i = 0; i < jsonArray.length(); i++) {
                                                res = res + "," + jsonArray.getString(i);
                                            }
                                            genre = TxtUtils.replaceFirst(res, ",", "");
                                            LOG.d("userGenre-list", genre);
                                        }
                                    } catch (Exception e) {
                                        LOG.e(e);
                                    }
                                }

                                if ("librera:user_metadata:#genre".equals(nameAttr)) {
                                    LOG.d("librera-userGenre", value);
                                    try {
                                        genre = value;
                                    } catch (Exception e) {
                                        LOG.e(e);
                                    }
                                }

                            }
                        }
                        if (eventType == XmlPullParser.END_TAG) {
                            if ("metadata".equals(xpp.getName())) {
                                break;
                            }
                        }
                        eventType = xpp.next();
                    }
                }
            }
            zipInputStream.close();

            author = TxtUtils.replaceFirst(author, ", ", "");
            ibsn = TxtUtils.replaceLast(ibsn, ",", "");

            String allGenres = subject + "," + genre;

            EbookMeta ebookMeta = new EbookMeta(title, author, series, allGenres.replaceAll(",$", ""));
            try {
                if (number != null) {
                    //number = number.replace(".0", "");
                    if (number.contains(".")) {
                        ebookMeta.setsIndex((int) Float.parseFloat(number));
                    } else {
                        ebookMeta.setsIndex(Integer.parseInt(number));
                    }
                    LOG.d("epub3", series, ebookMeta.getsIndex());

                }
            } catch (Exception e) {
                title = title + " [" + number + "]";
                ebookMeta.setTitle(title);
                LOG.d(e);
            }
            ebookMeta.setLang(lang);
            String date = PubDate.published(dates);
            if (date == null) {
                ebookMeta.setYear(calibreTimestamp);
            } else {
                ebookMeta.setYear(date);
            }

            ebookMeta.setPublisher(publisher);
            ebookMeta.setIsbn(ibsn);
            // ebookMeta.setPagesCount((int) size / 1024);
            return ebookMeta;
        } catch (Exception e) {
            LOG.e(e);
            return EbookMeta.Empty();
        }
    }

    @Override
    public byte[] getBookCover(String path) {

        byte[] cover = null;
        try {
            ZipArchiveInputStream zipInputStream = Zips.buildZipArchiveInputStream(path);

            ArchiveEntry nextEntry = null;

            String coverName = null;
            String coverResource = null;
            final String opf = zipInputStream.getPackagePath();

            while (coverName == null && (nextEntry = zipInputStream.getNextEntry()) != null) {
                String name = nextEntry.getName().toLowerCase(Locale.US);
                if (isPackage(nextEntry, name, opf)) {
                    XmlPullParser xpp = XmlParser.buildPullParser();
                    xpp.setInput(zipInputStream, "utf-8");

                    int eventType = xpp.getEventType();

                    while (eventType != XmlPullParser.END_DOCUMENT) {
                        if (eventType == XmlPullParser.START_TAG) {
                            if ("meta".equals(xpp.getName()) && "cover".equals(xpp.getAttributeValue(null, "name"))) {
                                coverResource = xpp.getAttributeValue(null, "content");
                            }
                            if ("item".equals(xpp.getName()) && "cover-image".equals(xpp.getAttributeValue(null, "properties"))) {
                                coverName = xpp.getAttributeValue(null, "href");
                                if (coverName != null && coverName.endsWith(".svg")) {
                                    coverName = null;
                                }
                                break;
                            }

                            if (coverResource != null && "item".equals(xpp.getName()) && coverResource.equals(xpp.getAttributeValue(null, "id"))) {
                                coverName = xpp.getAttributeValue(null, "href");
                                if (coverName != null && coverName.endsWith(".svg")) {
                                    coverName = null;
                                }
                                break;
                            }
                        }
                        eventType = xpp.next();
                    }
                }
            }
            LOG.d("Covers-", "Book:", path);
            LOG.d("Covers-", "coverName:", coverName);
            if (coverName != null) {
                zipInputStream.close();

                zipInputStream = Zips.buildZipArchiveInputStream(path);
                while ((nextEntry = zipInputStream.getNextEntry()) != null) {
                    String name = nextEntry.getName();
                    if (name.equals(coverName) || name.equals("OEBPS/" + coverName)) { //EQUALS
                        LOG.d("Covers-", "EQ:", name);
                        cover = BaseExtractor.getEntryAsByte(zipInputStream);
                        break;
                    }
                }
                if (cover == null) {
                    zipInputStream.close();

                    zipInputStream = Zips.buildZipArchiveInputStream(path);
                    while ((nextEntry = zipInputStream.getNextEntry()) != null) {
                        String name = nextEntry.getName();
                        if (name.endsWith(coverName)) { // CONTAIN
                            LOG.d("Covers-", "END:", name, coverName);
                            cover = BaseExtractor.getEntryAsByte(zipInputStream);
                            break;
                        }
                    }
                }
            }

            if (cover == null) {
                LOG.d("Covers-", "OTHER:");
                zipInputStream.close();

                zipInputStream = Zips.buildZipArchiveInputStream(path);
                while ((nextEntry = zipInputStream.getNextEntry()) != null) {
                    String name = nextEntry.getName().toLowerCase(Locale.US);
                    if (name.endsWith(".jpeg") || name.endsWith(".jpg") || name.endsWith(".png")) {
                        if (name.contains("cover")) {
                            cover = BaseExtractor.getEntryAsByte(zipInputStream);
                            break;
                        }

                    }
                }
            }

            if (cover == null) {
                zipInputStream.close();

                zipInputStream = Zips.buildZipArchiveInputStream(path);
                while ((nextEntry = zipInputStream.getNextEntry()) != null) {
                    String name = nextEntry.getName().toLowerCase(Locale.US);
                    if (name.endsWith(".jpeg") || name.endsWith(".jpg") || name.endsWith(".png")) {
                        cover = BaseExtractor.getEntryAsByte(zipInputStream);
                        break;
                    }
                }
            }

            zipInputStream.close();

        } catch (Exception e) {
            LOG.e(e);
        }
        return cover;
    }

    @Override
    public Map<String, String> getFooterNotes(String inputPath) {
        return getFooterNotes(inputPath, AppState.get().isJavaZip);
    }

    // java.util.zip opens entries faster, zip4j works better on some old Android versions and reads
    // the files java.util.zip rejects
    public Map<String, String> getFooterNotes(String inputPath, boolean javaZip) {
        LOG.d("getNotes getFooterNotes", inputPath, javaZip);

        Map<String, String> notes = new HashMap<String, String>();
        ZipFile zip = null;
        if (javaZip) {
            try {
                zip = new ZipFile(inputPath);
            } catch (Throwable e) {
                LOG.e(e, "java.util.zip", inputPath);
            }
        }
        try {
            if (zip != null) {
                return getFooterNotes(javaZipEntries(zip), notes);
            }
            net.lingala.zip4j.ZipFile zip4j = new net.lingala.zip4j.ZipFile(inputPath);
            try {
                return getFooterNotes(zip4jEntries(zip4j), notes);
            } finally {
                zip4j.close();
            }
        } catch (Throwable e) {
            LOG.e(e);
            return notes;
        } finally {
            if (zip != null) {
                try {
                    zip.close();
                } catch (IOException e) {
                    LOG.e(e);
                }
            }
        }
    }

    // the files of a book by name, in the order ZipArchiveInputStream gives them
    private interface Entries {
        List<String> names();

        InputStream open(String name) throws IOException;
    }

    private static Entries javaZipEntries(final ZipFile zip) {
        final List<String> names = new ArrayList<String>();
        Enumeration<? extends ZipEntry> all = zip.entries();
        while (all.hasMoreElements()) {
            names.add(all.nextElement().getName());
        }
        sortNames(names);
        return new Entries() {
            @Override
            public List<String> names() {
                return names;
            }

            @Override
            public InputStream open(String name) throws IOException {
                return zip.getInputStream(zip.getEntry(name));
            }
        };
    }

    private static Entries zip4jEntries(final net.lingala.zip4j.ZipFile zip) throws IOException {
        final Map<String, FileHeader> headers = new HashMap<String, FileHeader>();
        for (FileHeader header : zip.getFileHeaders()) {
            headers.put(header.getFileName(), header);
        }
        final List<String> names = new ArrayList<String>(headers.keySet());
        sortNames(names);
        return new Entries() {
            @Override
            public List<String> names() {
                return names;
            }

            @Override
            public InputStream open(String name) throws IOException {
                return zip.getInputStream(headers.get(name));
            }
        };
    }

    private static void sortNames(List<String> names) {
        Collections.sort(names, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                try {
                    return FileMetaComparators.naturalOrderComparator.compare(a, b);
                } catch (Exception e) {
                    return 0;
                }
            }
        });
    }

    private static Map<String, String> getFooterNotes(Entries entries, Map<String, String> notes) {
        // pass 1: footnote links like <a href="notes.xhtml#n1">[1]</a> in OEBPS/ch1.xhtml,
        // kept as "OEBPS/notes.xhtml" -> "n1" -> ["[1]#OEBPS/ch1.xhtml"]
        Map<String, Map<String, List<String>>> links = new HashMap<String, Map<String, List<String>>>();
        FooterLinks found = new FooterLinks(links);
        List<String> documents = new ArrayList<String>();
        for (String name : entries.names()) {
            if (TempHolder.get().loadingCancelled.get()) {
                return new HashMap<String, String>();
            }
            if (!isDocument(name)) {
                continue;
            }
            documents.add(name);
            try {
                InputStream in = entries.open(name);
                try {
                    findFooterLinks(readText(in), name, found);
                } finally {
                    in.close();
                }
            } catch (Exception e) {
                LOG.e(e, name);
            }
        }

        // pass 2: text of the linked elements, parsing only the files that have them
        Map<String, Map<String, List<String>>> targets = resolveTargets(links, documents);
        for (String name : documents) {
            Map<String, List<String>> ids = targets.get(name);
            if (ids == null) {
                continue;
            }
            if (TempHolder.get().loadingCancelled.get()) {
                return new HashMap<String, String>();
            }
            try {
                InputStream in = entries.open(name);
                try {
                    collectNotes(Jsoup.parse(readText(in), "", Parser.xmlParser()), ids, notes, found.unsure);
                } finally {
                    in.close();
                }
            } catch (Exception e) {
                LOG.e(e, name);
            }
        }
        notes.keySet().removeAll(found.ambiguous);
        return notes;
    }

    /** The links to footnotes found in a book's files. */
    private static final class FooterLinks {
        /** A file to an id in it to the keys its text is noted under. */
        final Map<String, Map<String, List<String>>> links;
        /** A key like "1#OEBPS/ch1.xhtml" to where the first link with that text leads. */
        final Map<String, String> targets = new HashMap<String, String>();
        /** Such keys that lead to more than one place: every "*" of a chapter. */
        final Set<String> ambiguous = new HashSet<String>();
        /** "id#key" of links nothing but their look says are footnotes: the target has to look so too. */
        final Set<String> unsure = new HashSet<String>();

        FooterLinks(Map<String, Map<String, List<String>>> links) {
            this.links = links;
        }

        void add(String file, String id, String textKey) {
            Map<String, List<String>> ids = links.get(file);
            if (ids == null) {
                ids = new HashMap<String, List<String>>();
                links.put(file, ids);
            }
            List<String> textKeys = ids.get(id);
            if (textKeys == null) {
                textKeys = new ArrayList<String>(1);
                ids.put(id, textKeys);
            }
            if (!textKeys.contains(textKey)) {
                textKeys.add(textKey);
            }
        }
    }

    /**
     * The key of the note a link leads to, for links whose text is not in brackets: by the link as
     * it is written in the file, as more than one "*" of a chapter can lead to different notes.
     */
    static String linkKey(String href, String name) {
        return "@" + href + "#" + name;
    }

    // an id used more than once, like a list <div id="n1"> around <a id="n1">[1]</a>, gives the element
    // whose text is the link text, else the first one
    private static void collectNotes(Document parse, Map<String, List<String>> ids, Map<String, String> notes,
                                     Set<String> unsure) {
        Map<Element, String> parentText = new IdentityHashMap<Element, String>();
        Map<String, Integer> matches = new HashMap<String, Integer>();
        for (Element item : parse.select("[id]")) {
            String id = item.attr("id");
            List<String> textKeys = ids.get(id);
            if (textKeys == null) {
                continue;
            }
            String text = item.text();
            for (String textKey : textKeys) {
                String pair = id + "#" + textKey;
                if (unsure.contains(pair) && !isNote(item)) {
                    continue;
                }
                String label = textKey.substring(0, textKey.lastIndexOf('#'));
                int match = match(text, label);
                Integer best = matches.get(pair);
                if (best == null || match > best) {
                    matches.put(pair, match);
                    notes.put(textKey, noteValue(item, text, label, ids, parentText));
                }
            }
        }
    }

    private static int match(String text, String label) {
        text = text.replace(TxtUtils.NON_BREAKE_SPACE, " ").trim();
        if (text.equals(label)) {
            return 2;
        }
        return text.startsWith(label) ? 1 : 0;
    }

    private static boolean isDocument(String name) {
        String nameLow = name.toLowerCase(Locale.US);
        return nameLow.endsWith("html") || nameLow.endsWith("htm") || nameLow.endsWith("xml");
    }

    // whether the book says an element is a note, or names it as one
    private static boolean isNote(Element item) {
        String own = (item.attr("epub:type") + " " + item.attr("role") + " " + item.attr("class") + " " + item.id())
                .toLowerCase(Locale.US);
        if (own.contains("ref") || own.contains("back")) {
            return false; // the place in the text the note goes back to
        }
        if (own.contains("note") || item.id().toLowerCase(Locale.US).matches("_?f(t)?n[-_]?\\d+")) {
            return true;
        }
        Element parent = item.parent();
        for (int i = 0; i < 3 && parent != null; i++, parent = parent.parent()) {
            String names = (parent.attr("epub:type") + " " + parent.attr("role") + " " + parent.attr("class") + " " + parent.id())
                    .toLowerCase(Locale.US);
            if (names.contains("note") && !names.contains("noteref")) {
                return true;
            }
        }
        return false;
    }

    // text of the linked element; one that is only a mark like "[1]" gets the text after it or of its
    // paragraph, up to the next note
    private static String noteValue(Element item, String text, String label, Map<String, List<String>> ids,
                                    Map<Element, String> parentText) {
        int min = 20;
        String value = text;
        if (value.trim().length() >= min || hasOwnText(value, label)) {
            return value.trim();
        }
        if (!isListOfNotes(item.parent(), ids)) {
            // Marks in running text: a link back from the notes, which shows the paragraph it goes to
            ids = blockNotes(item, ids);
        }
        Element sibling = item.nextElementSibling();
        boolean nextNote = isOtherNote(sibling, ids);
        if (!nextNote) {
            value = value + " " + (sibling == null ? "" : sibling.text());
            if (value.trim().length() < min) {
                Element next = sibling == null ? null : sibling.nextElementSibling();
                nextNote = isOtherNote(next, ids);
                value = value + " " + (next == null || nextNote ? "" : next.text());
            }
        }
        if (value.trim().length() >= min) {
            return value.trim();
        }
        if (nextNote) {
            // The notes follow each other in one element: the text between this one and the next
            String after = textAfter(item, ids);
            if (!after.isEmpty()) {
                return (text.trim() + " " + after).trim();
            }
        }
        Element parent = item.parent();
        if (parent != null && !(parent instanceof Document) && !hasOtherNote(parent, item, ids)) {
            String parentValue = parentText.get(parent);
            if (parentValue == null) {
                parentValue = parent.text();
                parentText.put(parent, parentValue);
            }
            value = value + " " + parentValue;
        }
        return value.trim();
    }

    // whether the element begins with a note, as one that holds nothing else does
    private static boolean isListOfNotes(Element parent, Map<String, List<String>> ids) {
        if (parent == null) {
            return false;
        }
        for (Node node : parent.childNodes()) {
            if (node instanceof TextNode && ((TextNode) node).isBlank()) {
                continue;
            }
            return node instanceof Element && isOtherNote((Element) node, ids);
        }
        return false;
    }

    // the notes among the siblings of an element, without those that are only a mark in the text
    private static Map<String, List<String>> blockNotes(Element item, Map<String, List<String>> ids) {
        Map<String, List<String>> res = new HashMap<String, List<String>>();
        Element sibling = item.nextElementSibling();
        for (int i = 0; i < 2 && sibling != null; i++, sibling = sibling.nextElementSibling()) {
            if (sibling.isBlock() || sibling.tagName().equals("aside")) {
                for (Element e : sibling.select("[id]")) {
                    if (ids.containsKey(e.id())) {
                        res.put(e.id(), ids.get(e.id()));
                    }
                }
            }
        }
        return res;
    }

    // whether there is anything but the note's own mark: "[1] See p. 4." is short and whole
    private static boolean hasOwnText(String text, String label) {
        String rest = text.replace(TxtUtils.NON_BREAKE_SPACE, " ").trim();
        String mark = label.trim();
        if (mark.length() > 2 && (mark.charAt(0) == '[' || mark.charAt(0) == '{')) {
            mark = mark.substring(1, mark.length() - 1);
        }
        int at = rest.indexOf(mark);
        if (at >= 0 && at <= 1 && !mark.isEmpty()) {
            rest = rest.substring(at + mark.length());
        } else {
            rest = rest.replaceFirst("^[\\[{(]?\\d{1,4}(?!\\d)", "");
        }
        for (int i = 0; i < rest.length(); i++) {
            if (Character.isLetterOrDigit(rest.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isOtherNote(Element element, Map<String, List<String>> ids) {
        return element != null && hasOtherNote(element, null, ids);
    }

    // whether the element is, or holds, the target of a footnote link, other than the given one
    private static boolean hasOtherNote(Element element, Element item, Map<String, List<String>> ids) {
        for (Element e : element.select("[id]")) {
            if (e != item && ids.containsKey(e.id()) && (item == null || !e.id().equals(item.id()))
                    && (item == null || e != element)) {
                return true;
            }
        }
        return false;
    }

    private static String textAfter(Element item, Map<String, List<String>> ids) {
        StringBuilder out = new StringBuilder();
        for (Node node = item.nextSibling(); node != null; node = node.nextSibling()) {
            if (node instanceof TextNode) {
                out.append(((TextNode) node).text());
            } else if (node instanceof Element) {
                if (isOtherNote((Element) node, ids)) {
                    break;
                }
                out.append(' ').append(((Element) node).text());
            }
        }
        return out.toString().trim();
    }

    // <a href="...#id">text</a> with a footnote text like [1], or one that is said to be a note's
    // reference (epub:type="noteref"), found without building a DOM
    private static void findFooterLinks(String html, String name, FooterLinks links) {
        int length = html.length();
        int noteref = -1;
        int comment = html.indexOf("<!--");
        int hash = -1;
        int i = 0;
        while ((i = html.indexOf("<a", i)) >= 0) {
            if (comment >= 0 && comment < i) {
                int commentEnd = html.indexOf("-->", comment + 4);
                if (commentEnd < 0) {
                    return;
                }
                comment = html.indexOf("<!--", commentEnd + 3);
                if (i < commentEnd + 3) {
                    i = commentEnd + 3;
                }
                continue;
            }
            int start = i;
            i += 2;
            if (i >= length || !isSpace(html.charAt(i))) {
                continue; // <abbr>, <aside>, <a> without attributes
            }
            int tagEnd = tagEnd(html, i);
            if (tagEnd < 0) {
                return;
            }
            i = tagEnd + 1;
            if (html.charAt(tagEnd - 1) == '/') {
                continue; // <a id="x"/>
            }
            if (hash < start) {
                hash = html.indexOf('#', start);
                if (hash < 0) {
                    return; // no more links to an #id
                }
            }
            if (hash > tagEnd) {
                continue;
            }
            int close = closingTag(html, i);
            if (close < 0) {
                return;
            }
            int closeEnd = html.indexOf('>', close);
            if (closeEnd < 0) {
                return;
            }
            if (noteref < start) {
                noteref = html.indexOf("noteref", start);
                noteref = noteref < 0 ? length : noteref;
            }
            boolean isNoteref = noteref < tagEnd;
            boolean unsure = !isNoteref && looksLikeReference(html, start, i, close);
            if (!isNoteref && !unsure && !hasFooterNoteChars(html, i, close)) {
                continue;
            }

            String text = null;
            String href = null;
            if (isPlainText(html, i, close)) {
                href = plainHref(html, start + 2, tagEnd);
                text = html.substring(i, close);
            }
            if (href == null) {
                Element a = Jsoup.parse(html.substring(start, closeEnd + 1), "", Parser.xmlParser()).selectFirst("a[href]");
                if (a == null) {
                    continue;
                }
                text = a.text();
                href = a.attr("href");
            }
            i = closeEnd + 1;
            addFooterLink(links, name, href, text, isNoteref, unsure);
        }
    }

    // a raised number, or a mark like "*": how references look in books that do not say what they are
    private static boolean looksLikeReference(String html, int start, int from, int to) {
        if (to - from > 80) {
            return false;
        }
        String label = html.substring(from, to).replaceAll("<[^>]*>", "").trim();
        if (label.isEmpty() || label.length() > 4) {
            return false;
        }
        boolean marks = true;
        boolean digits = true;
        for (int i = 0; i < label.length(); i++) {
            char c = label.charAt(i);
            marks &= "*\u2020\u2021\u00a7\u00b6".indexOf(c) >= 0;
            digits &= c >= '0' && c <= '9';
        }
        if (marks || !digits) {
            return marks;
        }
        if (html.substring(from, to).contains("<sup")) {
            return true;
        }
        int before = html.lastIndexOf('<', start - 1);
        return before >= 0 && html.startsWith("<sup", before);
    }

    private static void addFooterLink(FooterLinks links, String name, String href, String text, boolean isNoteref,
                                      boolean unsure) {
        int sharp = href.indexOf('#');
        if (sharp < 0) {
            return;
        }
        boolean brackets = TxtUtils.isFooterNote(text);
        String label = text.replace(TxtUtils.NON_BREAKE_SPACE, " ").trim();
        if (!brackets && (!isNoteref && !unsure || label.isEmpty() || label.length() > 30)) {
            return;
        }
        String file = href.substring(0, sharp);
        String target = file.isEmpty() ? name : resolvePath(name, file);
        if (target == null) {
            return;
        }
        List<String> keys = new ArrayList<String>(2);
        if (brackets) {
            keys.add(text + "#" + name);
        } else {
            String key = label + "#" + name;
            String first = links.targets.get(key);
            if (first == null) {
                links.targets.put(key, href);
            } else if (!first.equals(href)) {
                links.ambiguous.add(key);
            }
            keys.add(key);
            keys.add(linkKey(href, name));
        }
        String id = href.substring(sharp + 1);
        for (String key : keys) {
            links.add(target, id, key);
            if (unsure && !brackets) {
                links.unsure.add(id + "#" + key);
            }
            if (id.indexOf('%') >= 0) {
                String decoded = decodeUrl(id);
                links.add(target, decoded, key);
                if (unsure && !brackets) {
                    links.unsure.add(decoded + "#" + key);
                }
            }
        }
    }

    private static String decodeUrl(String url) {
        if (url.indexOf('%') < 0) {
            return url;
        }
        try {
            return URLDecoder.decode(url.replace("+", "%2B"), "UTF-8");
        } catch (Exception e) {
            return url; // keep it as it is
        }
    }

    // the zip entry a link points to, relative to the linking file; null for external links
    static String resolvePath(String base, String href) {
        if (href.indexOf(':') >= 0) {
            return null;
        }
        int query = href.indexOf('?');
        if (query >= 0) {
            href = href.substring(0, query);
        }
        href = decodeUrl(href);
        String path;
        if (href.startsWith("/")) {
            path = href.substring(1);
        } else {
            int slash = base.lastIndexOf('/');
            path = slash < 0 ? href : base.substring(0, slash + 1) + href;
        }
        if (!path.contains("./") && !path.contains("//")) {
            return path;
        }
        List<String> parts = new ArrayList<String>();
        for (String part : path.split("/")) {
            if (part.equals("..")) {
                if (!parts.isEmpty()) {
                    parts.remove(parts.size() - 1);
                }
            } else if (!part.isEmpty() && !part.equals(".")) {
                parts.add(part);
            }
        }
        StringBuilder out = new StringBuilder(path.length());
        for (String part : parts) {
            if (out.length() > 0) {
                out.append('/');
            }
            out.append(part);
        }
        return out.toString();
    }

    // a link to a missing path falls back to a document with the same file name
    private static Map<String, Map<String, List<String>>> resolveTargets(Map<String, Map<String, List<String>>> links, List<String> documents) {
        Set<String> names = new HashSet<String>(documents);
        Map<String, String> byFileName = new HashMap<String, String>();
        for (String document : documents) {
            String fileName = document.substring(document.lastIndexOf('/') + 1);
            if (!byFileName.containsKey(fileName)) {
                byFileName.put(fileName, document);
            }
        }
        Map<String, Map<String, List<String>>> targets = new HashMap<String, Map<String, List<String>>>();
        for (Map.Entry<String, Map<String, List<String>>> link : links.entrySet()) {
            String path = link.getKey();
            String document = names.contains(path) ? path : byFileName.get(path.substring(path.lastIndexOf('/') + 1));
            if (document == null) {
                continue;
            }
            Map<String, List<String>> ids = targets.get(document);
            if (ids == null) {
                targets.put(document, link.getValue());
                continue;
            }
            for (Map.Entry<String, List<String>> id : link.getValue().entrySet()) {
                List<String> textKeys = ids.get(id.getKey());
                if (textKeys == null) {
                    ids.put(id.getKey(), id.getValue());
                } else {
                    textKeys.addAll(id.getValue());
                }
            }
        }
        return targets;
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\f';
    }

    // the '>' that ends a tag, skipping quoted attribute values
    static int tagEnd(String html, int from) {
        char quote = 0;
        for (int i = from; i < html.length(); i++) {
            char c = html.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
            } else if (c == '"' || c == '\'') {
                quote = c;
            } else if (c == '>') {
                return i;
            }
        }
        return -1;
    }

    private static int closingTag(String html, int from) {
        int i = from;
        while ((i = html.indexOf("</a", i)) >= 0) {
            int next = i + 3;
            if (next < html.length() && (html.charAt(next) == '>' || isSpace(html.charAt(next)))) {
                return i;
            }
            i = next;
        }
        return -1;
    }

    // a footnote text has a bracket, maybe written as an entity
    private static boolean hasFooterNoteChars(String html, int from, int to) {
        for (int i = from; i < to; i++) {
            char c = html.charAt(i);
            if (c == '[' || c == '{' || c == '&') {
                return true;
            }
        }
        return false;
    }

    // text that jsoup would return unchanged: no tags, entities or whitespace
    private static boolean isPlainText(String html, int from, int to) {
        for (int i = from; i < to; i++) {
            char c = html.charAt(i);
            if (c == '<' || c == '&' || c == ' ' || Character.isWhitespace(c)) {
                return false;
            }
        }
        return to > from;
    }

    // quoted href value without entities, else null to let jsoup parse the tag
    static String plainHref(String html, int from, int to) {
        int i = from;
        while ((i = html.indexOf("href", i)) >= 0 && i < to) {
            int j = i + 4;
            if (!isSpace(html.charAt(i - 1))) {
                i = j; // data-href, xlink:href
                continue;
            }
            while (j < to && isSpace(html.charAt(j))) {
                j++;
            }
            if (j >= to || html.charAt(j) != '=') {
                return null;
            }
            j++;
            while (j < to && isSpace(html.charAt(j))) {
                j++;
            }
            if (j >= to || html.charAt(j) != '"' && html.charAt(j) != '\'') {
                return null;
            }
            int end = html.indexOf(html.charAt(j), j + 1);
            if (end < 0 || end > to) {
                return null;
            }
            String value = html.substring(j + 1, end);
            return value.indexOf('&') < 0 ? value : null;
        }
        return null;
    }

    private static String readText(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64 * 1024);
        byte[] buffer = new byte[16 * 1024];
        int n;
        while ((n = in.read(buffer)) != -1) {
            bytes.write(buffer, 0, n);
        }
        return decode(bytes.toByteArray());
    }

    private static final Pattern XML_ENCODING = Pattern.compile("^(\\s*<\\?xml[^>]*?encoding\\s*=\\s*[\"'])([^\"']+)");
    private static final Pattern META_CHARSET = Pattern.compile("(<meta[^>]*?charset\\s*=\\s*[\"']?)([\\w.:-]+)", Pattern.CASE_INSENSITIVE);

    /**
     * The text of a page about to be written back as UTF-8. It is read in the encoding it is in -
     * EPUB allows UTF-16, and read as UTF-8 such a chapter came out broken - and where it says
     * which one that was, it now says UTF-8.
     */
    static String pageText(byte[] data) {
        final String text = decode(data);
        return declareUtf8(declareUtf8(text, XML_ENCODING), META_CHARSET);
    }

    private static String declareUtf8(String text, Pattern pattern) {
        final Matcher m = pattern.matcher(text).region(0, Math.min(text.length(), 2048));
        if (!m.find() || m.group(2).equalsIgnoreCase("utf-8")) {
            return text;
        }
        return text.substring(0, m.start(2)) + "UTF-8" + text.substring(m.end(2));
    }

    /** The bytes as UTF-8, or null when they are not. */
    private static String strictUtf8(byte[] data) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                                         .onMalformedInput(CodingErrorAction.REPORT)
                                         .onUnmappableCharacter(CodingErrorAction.REPORT)
                                         .decode(ByteBuffer.wrap(data)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    // BOM or the zeros of UTF-16, then UTF-8 if it is that, whatever it says, then encoding="..." of
    // the XML declaration or charset= of a meta tag, else UTF-8 with what can't be read replaced
    static String decode(byte[] data) {
        int n = data.length;
        if (n >= 2 && (data[0] & 0xFF) == 0xFE && (data[1] & 0xFF) == 0xFF) {
            return new String(data, 2, n - 2, StandardCharsets.UTF_16BE);
        }
        if (n >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xFE) {
            return new String(data, 2, n - 2, StandardCharsets.UTF_16LE);
        }
        if (n >= 3 && (data[0] & 0xFF) == 0xEF && (data[1] & 0xFF) == 0xBB && (data[2] & 0xFF) == 0xBF) {
            return new String(data, 3, n - 3, StandardCharsets.UTF_8);
        }
        if (n >= 4 && data[0] == '<' && data[1] == 0 && data[2] != 0 && data[3] == 0) {
            return new String(data, StandardCharsets.UTF_16LE);
        }
        if (n >= 4 && data[0] == 0 && data[1] == '<' && data[2] == 0 && data[3] != 0) {
            return new String(data, StandardCharsets.UTF_16BE);
        }
        String utf8 = strictUtf8(data);
        String head = new String(data, 0, Math.min(n, 1024), StandardCharsets.ISO_8859_1);
        int i = head.indexOf("encoding=");
        int from = i + "encoding=".length();
        if (i < 0) {
            i = head.indexOf("charset=");
            from = i + "charset=".length();
        }
        if (i >= 0) {
            while (from < head.length() && (head.charAt(from) == '"' || head.charAt(from) == '\'')) {
                from++;
            }
            int to = from;
            while (to < head.length() && (Character.isLetterOrDigit(head.charAt(to)) || "-_.:".indexOf(head.charAt(to)) >= 0)) {
                to++;
            }
            String charset = head.substring(from, to);
            // ISO-2022 is all ASCII bytes, so it passes for UTF-8
            if (utf8 == null || charset.toLowerCase(Locale.US).startsWith("iso-2022")) {
                try {
                    return new String(data, Charset.forName(charset));
                } catch (Exception e) {
                    // unknown charset
                }
            }
        }
        return utf8 != null ? utf8 : new String(data, StandardCharsets.UTF_8);
    }

}
