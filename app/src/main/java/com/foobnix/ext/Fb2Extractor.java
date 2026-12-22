package com.foobnix.ext;

import android.graphics.Bitmap;
import android.text.TextUtils;
import android.util.Base64;

import com.BaseExtractor;
import com.bumptech.glide.Glide;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.foobnix.LibreraApp;
import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.hypen.HypenUtils;
import com.foobnix.model.AppData;
import com.foobnix.model.AppSP;
import com.foobnix.model.AppState;
import com.foobnix.model.SimpleMeta;
import com.foobnix.pdf.info.ExtUtils;
import com.foobnix.pdf.info.model.BookCSS;
import com.foobnix.pdf.info.model.OutlineLinkWrapper;
import com.foobnix.sys.TempHolder;

import org.ebookdroid.core.codec.OutlineLink;
import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.ArrayDeque;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class Fb2Extractor extends BaseExtractor {
    public static final String FOOTER_NOTES_SIGN = "***";
    public static final String FOOTER_AFTRER_BOODY = "[!]";

    public static final String DIVIDER = "~@~";
    private static final int BUFFER_SIZE = 16 * 1024;
    public static String container_xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" + //
            "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">\n" + //
            "  <rootfiles>\n" + //
            "    <rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/>\n" + //
            "  </rootfiles>\n" + //
            "</container>";//
    public static String content_opf = "<?xml version=\"1.0\"?>\n" + //
            "<package version=\"2.0\" unique-identifier=\"uid\" xmlns=\"http://www.idpf.org/2007/opf\">\n" + //
            " <metadata xmlns:opf=\"http://www.idpf.org/2007/opf\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n" + //
            "  <dc:title>%title%</dc:title>\n" + //
            "  <dc:creator>%creator%</dc:creator>\n" + //
            "<meta name=\"cover\" content=\"cover.jpg\" />\n" + //
            " </metadata>\n" + //
            "\n" + "<manifest>\n" + //
            "  <item id=\"idBookFb2\" href=\"fb2.fb2\" media-type=\"application/xhtml+xml\"/>\n" + //
            "  <item id=\"idResourceFb2\" href=\"fb2.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n" + //
            " </manifest>\n" + //
            " \n" + //
            "<spine toc=\"idResourceFb2\">\n" + //
            "  <itemref idref=\"idBookFb2\"/>\n" + //
            "</spine>\n" + //
            "</package>";//
    public static String NCX = "<?xml version=\"1.0\"?>\n" + //
            "<ncx version=\"2005-1\" xml:lang=\"en\" xmlns=\"http://www.daisy.org/z3986/2005/ncx/\">\n" + //
            " <head>\n" + //
            " </head>\n" + //
            " <docTitle>\n" + //
            "  <text>title</text>\n" + //
            " </docTitle>\n" + //
            " <navMap>" + //
            "%nav% \n" + //
            "   \n" + //
            " </navMap>\n" + //
            "</ncx>";//
    /**
     * The printed page numbers an EPUB 3 marks, by page, for the contents. Sorted, and written by
     * every thread an EPUB is converted on (EpubExtractor).
     */
    public static final Map<Integer, String> epub3Pages = new ConcurrentSkipListMap<>();
    static Fb2Extractor inst = new Fb2Extractor();
    static Pattern pattern = Pattern.compile("<a id=\"page(\\d+)\"");
    public Map<String, String> genresRus = new HashMap<>();

    private Fb2Extractor() {
    }

    public static Fb2Extractor get() {
        return inst;
    }

    public static boolean convertFolderToEpub(File inputFolder, File outputFile, String author, String title, List<OutlineLink> outline) {

        try {
            ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(outputFile));
            zos.setLevel(0);

            writeToZip(zos, "mimetype", "application/epub+zip");
            writeToZip(zos, "META-INF/container.xml", container_xml);


            String meta = content_opf.replace("fb2.fb2", "temp" + ExtUtils.REFLOW_HTML);

            if (author != null) {
                author = TextUtils.htmlEncode(author);
                meta = meta.replace("%creator%", author);
            }
            if (title != null) {
                title = TextUtils.htmlEncode(title);
                meta = meta.replace("%title%", title);
            }

            // the images are listed for foliate to load, as it reads nothing the manifest leaves out
            final File[] files = inputFolder.listFiles();
            final StringBuilder manifest = new StringBuilder();
            int images = 0;
            for (File file : files) {
                final String name = file.getName();
                if (name.endsWith(".jpg") || name.endsWith(".png")) {
                    manifest.append("  <item id=\"img").append(++images).append("\" href=\"").append(name)
                            .append("\" media-type=\"image/").append(name.endsWith(".jpg") ? "jpeg" : "png").append("\"/>\n");
                }
            }
            writeToZip(zos, "OEBPS/content.opf", meta.replace(" </manifest>", manifest + " </manifest>"));
            if (TxtUtils.isListNotEmpty(outline)) {
                writeToZip(zos, "OEBPS/fb2.ncx", genetateNCXbyOutline(outline));
            }

            for (File file : files) {
                writeToZip(zos, "OEBPS/" + file.getName(), new FileInputStream(file));
            }

            LOG.d("Fb2Context convert true");
            zos.close();
            return true;
        } catch (Exception e) {
            LOG.d("Fb2Context convert false error");
            LOG.e(e);
        }
        LOG.d("Fb2Context convert false");
        return false;
    }

    public static String accurateLine(String line) {
        if (BookCSS.get().documentStyle == BookCSS.STYLES_ONLY_USER) {
            line = line.replace(TxtUtils.NON_BREAKE_SPACE, " ");
            line = line.replace(">" + TxtUtils.LONG_DASH1 + " ", ">" + TxtUtils.LONG_DASH1 + TxtUtils.NON_BREAKE_SPACE);
            line = line.replace(">" + TxtUtils.LONG_DASH2 + " ", ">" + TxtUtils.LONG_DASH2 + TxtUtils.NON_BREAKE_SPACE);
            //line = line.replace("_", "_" + HypenUtils.SHY); //break image paths
        }
        if (BookCSS.get().isEnableBBCode) {
            line = TxtUtils.convertBBCodeToHtml(line);
        }
        return line;
    }

    public static void generateHyphenFileEpub(Reader inputStream, Map<String, String> notes, OutputStream out, String name, int number, List<SimpleMeta> replacements) throws Exception {
        BufferedReader input = new BufferedReader(inputStream);


        PrintWriter writer = new PrintWriter(out);
        String line;

        HypenUtils.resetTokenizer();

        // Read once per file, not on every line: AppState.get() takes a lock, and the files of an
        // EPUB are converted on several threads at once
        final AppState state = AppState.get();
        final boolean footerNotesInText = state.isShowFooterNotesInText;
        final boolean showPageNumbers = state.isShowPageNumbers;
        final boolean referenceMode = state.isReferenceMode;
        final boolean characterEncoding = state.isCharacterEncoding;
        final String encoding = state.characterEncoding;
        final boolean bionic = state.isBionicMode;
        final boolean textReplacement = state.isEnableTextReplacement;
        final boolean hyphens = BookCSS.get().isAutoHypens;
        final boolean isProcess = textReplacement || (hyphens && TxtUtils.isNotEmpty(AppSP.get().hypenLang));

        boolean isValidXML = false;
        boolean isValidXMLChecked = false;

        int count = 0;


        while ((line = input.readLine()) != null) {
            if (TempHolder.get().loadingCancelled.get()) {
               return;
            }
            if (!isValidXMLChecked && line.length() == 0) {
                continue;
            }

            if (!isValidXMLChecked && TxtUtils.isNotEmpty(line)) {
                isValidXMLChecked = true;
                isValidXML = line.contains("<");
                //isValidXML = line.indexOf(0) == '<';
                LOG.d("isValidXML", isValidXML);
                if (!isValidXML) {
                    writer.print("<html><body>");
                }
            }
            if (!isValidXML && TxtUtils.isEmpty(line)) {
                writer.println("<p></p>");
                continue;
            }


            if (footerNotesInText) {
                line = includeFooterNotes(line, notes, name);
            }

            // LOG.d("gen-in", line);
            line = accurateLine(line);

            if (showPageNumbers) {
                Matcher matcher = pattern.matcher(line);
                while (matcher.find()) {
                    int pageId = Integer.parseInt(matcher.group(1));
                    //LOG.d("epub3Pages 1", line);
                    line = line.replace("<a id=\"page" + pageId, "<br/><pn>page " + pageId + "</pn><br/><a id=\"page" + pageId);
                    epub3Pages.put(pageId, name + "#page" + pageId);
                    //LOG.d("epub3Pages 2", line);
                }
            }

            if (referenceMode) {

                int index = line.indexOf("<p");
                while (index >= 0) {
                    count++;
                    int p = line.indexOf(">", index) + 1;
                    line = line.substring(0, p) + "<x-small>|" + number + "." + count + "|" + TxtUtils.NON_BREAKE_SPACE + "</x-small>" + line.substring(p);
                    LOG.d("linep", line);
                    index = line.indexOf("<p", p + 10);
                }
            }

            line = processRemoteImages(line);


            if (isProcess) {
                line = HypenUtils.applyHypnes(line, replacements, bionic, hyphens, textReplacement);
            }

            if (!isValidXML) {
                writer.println("<p>");
            }
            if (!isValidXML && characterEncoding) {
                line = new String(line.getBytes("windows-1252"), encoding);
            }
            writer.println(line);

            if (!isValidXML) {
                writer.println("</p>");
            }

            // LOG.d("gen-ou", line);

        }
        if (!isValidXML) {
            writer.print("</body></html>");
        }

        writer.close();
    }

    public static String processRemoteImages(String line) {
        // Checked before the lock: it is taken for every line of every file, on each of the
        // threads a book is converted on, and almost never has anything to do
        if (BookCSS.get().documentStyle == BookCSS.STYLES_ONLY_USER && line.contains("<img src=\"http")) {
            return downloadRemoteImage(line);
        }
        return line;
    }

    private static synchronized String downloadRemoteImage(String line) {
        try {
            String imgScr = "<img src=\"";
            int i1 = line.indexOf(imgScr);
            int i2 = line.indexOf("\"", i1 + imgScr.length());
            String uri = line.substring(i1 + imgScr.length(), i2);
            LOG.d("remote-image-url", uri);

            Glide.with(LibreraApp.context).asFile().load(uri).diskCacheStrategy(DiskCacheStrategy.AUTOMATIC).submit().get();
            Bitmap submit = Glide.with(LibreraApp.context).asBitmap().diskCacheStrategy(DiskCacheStrategy.AUTOMATIC).load(uri).submit().get();


            ByteArrayOutputStream stream = new ByteArrayOutputStream();
            submit.compress(Bitmap.CompressFormat.JPEG, 100, stream);
            byte[] byteArray = stream.toByteArray();
            //submit.recycle();


            StringBuffer buffer = new StringBuffer("data:image/jpeg;base64,");
            buffer.append(net.arnx.wmf2svg.util.Base64.encode(byteArray));
            String data = buffer.toString();

            line = line.substring(0, i1 + imgScr.length()) + data + line.substring(i2);
            LOG.d("remote-image-line", line);
        } catch (Exception e) {
            LOG.e(e);
        }
        return line;
    }

    public static String includeFooterNotes(String line, Map<String, String> notes, String name) {
        if (notes == null || notes.isEmpty() || line.indexOf('[') < 0 && line.indexOf('{') < 0 && !line.contains("<a")) {
            return line;
        }
        String suffix = "#" + name;
        int length = line.length();
        StringBuilder out = null;
        int copied = 0;
        // notes of a run like "[1][2]</a></sup>" go after the whole run
        StringBuilder pending = null;
        int pendingAt = 0;
        // the note of the link being read, when its text is not in brackets, and where that starts
        String linkNote = null;
        int linkText = 0;

        int i = 0;
        while (i < length) {
            char c = line.charAt(i);
            if (c == '<') {
                int close;
                if (line.startsWith("<!--", i)) {
                    close = line.indexOf("-->", i + 4);
                    close = close < 0 ? -1 : close + 2;
                } else {
                    close = EpubExtractor.tagEnd(line, i + 1);
                }
                if (close < 0) {
                    break; // the tag goes on in the next line, the rest is not text
                }
                if (line.startsWith("<a", i) && i + 2 < length && Character.isWhitespace(line.charAt(i + 2))) {
                    final String href = EpubExtractor.plainHref(line, i + 2, close);
                    linkNote = href == null || line.charAt(close - 1) == '/' ? null : notes.get(EpubExtractor.linkKey(href, name));
                    linkText = close + 1;
                } else if (linkNote != null && line.startsWith("</a", i)) {
                    if (pending == null) {
                        pending = new StringBuilder();
                    }
                    final String label = line.substring(linkText, i).replaceAll("<[^>]*>", "").trim();
                    pending.append(" <t>[")
                           .append(TxtUtils.escapeHtml(noteText(linkNote, label)))
                           .append("]</t>");
                    linkNote = null;
                }
                if (pending != null) {
                    if (line.startsWith("</", i)) {
                        pendingAt = close + 1;
                    } else {
                        out = appendNotes(out, line, copied, pendingAt, pending);
                        copied = pendingAt;
                        pending = null;
                    }
                }
                i = close + 1;
                continue;
            }
            if (c == '[' || c == '{') {
                int end = referenceEnd(line, i);
                if (end > 0) {
                    String value = notes.get(line.substring(i, end + 1) + suffix);
                    if (value != null) {
                        if (pending == null) {
                            pending = new StringBuilder();
                        }
                        pending.append(" <t>[")
                               .append(TxtUtils.escapeHtml(noteText(value, line.substring(i + 1, end))))
                               .append("]</t>");
                        pendingAt = end + 1;
                        i = end + 1;
                        continue;
                    }
                }
            }
            if (pending != null) {
                out = appendNotes(out, line, copied, pendingAt, pending);
                copied = pendingAt;
                pending = null;
            }
            i++;
        }
        if (pending != null) {
            out = appendNotes(out, line, copied, pendingAt, pending);
            copied = pendingAt;
        }
        if (out == null) {
            return line;
        }
        return out.append(line, copied, length).toString();
    }

    private static StringBuilder appendNotes(StringBuilder out, String line, int from, int to, CharSequence notes) {
        if (out == null) {
            out = new StringBuilder(line.length() + notes.length() + 16);
        }
        return out.append(line, from, to).append(notes);
    }

    // index of the bracket closing a reference like "[12]" or "{a}", at most 4 characters inside
    private static int referenceEnd(String line, int open) {
        int limit = Math.min(line.length(), open + 6);
        for (int j = open + 1; j < limit; j++) {
            char c = line.charAt(j);
            if (c == ']' || c == '}') {
                return j;
            }
            if (c == '[' || c == '{' || c == '<') {
                return -1;
            }
        }
        return -1;
    }

    // note text without its own number: "[12] text", "{12} text", "12. text", "12) text", "12 text"
    private static String noteText(String value, String label) {
        value = value.replace(TxtUtils.NON_BREAKE_SPACE, " ").trim();
        int close = label.length() + 1;
        for (int pass = 0; pass < 2; pass++) { // "[1] {1} text"
            if (value.length() > close && (value.charAt(0) == '[' || value.charAt(0) == '{')
                    && (value.charAt(close) == ']' || value.charAt(close) == '}') && value.startsWith(label, 1)) {
                value = value.substring(close + 1).trim();
            }
        }
        if (isDigits(label) && value.startsWith(label)) {
            int end = label.length();
            if (end < value.length() && (value.charAt(end) == '.' || value.charAt(end) == ')')) {
                end++;
            }
            if (end == value.length() || Character.isWhitespace(value.charAt(end))) {
                value = value.substring(end).trim();
            }
        }
        return value;
    }

    private static boolean isDigits(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return !text.isEmpty();
    }

    @Deprecated
    private static ByteArrayOutputStream generateHyphenFileEpubOld(InputStreamReader
                                                                           inputStream) throws Exception {
        BufferedReader input = new BufferedReader(inputStream);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintWriter writer = new PrintWriter(out);
        String line;

        HypenUtils.applyLanguage(AppSP.get().hypenLang);

        while ((line = input.readLine()) != null) {
            LOG.d("gen0-in", line);
            if (TempHolder.get().loadingCancelled.get()) {
                break;
            }

            if (!line.endsWith(" ")) {
                line = line + " ";
            }

            line = accurateLine(line);

            String subLine[] = line.split("</");

            for (int i = 0; i < subLine.length; i++) {
                if (i == 0) {
                    line = subLine[i];
                } else {
                    line = "</" + subLine[i];
                }

                line = HypenUtils.applyHypnesOld2(line);
                writer.print(line);
                LOG.d("gen0-ou", line);
            }
            writer.println();

        }
        writer.close();
        return out;
    }

    public static String genetateNCX(List<String> titles) {
        StringBuilder navs = new StringBuilder();
        for (int i = 0; i < titles.size(); i++) {
            navs.append(createNavPoint(i + 1, titles.get(i)));
        }
        return NCX.replace("%nav%", navs.toString());
    }

    public static String genetateNCXbyOutline(List<OutlineLink> titles) {
        StringBuilder navs = new StringBuilder();
        for (int i = 0; i < titles.size(); i++) {
            OutlineLink link = titles.get(i);
            String titleTxt = link.getTitle();
            if (TxtUtils.isNotEmpty(titleTxt)) {
                String createNavPoint = createNavPoint(OutlineLinkWrapper.getPageNumber(link.getLink()), link.getLevel() + DIVIDER + titleTxt);
                if (link.contentSrc != null) {
                    createNavPoint = createNavPoint.replace("fb2.fb2", link.contentSrc);
                } else {
                    createNavPoint = createNavPoint.replace("fb2.fb2", "temp-reflow.html");
                }
                navs.append(createNavPoint);
            }
        }
        return NCX.replace("%nav%", navs.toString());
    }

    public static String genetateNCXbyOutlineMd(List<OutlineLink> titles) {
        StringBuilder navs = new StringBuilder();
        for (int i = 0; i < titles.size(); i++) {
            OutlineLink link = titles.get(i);
            String createNavPoint = createNavPoint(link.getLevel(), link.getLevel() + DIVIDER + link.getTitle(), link.contentSrc);
            navs.append(createNavPoint);
        }
        return NCX.replace("%nav%", navs.toString());
    }



    public static List<String> getFb2Titles(String fb2, String encoding) throws Exception {
        XmlPullParser xpp = XmlParser.buildPullParser();

        final FileInputStream inputStream = new FileInputStream(fb2);
        xpp.setInput(inputStream, encoding);
        int eventType = xpp.getEventType();

        boolean isTitle = false;
        String title = "";
        List<String> titles = new ArrayList<String>();

        int section = 0;
        int dividerSection = -1;
        String dividerLine = null;
        boolean secondBody = false;
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (TempHolder.get().loadingCancelled.get()) {
                break;
            }
            if (eventType == XmlPullParser.START_TAG) {
                if (xpp.getName().equals("section")) {
                    section++;
                }
                if (xpp.getName().equals("title")) {
                    isTitle = true;
                }
                if (xpp.getName().equals("binary")) {
                    break;
                }

                if (xpp.getName().equals("body")) {
                    if (secondBody && xpp.getAttributeCount() > 0) {
                        break;
                    }
                    secondBody = true;
                }

            } else if (eventType == XmlPullParser.END_TAG) {
                if (xpp.getName().equals("title")) {
                    isTitle = false;
                    title = "[" + xpp.getName() + "]" + title;
                    titles.add(section + DIVIDER + title);
                    title = "";
                    if (section == dividerSection) {
                        titles.remove(dividerLine);
                    }
                }
                if (xpp.getName().equals("section")) {
                    section--;
                }

            } else if (eventType == XmlPullParser.TEXT) {
                if (isTitle) {
                    title = title + " " + xpp.getText().trim();
                }
            }
            eventType = xpp.next();
        }
        inputStream.close();
        if (!titles.isEmpty() && titles.get(titles.size() - 1).endsWith(DIVIDER)) {
            titles.remove(titles.size() - 1);
        }
        if (!titles.isEmpty() && titles.get(titles.size() - 1).endsWith(FOOTER_NOTES_SIGN)) {
            titles.remove(titles.size() - 1);
        }

        return titles;
    }

    public static String findHeaderEncoding(String fb2) {
        String encoding = "UTF-8";
        try {
            InputStream encodingCheck = new FileInputStream(fb2);
            byte[] header = new byte[80];
            encodingCheck.read(header);
            if (new String(header).toLowerCase(Locale.US).contains("windows-1251")) {
                encoding = "cp1251";
            } else if (new String(header).toLowerCase(Locale.US).contains("windows-1252")) {
                encoding = "cp1252";
            }
            encodingCheck.close();
            return encoding;
        } catch (Exception e) {
            return encoding;
        }
    }

    public static String createNavPoint(int id, String text) {
        return "\n\n<navPoint id=\"toc-" + id + "\" playOrder=\"" + id + "\">\n" + //
                "<navLabel>\n" + //
                "<text>" + TxtUtils.escapeHtml(text) + "</text>\n" + //
                "</navLabel>\n" + //
                "<content src=\"fb2.fb2#" + id + "\"/>\n" + //
                "</navPoint>"; //
    }

    public static String createNavPoint(int id, String text, String url) {
        return "\n\n<navPoint id=\"toc-" + id + "\" playOrder=\"" + id + "\">\n" + //
                "<navLabel>\n" + //
                "<text>" + TxtUtils.escapeHtml(text) + "</text>\n" + //
                "</navLabel>\n" + //
                "<content src=\"" + url + "\"/>\n" + //
                "</navPoint>"; //
    }

    public static void writeToZip(ZipOutputStream zos, String name, InputStream stream) throws
            IOException {
        zos.putNextEntry(new ZipEntry(name));
        zipCopy(stream, zos);
    }

    public static void writeToZipDir(ZipOutputStream zos, String name) throws
            IOException {
        if (!name.endsWith("/")) {
            name = name + "/";
        }
        zos.putNextEntry(new ZipEntry(name));
    }

    public static void writeToZipNoClose(ZipOutputStream zos, String name, InputStream stream) throws
            IOException {
        try {
            zos.putNextEntry(new ZipEntry(name));
            zipCopyNoClose(stream, zos);
        } catch (IOException e) {
            LOG.e(e);
        }
    }

    public static void writeToZip(ZipOutputStream zos, String name, String content) throws
            IOException {
        writeToZip(zos, name, new ByteArrayInputStream(content.getBytes()));
    }

    public static void zipCopy(InputStream inputStream, OutputStream zipStream) throws
            IOException {

        byte[] bytesIn = new byte[BUFFER_SIZE];
        int read = 0;
        while ((read = inputStream.read(bytesIn)) != -1) {
            zipStream.write(bytesIn, 0, read);
        }
        inputStream.close();
    }

    public static void zipCopyNoClose(InputStream inputStream, OutputStream zipStream) throws
            IOException {

        byte[] bytesIn = new byte[BUFFER_SIZE];
        int read = 0;
        while ((read = inputStream.read(bytesIn)) != -1) {
            zipStream.write(bytesIn, 0, read);
        }
    }

    /** Synchronized: the library scan reads books in several threads, and the map is filled once. */
    public synchronized void loadGenres() {
        if (!genresRus.isEmpty()) {
            return;
        }
        try {
            {
                InputStream xmlStream = LibreraApp.context.getAssets().open("union_genres_ru_1.xml");
                XmlPullParser xpp = XmlParser.buildPullParser();
                xpp.setInput(xmlStream, "UTF-8");

                int eventType = xpp.getEventType();
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG) {
                        if (xpp.getName().equals("genre")) {
                            String name = xpp.getAttributeValue(0);
                            String code = xpp.getAttributeValue(1);
                            genresRus.put(code, name);
                            LOG.d("loadGenres-add-1", code, name);
                        }
                    }
                    eventType = xpp.next();
                }
                xmlStream.close();
            }
            {
                InputStream xmlStream = LibreraApp.context.getAssets().open("union_genres_ru_2.xml");
                XmlPullParser xpp = XmlParser.buildPullParser();
                xpp.setInput(xmlStream, "UTF-8");

                int eventType = xpp.getEventType();
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG) {
                        if (xpp.getName().equals("subgenres")) {
                            String name = xpp.getAttributeValue(1);
                            String code = xpp.getAttributeValue(2);
                            if (!genresRus.containsKey(code)) {
                                genresRus.put(code, name);
                            }
                            LOG.d("loadGenres-add-2", code, name);
                        }
                    }
                    eventType = xpp.next();
                }
                xmlStream.close();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
    }

    public byte[] getBookCover(InputStream inputStream, String name) {
        byte[] decode = null;
        try {
            XmlPullParser xpp = XmlParser.buildPullParser();
            xpp.setInput(inputStream, "UTF-8");

            int eventType = xpp.getEventType();
            String imageID = null;
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {

                    if (imageID == null && xpp.getName().equals("image")) {
                        imageID = xpp.getAttributeValue(0);

                        if (TxtUtils.isNotEmpty(imageID)) {
                            imageID = imageID.replace("#", "");
                        }

                    }
                    if (imageID != null && xpp.getName().equals("binary") && imageID.equals(xpp.getAttributeValue(null, "id"))) {
                        decode = Base64.decode(xpp.nextText(), Base64.DEFAULT);
                        break;
                    }
                }
                eventType = xpp.next();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return decode;
    }

    @Override
    public byte[] getBookCover(String path) {
        byte[] decode = null;
        try {
            XmlPullParser xpp = XmlParser.buildPullParser();
            try(final FileInputStream inputStream = new FileInputStream(path)) {
                xpp.setInput(inputStream, "UTF-8");

                int eventType = xpp.getEventType();
                String imageID = null;
                String imageCover = null;
                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (eventType == XmlPullParser.START_TAG) {

                        if (xpp.getName().equals("image")) {
                            if (imageID == null) {
                                imageID = xpp.getAttributeValue(0);
                                if (TxtUtils.isNotEmpty(imageID)) {
                                    imageID = imageID.replace("#", "");
                                }
                            }
                            if (imageCover == null) {
                                imageCover = xpp.getAttributeValue(0);
                                if (TxtUtils.isNotEmpty(imageCover) && imageCover.toLowerCase(Locale.US)
                                                                                 .contains("cover")) {
                                    imageCover = imageID = imageCover.replace("#", "");
                                } else {
                                    imageCover = null;
                                }
                            }
                        }

                        if (imageID != null && xpp.getName()
                                                  .equals("binary") && imageID.equals(xpp.getAttributeValue(null, "id"))) {
                            String text = xpp.nextText();
                            if (text != null) {
                                decode = Base64.decode(text, Base64.DEFAULT);
                            }
                            break;
                        }
                    }
                    eventType = xpp.next();
                }
            }

        } catch (Exception e) {
            LOG.e(e, path);
        }
        return decode;
    }

    @Override
    public String getBookOverview(String path) {
        String info = "";
        try {
            XmlPullParser xpp = XmlParser.buildPullParser();
            xpp.setInput(new FileInputStream(path), findHeaderEncoding(path));

            int eventType = xpp.getEventType();
            boolean findAnnotation = false;
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG) {
                    if ("annotation".equals(xpp.getName())) {
                        findAnnotation = true;
                    }
                    if ("body".equals(xpp.getName())) {
                        break;
                    }
                }
                if (eventType == XmlPullParser.TEXT) {
                    if (findAnnotation) {
                        info = info + " " + xpp.getText();
                    }

                }
                if (eventType == XmlPullParser.END_TAG) {
                    if ("annotation".equals(xpp.getName())) {
                        break;
                    }
                }

                eventType = xpp.next();
            }
        } catch (Exception e) {
            LOG.e(e);
        }

        return info;
    }

    @Override
    public EbookMeta getBookMetaInformation(String inputFile) {
        try {
            // if (inputFile.contains(ExtUtils.REFLOW_FB2)) {
            // return new EbookMeta(new
            // File(inputFile).getName().replace(ExtUtils.REFLOW_FB2, ""), "Text Reflow",
            // "", "");
            // }

            XmlPullParser xpp = XmlParser.buildPullParser();
            final FileInputStream inputStream = new FileInputStream(inputFile);
            xpp.setInput(inputStream, findHeaderEncoding(inputFile));

            String bookTitle = null;

            String firstName = null;
            String lastName = null;

            String authors = "";

            String genre = "";
            String sequence = "";
            String lang = "";
            String number = "";
            String keywords = "";
            boolean titleInfo = false;
            boolean authorInfo = false;
            boolean publishInfo = false;
            String year = "";
            String publisher = "";
            String isbn = "";

            int eventType = xpp.getEventType();
            while (eventType != XmlPullParser.END_DOCUMENT) {

                if (eventType == XmlPullParser.START_TAG) {

                    if (xpp.getName().equals("title-info")) {
                        titleInfo = true;
                    }
                    if (xpp.getName().equals("author")) {
                        authorInfo = true;
                    }

                    if (xpp.getName().equals("publish-info")) {
                        publishInfo = true;
                    }

                    if (publishInfo) {
                        if (xpp.getName().equals("year")) {
                            year = xpp.nextText();
                        }
                        if (xpp.getName().equals("publisher")) {
                            publisher = xpp.nextText();
                        }
                        if (xpp.getName().equals("isbn")) {
                            isbn = xpp.nextText();
                        }
                    }

                    if (titleInfo) {
                        if (xpp.getName().equals("book-title")) {
                            bookTitle = xpp.nextText();
                        } else if (xpp.getName().equals("lang")) {
                            lang = xpp.nextText();
                        } else if (authorInfo && firstName == null && xpp.getName().equals("first-name")) {
                            firstName = xpp.nextText();
                        } else if (authorInfo && lastName == null && xpp.getName().equals("last-name")) {
                            lastName = xpp.nextText();
                        } else if (xpp.getName().equals("genre")) {
                            genre = xpp.nextText() + "," + genre;
                        } else if (xpp.getName().equals("keywords")) {
                            keywords = xpp.nextText();
                        } else if (xpp.getName().equals("sequence")) {
                            sequence = xpp.getAttributeValue(null, "name");
                            String current = xpp.getAttributeValue(null, "number");
                            if (TxtUtils.isNotEmpty(current) && !("0".equals(current) || "00".equals(current))) {
                                number = current;
                            }
                        }

                    }
                }
                if (eventType == XmlPullParser.END_TAG) {
                    if (titleInfo && firstName != null && lastName != null) {
                        firstName = TxtUtils.trim(firstName);
                        lastName = TxtUtils.trim(lastName);

                        authors = authors + ", " + firstName + " " + lastName;
                        firstName = null;
                        lastName = null;

                    }

                    if (xpp.getName().equals("description")) {
                        break;
                    }
                    if (xpp.getName().equals("title-info")) {
                        titleInfo = false;
                    }
                    if (xpp.getName().equals("author")) {
                        authorInfo = false;
                    }

                    if (xpp.getName().equals("publish-info")) {
                        publishInfo = false;
                    }
                }
                eventType = xpp.next();
            }
            inputStream.close();

            genre = genre.replace(",,", ",") + ",";
            authors = TxtUtils.replaceFirst(authors, ", ", "");

            loadGenres();
            for (String g : genre.split(",")) {
                String value = genresRus.get(g.trim());
                if (TxtUtils.isNotEmpty(value)) {
                    genre = genre.replace(g + ",", value + ",");
                    LOG.d("loadGenres-repalce", g, value);
                } else {
                    LOG.d("loadGenres-not-found", g);
                }
            }
            genre = TxtUtils.replaceLast(genre, ",", "");

            if (TxtUtils.isNotEmpty(number)) {
                EbookMeta ebookMeta = new EbookMeta(bookTitle, authors, sequence, genre);
                try {
                    ebookMeta.setLang(lang);
                    ebookMeta.setsIndex(Integer.parseInt(number));
                    ebookMeta.setKeywords(keywords);
                    ebookMeta.setYear(year);
                    ebookMeta.setPublisher(publisher);
                    ebookMeta.setIsbn(isbn);
                    // ebookMeta.setPagesCount((int) fileSize / 512);
                } catch (Exception e) {
                    LOG.e(e);
                }
                return ebookMeta;
            } else {
                EbookMeta ebookMeta = new EbookMeta(bookTitle, authors, sequence, genre);
                ebookMeta.setLang(lang);
                ebookMeta.setKeywords(keywords);
                ebookMeta.setYear(year);
                ebookMeta.setPublisher(publisher);
                ebookMeta.setIsbn(isbn);
                // ebookMeta.setPagesCount((int) fileSize / 512);
                return ebookMeta;
            }

        } catch (Exception e) {
            LOG.w(e, "!!!!", inputFile);
        }
        return EbookMeta.Empty();
    }

    @Override
    public Map<String, String> getFooterNotes(String inputFile) {
        Map<String, String> map = new HashMap<String, String>();
        try {
            XmlPullParser xpp = XmlParser.buildPullParser();
            // counts what the parser has read, to know about where it is when it reaches a <binary>
            final CountingInputStream inputStream = new CountingInputStream(new FileInputStream(inputFile));
            try {
                xpp.setInput(inputStream, findHeaderEncoding(inputFile));
                int eventType = xpp.getEventType();

                // "[1]" -> "n1" for the latest link with that text, and the other way round
                Map<String, String> targetByKey = new HashMap<String, String>();
                Map<String, List<String>> keysById = new HashMap<String, List<String>>();

                String sectionId = null;
                StringBuilder text = null;
                boolean isLink = false;
                String link = null;
                StringBuilder key = new StringBuilder();
                boolean checkBinary = true;

                while (eventType != XmlPullParser.END_DOCUMENT) {
                    if (TempHolder.get().loadingCancelled.get()) {
                        break;
                    }
                    if (eventType == XmlPullParser.START_TAG) {
                        String tag = xpp.getName();
                        if (tag.equals("a")) {
                            isLink = true;
                            link = xpp.getAttributeValue(null, "l:href");
                            if (link == null) {
                                link = xpp.getAttributeValue(null, "xlink:href");
                            }
                        } else if (tag.equals("section")) {
                            sectionId = xpp.getAttributeValue(null, "id");
                            text = new StringBuilder();
                        } else if (checkBinary && tag.equals("binary")) {
                            // the base64 images at the end are most of the file, no need to parse them unless
                            // a body follows; the parser reads ahead, so look from a bit before where it is
                            checkBinary = false;
                            if (!hasBodyAfterBinary(inputFile, Math.max(0, inputStream.count - 64 * 1024))) {
                                break;
                            }
                        }
                    } else if (eventType == XmlPullParser.TEXT) {
                        if (sectionId != null || isLink) {
                            String value = xpp.getText();
                            if (sectionId != null) {
                                String trim = value.trim();
                                if (trim.length() > 0) {
                                    text.append(trim).append(' ');
                                }
                            }
                            if (isLink) {
                                key.append(' ').append(value);
                            }
                        }
                    } else if (eventType == XmlPullParser.END_TAG) {
                        String tag = xpp.getName();
                        if (sectionId != null && tag.equals("section")) {
                            List<String> keys = keysById.remove(sectionId);
                            if (keys != null) {
                                String note = text.toString().trim();
                                for (String k : keys) {
                                    if (sectionId.equals(targetByKey.get(k))) {
                                        targetByKey.remove(k);
                                        map.put(k, note);
                                        map.put(k + "#OEBPS/fb2.fb2", note);
                                    }
                                }
                            }
                            sectionId = null;
                            text = null;
                        } else if (tag.equals("a")) {
                            if (isLink && link != null) {
                                String k = key.toString().trim();
                                if (!TxtUtils.isFooterNote(k)) {
                                    k = "[" + link + "]";
                                }
                                String id = link.replace("#", "").trim();
                                map.put(k, id);
                                targetByKey.put(k, id);
                                List<String> keys = keysById.get(id);
                                if (keys == null) {
                                    keys = new ArrayList<String>(1);
                                    keysById.put(id, keys);
                                }
                                if (!keys.contains(k)) {
                                    keys.add(k);
                                }
                                key.setLength(0);
                            }
                            isLink = false;
                        }
                    }
                    eventType = xpp.next();
                }
            } finally {
                inputStream.close();
            }
        } catch (Exception e) {
            LOG.e(e);
        }
        return map;
    }

    private static final byte[] BINARY_TAG = {'<', 'b', 'i', 'n', 'a', 'r', 'y'};
    private static final byte[] BODY_TAG = {'<', 'b', 'o', 'd', 'y'};
    // searching 8 MB of images: String.indexOf is fast on Android 7 and slow on 16, a byte loop the other way round
    private static final boolean SEARCH_BYTES = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O;

    // true when a <body> comes after the first <binary> found from the given offset
    static boolean hasBodyAfterBinary(String file, long from) {
        return hasBodyAfterBinary(file, from, SEARCH_BYTES);
    }

    static boolean hasBodyAfterBinary(String file, long from, boolean searchBytes) {
        try (InputStream in = new FileInputStream(file)) {
            while (from > 0) {
                long skipped = in.skip(from);
                if (skipped <= 0) {
                    break;
                }
                from -= skipped;
            }
            byte[] buffer = new byte[64 * 1024];
            int keep = 0; // end of the previous read, a tag can start there
            boolean binary = false;
            int n;
            while ((n = in.read(buffer, keep, buffer.length - keep)) != -1) {
                int end = keep + n;
                // ISO-8859-1 keeps bytes and chars one to one
                String chunk = searchBytes ? null : new String(buffer, 0, end, java.nio.charset.StandardCharsets.ISO_8859_1);
                int at = 0;
                if (!binary) {
                    int index = searchBytes ? indexOf(buffer, 0, end, BINARY_TAG) : chunk.indexOf("<binary");
                    if (index >= 0) {
                        binary = true;
                        at = index + BINARY_TAG.length;
                    }
                }
                if (binary && (searchBytes ? indexOf(buffer, at, end, BODY_TAG) : chunk.indexOf("<body", at)) >= 0) {
                    return true;
                }
                keep = Math.min(BINARY_TAG.length - 1, end);
                System.arraycopy(buffer, end - keep, buffer, 0, keep);
            }
            return !binary; // no <binary> found from there: keep parsing to be safe
        } catch (IOException e) {
            LOG.e(e);
            return true;
        }
    }

    private static int indexOf(byte[] buffer, int from, int to, byte[] tag) {
        for (int i = from; i + tag.length <= to; i++) {
            if (buffer[i] == '<' && startsWith(buffer, i, tag)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean startsWith(byte[] buffer, int from, byte[] tag) {
        for (int i = 1; i < tag.length; i++) {
            if (buffer[from + i] != tag[i]) {
                return false;
            }
        }
        return true;
    }

    private static class CountingInputStream extends java.io.FilterInputStream {
        long count;

        CountingInputStream(InputStream in) {
            super(in);
        }

        @Override
        public int read() throws IOException {
            int b = super.read();
            if (b >= 0) {
                count++;
            }
            return b;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = super.read(b, off, len);
            if (n > 0) {
                count += n;
            }
            return n;
        }

        @Override
        public long skip(long n) throws IOException {
            long skipped = super.skip(n);
            count += skipped;
            return skipped;
        }
    }

    @Deprecated
    private boolean convertFB2(String inputFile, String toName) {
        try {
            String encoding = findHeaderEncoding(inputFile);
            ByteArrayOutputStream generateFb2File = generateFb2File(inputFile, encoding, true, null, new ArrayList<>(), null);
            FileOutputStream out = new FileOutputStream(toName);
            out.write(generateFb2File.toByteArray());
            out.close();
        } catch (Exception e) {
            LOG.e(e);
            return false;
        }
        return true;

    }

    /** The threads an FB2 is hyphenated on; 0 is EpubExtractor.convertThreads(). For tests. */
    static volatile int convertThreads;

    /** About how much text a thread hyphenates at a time. */
    private static final int BATCH_CHARS = 64 * 1024;

    public boolean convert(String inputFile, String toName, boolean fixHTML, Map<String, String> notes) {

        try (EpubZipWriter zos = new EpubZipWriter(new File(toName))) {
            // Written stored, as EpubExtractor writes what it changes: deflating at level 0 is a
            // second copy through zlib, and it was most of the time an illustrated book took
            final int time = EpubZipWriter.dosTime(System.currentTimeMillis());

            zos.stored("mimetype", "application/epub+zip".getBytes(), time);
            zos.stored("META-INF/container.xml", container_xml.getBytes(), time);

            String encoding = findHeaderEncoding(inputFile);
            List<String> titles = getFb2Titles(inputFile, encoding);

            String ncx = genetateNCX(titles);
            zos.stored("OEBPS/fb2.ncx", ncx.getBytes(), time);

            // the images come out of the text as files of their own, listed for foliate to load
            final StringBuilder manifest = new StringBuilder();
            final Set<String> written = new HashSet<>();
            Fb2Xhtml.Images images = (file, contentType, base64) -> {
                if (!written.add(file)) {
                    return;
                }
                try {
                    byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                    zos.stored("OEBPS/" + file, bytes, time);
                    manifest.append("  <item id=\"img").append(written.size()).append("\" href=\"").append(file)
                            .append("\" media-type=\"").append(TextUtils.htmlEncode(contentType)).append("\"/>\n");
                } catch (Exception e) {
                    LOG.e(e, file);
                }
            };

            List<SimpleMeta> replacements = AppData.get().getAllTextReplaces();
            ByteArrayOutputStream generateFb2File = generateFb2File(inputFile, encoding, fixHTML, notes, replacements, images);
            zos.stored("OEBPS/fb2.fb2", generateFb2File.toByteArray(), time);
            zos.stored("OEBPS/content.opf", content_opf.replace(" </manifest>", manifest + " </manifest>").getBytes(), time);
            LOG.d("Fb2Context convert true");
            return true;
        } catch (Exception e) {
            LOG.d("Fb2Context convert false error");
            LOG.e(e);
        } catch (Throwable e) {
            LOG.e(e);
        }
        LOG.d("Fb2Context convert false");
        // The writer closes what it had into a whole zip; a book cut short must not open as if
        // it were all there, and Fb2Context's second try (fixXML) only comes when it does not
        new File(toName).delete();
        return false;
    }

    /**
     * Some text on its way through: the pieces of a few lines, which of them are hyphenated, and
     * the place in the markup the first of them starts at.
     */
    private static final class Batch {
        final List<String> pieces = new ArrayList<>();
        final List<Boolean> hyphenate = new ArrayList<>();
        HypenUtils.TokenizerState start;
        int chars;
        boolean any;
        Future<String[]> done;
    }

    /**
     * The book as one XHTML document, its text hyphenated.
     *
     * An FB2 is one file, so it is cut where EpubExtractor cuts an EPUB - between files - is not
     * possible. Instead this thread goes through the lines in order, doing everything that
     * depends on what came before (heading anchors, the capital letter, where the body ends), and
     * cuts the text into batches of some {@link #BATCH_CHARS}. The hyphenator carries its place in
     * the markup from one line to the next - inside a tag, an entity, a stylesheet - so each batch
     * is given the place the one before it ended, found by {@link HypenUtils#scan}, which is much
     * cheaper than hyphenating. The batches are hyphenated on several threads and written out in
     * order, so the book is the very one a single thread writes.
     */
    public ByteArrayOutputStream generateFb2File(String fb2, String encoding, boolean fixXML, Map<String, String> notes, List<SimpleMeta> replacements, Fb2Xhtml.Images images) throws Exception {
        BufferedReader input = new BufferedReader(new InputStreamReader(new FileInputStream(fb2), encoding));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PrintWriter writer = new PrintWriter(out);
        String line;

        int count = 0;

        // Read once, not on every line: AppState.get() takes a lock
        final AppState state = AppState.get();
        final BookCSS css = BookCSS.get();
        final boolean hyphens = css.isAutoHypens;
        final boolean textReplacement = state.isEnableTextReplacement;
        final boolean bionic = state.isBionicMode;
        final boolean footNotes = state.isShowFooterNotesInText;
        final boolean capital = css.isCapitalLetter;
        final boolean dropEmptyLines = css.documentStyle == BookCSS.STYLES_ONLY_USER || fixXML;
        final boolean isProcess = textReplacement || (hyphens && TxtUtils.isNotEmpty(AppSP.get().hypenLang));

        if (hyphens) {
            HypenUtils.applyLanguage(AppSP.get().hypenLang);
        }

        boolean isFindBodyEnd = false;

        long init = System.currentTimeMillis();

        boolean firstLine = true;

        boolean ready = true;
        // The skeleton that makes the FictionBook markup a document with a body - see Fb2Xhtml.
        // Without it foliate's paginator measures a null body and the book falls back to MuPDF.
        final Fb2Xhtml xhtml = new Fb2Xhtml(images);

        final int threads = convertThreads > 0 ? convertThreads : EpubExtractor.convertThreads();
        final AtomicInteger threadNumber = new AtomicInteger();
        final ExecutorService pool = threads <= 1 ? null : Executors.newFixedThreadPool(threads, runnable -> {
            final Thread thread = new Thread(runnable, "Fb2Convert-" + threadNumber.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        final ArrayDeque<Batch> queue = new ArrayDeque<>();
        // Where the hyphenator is in the markup at the end of the text read so far
        final HypenUtils.TokenizerState scan = new HypenUtils.TokenizerState();
        Batch batch = new Batch();
        batch.start = scan.copy();

        try {
            while ((line = input.readLine()) != null) {
                if (TempHolder.get().loadingCancelled.get()) {
                    break;
                }
                if (dropEmptyLines) {
                    line = line.replace("<empty-line/>", "");
                }

                if (firstLine) {
                    List<String> encodings = Arrays.asList("utf-8", "windows-1251", "Windows-1251", "windows-1252", "Windows-1252");
                    for (String e : encodings) {
                        if (line.contains(e)) {
                            line = line.replace(e, "utf-8");
                            break;
                        }
                    }
                    firstLine = false;
                    writer.println(xhtml.apply(line));
                    continue;
                }

                if (fixXML) {
                    line = line.replace("l:href==", "l:href=");
                }

                line = accurateLine(line);


                if (footNotes) {
                    line = includeFooterNotes(line, notes, "OEBPS/fb2.fb2");
                }

                String subLine[] = line.split("</");

                line = null;

                for (int i = 0; i < subLine.length; i++) {
                    if (i == 0) {
                        line = subLine[i];
                    } else {
                        line = "</" + subLine[i];
                    }

                    if (!isFindBodyEnd) {

                        int indexOf = line.indexOf("</title>");
                        if (indexOf >= 0) {
                            ready = true;
                            count++;
                            line = line.substring(0, indexOf) + "<a id=\"" + count + "\"></a>" + line.substring(indexOf);
                        }

                        if (capital && ready) {
                            int indexP = line.indexOf("<p");
                            if (indexP >= 0) {
                                line = capitalLetter(line, indexP);
                                ready = false;
                            }
                        }
                    }

                    if (!isFindBodyEnd && line.contains("<binary")) {
                        isFindBodyEnd = true;
                    }

                    final boolean hyphenate = !isFindBodyEnd && isProcess;
                    if (hyphenate) {
                        // Replaced here, in order, so the place in the markup is found in the
                        // text the hyphenator will see
                        // (applyHypnes returns an empty line untouched)
                        if (textReplacement && !line.isEmpty()) {
                            line = HypenUtils.replace(line, replacements);
                        }
                        HypenUtils.scan(scan, line);
                        batch.any = true;
                    }
                    batch.pieces.add(line);
                    batch.hyphenate.add(hyphenate);
                    batch.chars += line.length();
                }

                if (batch.chars >= BATCH_CHARS) {
                    submit(batch, pool, bionic, hyphens);
                    queue.addLast(batch);
                    batch = new Batch();
                    batch.start = scan.copy();
                    // Out with what is done; and no further ahead than the threads can use
                    while (!queue.isEmpty() && (queue.peekFirst().done.isDone() || queue.size() > 4 * threads)) {
                        write(queue.pollFirst(), writer, xhtml);
                    }
                }
            }
            submit(batch, pool, bionic, hyphens);
            queue.addLast(batch);
            while (!queue.isEmpty()) {
                write(queue.pollFirst(), writer, xhtml);
            }
        } finally {
            if (pool != null) {
                pool.shutdownNow();
            }
            input.close();
        }

        long delta = System.currentTimeMillis() - init;
        LOG.d("generateFb2File", delta / 1000.0, "threads", threads);
        writer.close();

        return out;
    }

    /** Hyphenates a batch on the pool, or here when there is none. */
    private static void submit(final Batch batch, final ExecutorService pool, final boolean bionic,
                               final boolean hyphens) {
        final Callable<String[]> job = () -> {
            final String[] result = new String[batch.pieces.size()];
            HypenUtils.setTokenizerState(batch.start);
            for (int i = 0; i < result.length; i++) {
                final String piece = batch.pieces.get(i);
                // The replacements were made when the batch was read
                result[i] = batch.hyphenate.get(i)
                        ? HypenUtils.applyHypnes(piece, null, bionic, hyphens, false)
                        : piece;
            }
            return result;
        };
        if (pool != null && batch.any) {
            batch.done = pool.submit(job);
        } else {
            final FutureTask<String[]> here = new FutureTask<>(job);
            here.run();
            batch.done = here;
        }
    }

    /** Writes a batch, in order: the XHTML skeleton and the pictures are made as it goes. */
    private static void write(final Batch batch, final PrintWriter writer, final Fb2Xhtml xhtml) throws Exception {
        final String[] pieces;
        try {
            pieces = batch.done.get();
        } catch (ExecutionException e) {
            final Throwable cause = e.getCause();
            throw cause instanceof Exception ? (Exception) cause : new Exception(cause);
        }
        for (String piece : pieces) {
            writer.print(xhtml.apply(piece));
        }
    }

    public String capitalLetter(String line, int indexOf) {
        String anchor = "<p";
        if (indexOf >= 0) {
            anchor = ">";
            indexOf = line.indexOf('>', indexOf);
        }
        if (indexOf >= 0 && line.length() - anchor.length() - indexOf >= 3) {
            indexOf = indexOf + anchor.length();

            if (line.charAt(indexOf) != '<') {

                if (!Character.isLetter(line.charAt(indexOf))) {
                    indexOf++;
                }

                if (!Character.isLetter(line.charAt(indexOf))) {
                    indexOf++;
                }

                if (Character.isLetter(line.charAt(indexOf))) {
                    line = line.substring(0, indexOf) + "<letter>" + line.substring(indexOf, indexOf + 1) + "</letter>" + line.substring(indexOf + 1);
                    LOG.d("check-line-new", line);
                }
            }

        }
        return line;
    }

}
