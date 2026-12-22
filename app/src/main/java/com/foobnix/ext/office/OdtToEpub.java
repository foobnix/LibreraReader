package com.foobnix.ext.office;

import com.foobnix.android.utils.LOG;
import com.foobnix.ext.XmlParser;
import com.foobnix.sys.TempHolder;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * An OpenDocument text ({@code .odt}, LibreOffice Writer) as an EPUB: paragraphs, headings, lists
 * and tables, bold, italic, underlined and struck-out text, superscript and subscript, alignment,
 * links, pictures (captioned frames and text boxes too) and footnotes and endnotes. Layout -
 * fonts, sizes, colours, page set-up - is left to the reader, as for {@link DocxToEpub}.
 *
 * Not shown: generated indexes (the reader has its own table of contents, and their page numbers
 * are Writer's), comments, hidden and deleted text, and charts and formulas, whose stand-in
 * pictures are StarView metafiles no engine here draws.
 */
public final class OdtToEpub {

    /** What a style says; what it inherits is looked up along its parents. */
    private static final class StyleInfo {
        String displayName;
        String parent;
        Boolean bold;
        Boolean italic;
        Boolean underline;
        Boolean strike;
        Boolean hidden;
        /** -1 when the style does not say. */
        int vert = -1;
        int align = -1;
    }

    /** Elements whose content is only further blocks: read through, not held whole. */
    private static final Set<String> SECTIONS = new HashSet<String>(Arrays.asList(
            "text:section", "office:text"));

    /** Generated, or not part of the text. */
    private static final Set<String> SKIPPED = new HashSet<String>(Arrays.asList(
            "text:table-of-content", "text:illustration-index", "text:table-index", "text:object-index",
            "text:user-index", "text:alphabetical-index", "text:bibliography",
            "text:tracked-changes", "text:sequence-decls", "text:variable-decls", "text:user-field-decls",
            "text:dde-connection-decls", "office:forms", "table:calculation-settings",
            "table:content-validations", "table:label-ranges", "office:annotation", "office:annotation-end",
            "text:hidden-text", "text:hidden-paragraph", "text:note-citation", "svg:title", "svg:desc",
            "office:event-listeners", "text:index-title"));

    private final ZipFile zip;
    private final EpubBook book = new EpubBook();
    private final DocBuilder builder = new DocBuilder(book);

    /** "paragraph/P1", "text/T1" to the style. */
    private final Map<String, StyleInfo> styles = new HashMap<String, StyleInfo>();
    /** A list style's name to whether each level is numbered. */
    private final Map<String, Map<Integer, Boolean>> listStyles = new HashMap<String, Map<Integer, Boolean>>();
    private final Map<String, String> imageCache = new HashMap<String, String>();

    /** Frames and shapes with text met inside a paragraph, put after it. */
    private final List<XmlNode> textBoxes = new ArrayList<XmlNode>();
    /** Whether the text so far in a paragraph ends in a space: OpenDocument collapses them. */
    private boolean space;
    private String defaultLanguage;

    /** The places links in the document lead to - bookmarks, headings - to their ids in the book. */
    private final Map<String, String> places = new HashMap<String, String>();
    /** Bookmarks met between paragraphs, or in one left out as blank: put into the next. */
    private final List<String> pendingPlaces = new ArrayList<String>();
    private static final String HEADING = "heading|";

    private OdtToEpub(ZipFile zip) {
        this.zip = zip;
    }

    /** Converts; false when the file is not an OpenDocument text that can be read. */
    public static boolean convert(String odt, File epub) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(odt);
            final OdtToEpub converter = new OdtToEpub(zip);
            if (!converter.run()) {
                return false;
            }
            converter.book.write(epub);
            return true;
        } catch (Throwable e) {
            LOG.e(e, odt);
            return false;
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

    /** Whether a ZIP is an OpenDocument file rather than an Office Open XML one. */
    public static boolean isOpenDocument(String file) {
        ZipFile zip = null;
        try {
            zip = new ZipFile(file);
            final ZipEntry mimetype = zip.getEntry("mimetype");
            if (mimetype != null) {
                final String type = new String(DocxToEpub.bytes(zip.getInputStream(mimetype)), "UTF-8").trim();
                if (type.startsWith("application/vnd.oasis.opendocument")) {
                    return true;
                }
            }
            return zip.getEntry("content.xml") != null && zip.getEntry("[Content_Types].xml") == null;
        } catch (Throwable e) {
            return false;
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

    private boolean run() throws Exception {
        final ZipEntry content = zip.getEntry("content.xml");
        if (content == null) {
            return false;
        }
        final XmlNode stylesRoot = readXml("styles.xml");
        if (stylesRoot != null) {
            // its automatic styles are those of headers and footers, named as the content's are
            readStyles(stylesRoot.child("office:styles"));
        }
        readProperties();

        final InputStream in = zip.getInputStream(content);
        try {
            final XmlPullParser xpp = XmlParser.buildPullParser();
            xpp.setInput(in, null);
            int event = xpp.getEventType();
            int text = 0; // the depth of office:text and the sections in it now open
            while (event != XmlPullParser.END_DOCUMENT) {
                if (TempHolder.get().loadingCancelled.get()) {
                    return false;
                }
                if (event == XmlPullParser.START_TAG) {
                    final String name = xpp.getName();
                    if (text == 0) {
                        if ("office:automatic-styles".equals(name)) {
                            readStyles(XmlNode.read(xpp));
                        } else if ("office:text".equals(name)) {
                            text = 1;
                        }
                    } else if (SECTIONS.contains(name)) {
                        text++;
                    } else if (SKIPPED.contains(name)) {
                        XmlNode.read(xpp);
                    } else {
                        block(XmlNode.readMixed(xpp));
                    }
                } else if (event == XmlPullParser.END_TAG && text > 0 && SECTIONS.contains(xpp.getName())) {
                    text--;
                }
                event = xpp.next();
            }
        } finally {
            in.close();
        }
        if (!pendingPlaces.isEmpty()) {
            // Nothing followed them: the place is the end of the document
            final Paragraph last = new Paragraph();
            putPendingPlaces(last);
            builder.block(last.toXhtml());
        }
        builder.finish();
        return true;
    }

    private String place(String name) {
        String id = places.get(name);
        if (id == null) {
            id = EpubBook.PLACE + (places.size() + 1);
            places.put(name, id);
        }
        return id;
    }

    /** Whether the element marks a place a link can lead to; the whole of it is its name. */
    private static String bookmark(XmlNode node) {
        final String name = node.name;
        return "text:bookmark".equals(name) || "text:bookmark-start".equals(name)
                || "text:reference-mark".equals(name) || "text:reference-mark-start".equals(name)
                ? node.attr("text:name") : null;
    }

    private void putPendingPlaces(Paragraph paragraph) {
        for (String id : pendingPlaces) {
            paragraph.anchor(id);
        }
        pendingPlaces.clear();
    }

    /**
     * Where a link's address leads: another document or page as it is, a place in this one - "#name"
     * of a bookmark, "#1.Text|outline" of a heading - as the id that place has in the book.
     */
    private String linkTarget(String href) {
        if (href == null) {
            return null;
        }
        if (!href.startsWith("#")) {
            return href.contains(":") ? href : null;
        }
        String name = href.substring(1);
        if (name.contains("%")) {
            try {
                name = URLDecoder.decode(name.replace("+", "%2B"), "UTF-8");
            } catch (Exception e) {
                LOG.e(e, href);
            }
        }
        if (name.endsWith("|outline")) {
            name = headingKey(name.substring(0, name.length() - "|outline".length()));
        }
        return name.length() == 0 ? null : "#" + place(name);
    }

    /** Headings are found by their text, without the number Writer puts before it in a link. */
    private static String headingKey(String text) {
        return HEADING + text.replaceAll("\\s+", " ").trim().replaceFirst("^(\\d+\\.)+ ?", "");
    }

    // ---- the document ------------------------------------------------------------------------

    private void block(XmlNode node) {
        final String name = node.name;
        if ("text:p".equals(name) || "text:h".equals(name)) {
            builder.paragraph(toParagraph(node));
            flushTextBoxes();
        } else if (bookmark(node) != null) {
            pendingPlaces.add(place(bookmark(node)));
        } else if ("text:list".equals(name)) {
            list(node, 1, null);
        } else if ("text:numbered-paragraph".equals(name)) {
            final int level = toInt(node.attr("text:level"), 1);
            for (XmlNode child : node.children()) {
                if ("text:p".equals(child.name) || "text:h".equals(child.name)) {
                    item(child, level, true);
                }
            }
        } else if ("table:table".equals(name)) {
            builder.block(table(node));
            flushTextBoxes();
        } else if (SECTIONS.contains(name)) {
            for (XmlNode child : node.children()) {
                block(child);
            }
        } else if (name.startsWith("draw:")) {
            // a picture anchored to the page or to the paragraph, outside any paragraph
            final Paragraph paragraph = new Paragraph();
            drawing(node, paragraph);
            builder.paragraph(paragraph);
            flushTextBoxes();
        }
        // soft page breaks and the like show nothing
    }

    private void list(XmlNode list, int level, String styleName) {
        final String own = list.attr("text:style-name");
        if (own != null) {
            styleName = own;
        }
        final boolean ordered = ordered(styleName, level);
        for (XmlNode item : list.children()) {
            if (!"text:list-item".equals(item.name) && !"text:list-header".equals(item.name)) {
                continue;
            }
            for (XmlNode child : item.children()) {
                if ("text:p".equals(child.name) || "text:h".equals(child.name)) {
                    item(child, level, ordered);
                } else if ("text:list".equals(child.name)) {
                    list(child, level + 1, styleName);
                } else if (!SKIPPED.contains(child.name)) {
                    block(child);
                }
            }
        }
    }

    private void item(XmlNode p, int level, boolean ordered) {
        final Paragraph paragraph = toParagraph(p);
        if (paragraph.heading == 0) {
            paragraph.listLevel = level;
            paragraph.ordered = ordered;
        }
        builder.paragraph(paragraph);
        flushTextBoxes();
    }

    private void flushTextBoxes() {
        if (textBoxes.isEmpty()) {
            return;
        }
        final List<XmlNode> boxes = new ArrayList<XmlNode>(textBoxes);
        textBoxes.clear();
        for (XmlNode box : boxes) {
            for (XmlNode child : box.children()) {
                if (!XmlNode.TEXT.equals(child.name) && !SKIPPED.contains(child.name)) {
                    block(child);
                }
            }
        }
    }

    private Paragraph toParagraph(XmlNode p) {
        final Paragraph paragraph = new Paragraph();
        final String styleName = p.attr("text:style-name");
        if ("text:h".equals(p.name)) {
            paragraph.heading = Math.max(1, Math.min(6, toInt(p.attr("text:outline-level"), 1)));
        } else {
            paragraph.heading = headingFromStyle(styleName);
        }
        final Paragraph.Style base = new Paragraph.Style();
        if (paragraph.heading == 0) {
            // the paragraph style's own look, as a table heading in bold; a heading has its own
            applyText(base, "paragraph", styleName);
        }
        final int align = resolveAlign(styleName);
        paragraph.align = align < 0 ? Paragraph.ALIGN_LEFT : align;
        if (Boolean.TRUE.equals(resolveHidden("paragraph", styleName))) {
            return paragraph; // hidden: shows nothing
        }
        space = true; // leading spaces are not shown
        putPendingPlaces(paragraph);
        content(p, paragraph, base);
        if (paragraph.heading > 0 && !paragraph.isBlank()) {
            paragraph.anchor(place(headingKey(paragraph.plainText())));
        }
        if (paragraph.isBlank()) {
            pendingPlaces.addAll(paragraph.anchors);
        }
        return paragraph;
    }

    /** What a paragraph holds: text, spans of it, links, fields, pictures, notes. */
    private void content(XmlNode parent, Paragraph paragraph, Paragraph.Style style) {
        for (XmlNode node : parent.children()) {
            final String name = node.name;
            if (XmlNode.TEXT.equals(name)) {
                text(node.text(), paragraph, style);
            } else if ("text:span".equals(name)) {
                final String styleName = node.attr("text:style-name");
                if (Boolean.TRUE.equals(resolveHidden("text", styleName))) {
                    continue;
                }
                final Paragraph.Style span = style.copy();
                applyText(span, "text", styleName);
                content(node, paragraph, span);
            } else if ("text:a".equals(name)) {
                final Paragraph.Style link = style.copy();
                link.href = linkTarget(node.attr("xlink:href"));
                content(node, paragraph, link);
            } else if (bookmark(node) != null) {
                paragraph.anchor(place(bookmark(node)));
                content(node, paragraph, style); // a reference mark can hold text
            } else if ("text:s".equals(name)) {
                final int count = Math.max(1, Math.min(100, toInt(node.attr("text:c"), 1)));
                final StringBuilder spaces = new StringBuilder();
                for (int i = 0; i < count; i++) {
                    // the first may be an ordinary space; more would collapse into it
                    spaces.append(i == 0 && !space ? ' ' : ' ');
                }
                paragraph.text(spaces.toString(), style);
                space = true;
            } else if ("text:tab".equals(name)) {
                paragraph.tab();
                space = true;
            } else if ("text:line-break".equals(name)) {
                paragraph.lineBreak();
                space = true;
            } else if ("text:note".equals(name)) {
                note(node, paragraph);
            } else if ("text:ruby".equals(name)) {
                final XmlNode base = node.child("text:ruby-base");
                if (base != null) {
                    content(base, paragraph, style);
                }
            } else if (name.startsWith("draw:")) {
                drawing(node, paragraph);
            } else if (!SKIPPED.contains(name)) {
                // fields - page numbers, dates, references, variables - show their value; marks,
                // bookmarks and soft page breaks are empty
                content(node, paragraph, style);
            }
        }
    }

    /** Text as OpenDocument has it: any run of spaces, tabs and new lines is one space. */
    private void text(String text, Paragraph paragraph, Paragraph.Style style) {
        final StringBuilder out = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                if (!space) {
                    out.append(' ');
                    space = true;
                }
            } else {
                out.append(c);
                space = false;
            }
        }
        paragraph.text(out.toString(), style);
    }

    /** A frame - a picture, a text box, an object - or a shape; their text goes after the paragraph. */
    private void drawing(XmlNode node, Paragraph paragraph) {
        if ("draw:frame".equals(node.name)) {
            // a picture may come in more forms than one, SVG with a PNG for older readers: the
            // first one a reader shows
            for (XmlNode child : node.children()) {
                if ("draw:image".equals(child.name)) {
                    final String href = image(child);
                    if (href != null) {
                        paragraph.image(href);
                        break;
                    }
                }
            }
        }
        boolean text = false;
        for (XmlNode child : node.children()) {
            final String name = child.name;
            if ("draw:text-box".equals(name)) {
                textBoxes.add(child);
            } else if ("draw:image".equals(name)) {
                // done above; an image may hold text too, but rarely anything worth showing
            } else if (name.startsWith("draw:")) {
                drawing(child, paragraph);
            } else if ("text:p".equals(name) || "text:h".equals(name) || "text:list".equals(name)) {
                text = true; // the text of a shape
            }
        }
        if (text) {
            textBoxes.add(node);
        }
    }

    private String image(XmlNode image) {
        String href = image.attr("xlink:href");
        if (href == null) {
            final XmlNode binary = image.child("office:binary-data");
            if (binary == null) {
                return null;
            }
            try {
                return book.image(base64(binary.text()), image.attr("draw:mime-type"));
            } catch (IllegalArgumentException e) {
                LOG.e(e);
                return null;
            }
        }
        if (href.startsWith("./")) {
            href = href.substring(2);
        }
        if (href.contains("://") || href.length() == 0) {
            return null; // a linked picture, not in the file
        }
        if (imageCache.containsKey(href)) {
            return imageCache.get(href);
        }
        String result = null;
        try {
            ZipEntry entry = zip.getEntry(href);
            if (entry == null && href.contains("%")) {
                entry = zip.getEntry(URLDecoder.decode(href, "UTF-8"));
            }
            if (entry != null && !entry.isDirectory()) {
                result = book.image(DocxToEpub.bytes(zip.getInputStream(entry)), href);
            }
        } catch (IOException e) {
            LOG.e(e, href);
        }
        imageCache.put(href, result);
        return result;
    }

    private void note(XmlNode note, Paragraph paragraph) {
        final XmlNode body = note.child("text:note-body");
        if (body == null) {
            return;
        }
        // the paragraph that calls the note goes on after it, with its text boxes
        final boolean before = space;
        final List<XmlNode> boxes = new ArrayList<XmlNode>(textBoxes);
        textBoxes.clear();
        final StringBuilder content = new StringBuilder();
        blocksXhtml(body, content, 0);
        textBoxes.clear();
        textBoxes.addAll(boxes);
        space = before;
        paragraph.markup(book.footnote(content.toString()));
    }

    private String table(XmlNode table) {
        final StringBuilder out = new StringBuilder("<table>");
        rows(table, out);
        return out.append("</table>").toString();
    }

    private void rows(XmlNode parent, StringBuilder out) {
        for (XmlNode node : parent.children()) {
            final String name = node.name;
            if ("table:table-row".equals(name)) {
                // repeated rows are mostly empty ones, the rest of a page of them
                final int repeat = Math.max(1, Math.min(20, toInt(node.attr("table:number-rows-repeated"), 1)));
                final String row = row(node);
                for (int i = 0; i < repeat; i++) {
                    out.append(row);
                }
            } else if ("table:table-header-rows".equals(name) || "table:table-rows".equals(name)
                    || "table:table-row-group".equals(name)) {
                rows(node, out);
            }
        }
    }

    private String row(XmlNode row) {
        final StringBuilder out = new StringBuilder("<tr>");
        for (XmlNode cell : row.children()) {
            if (!"table:table-cell".equals(cell.name)) {
                continue; // a covered cell is part of one spanning it
            }
            final int columns = toInt(cell.attr("table:number-columns-spanned"), 1);
            final int rows = toInt(cell.attr("table:number-rows-spanned"), 1);
            final StringBuilder td = new StringBuilder("<td");
            if (columns > 1) {
                td.append(" colspan=\"").append(columns).append('"');
            }
            if (rows > 1) {
                td.append(" rowspan=\"").append(rows).append('"');
            }
            td.append('>');
            blocksXhtml(cell, td, 0);
            td.append("</td>");
            final int repeat = Math.max(1, Math.min(20, toInt(cell.attr("table:number-columns-repeated"), 1)));
            for (int i = 0; i < repeat; i++) {
                out.append(td);
            }
        }
        return out.append("</tr>").toString();
    }

    /** Blocks inside a table cell or a note, as XHTML of their own; their text boxes in place. */
    private void blocksXhtml(XmlNode parent, StringBuilder out, int listLevel) {
        for (XmlNode child : parent.children()) {
            final String name = child.name;
            if (bookmark(child) != null) {
                pendingPlaces.add(place(bookmark(child)));
            } else if ("text:p".equals(name) || "text:h".equals(name)) {
                final Paragraph p = toParagraph(child);
                if (!p.isBlank()) {
                    out.append(p.toXhtml());
                }
                final List<XmlNode> boxes = new ArrayList<XmlNode>(textBoxes);
                textBoxes.clear();
                for (XmlNode box : boxes) {
                    blocksXhtml(box, out, 0);
                }
            } else if ("text:list".equals(name)) {
                final int level = listLevel + 1;
                final boolean ordered = ordered(child.attr("text:style-name"), level);
                out.append(ordered ? "<ol>" : "<ul>");
                for (XmlNode item : child.children()) {
                    if ("text:list-item".equals(item.name) || "text:list-header".equals(item.name)) {
                        out.append("<li>");
                        blocksXhtml(item, out, level);
                        out.append("</li>");
                    }
                }
                out.append(ordered ? "</ol>" : "</ul>");
            } else if ("table:table".equals(name)) {
                out.append(table(child));
            } else if (SECTIONS.contains(name)) {
                blocksXhtml(child, out, listLevel);
            } else if (name.startsWith("draw:")) {
                final Paragraph p = new Paragraph();
                drawing(child, p);
                if (!p.isBlank()) {
                    out.append(p.toXhtml());
                }
                final List<XmlNode> boxes = new ArrayList<XmlNode>(textBoxes);
                textBoxes.clear();
                for (XmlNode box : boxes) {
                    blocksXhtml(box, out, 0);
                }
            }
        }
    }

    // ---- styles and properties ----------------------------------------------------------------

    private void readStyles(XmlNode container) {
        if (container == null) {
            return;
        }
        for (XmlNode node : container.children()) {
            if ("style:style".equals(node.name)) {
                final String name = node.attr("style:name");
                final String family = node.attr("style:family");
                if (name == null || family == null) {
                    continue;
                }
                final StyleInfo style = new StyleInfo();
                style.displayName = node.attr("style:display-name");
                if (style.displayName == null) {
                    style.displayName = name.replace("_20_", " ");
                }
                style.parent = node.attr("style:parent-style-name");
                final XmlNode text = node.child("style:text-properties");
                if (text != null) {
                    textProperties(text, style);
                }
                final XmlNode paragraph = node.child("style:paragraph-properties");
                if (paragraph != null) {
                    style.align = alignment(paragraph.attr("fo:text-align"));
                }
                styles.put(family + "/" + name, style);
            } else if ("text:list-style".equals(node.name)) {
                final Map<Integer, Boolean> levels = new HashMap<Integer, Boolean>();
                for (XmlNode level : node.children()) {
                    final int n = toInt(level.attr("text:level"), 0);
                    if ("text:list-level-style-number".equals(level.name)) {
                        final String format = level.attr("style:num-format");
                        levels.put(n, format == null || format.length() > 0);
                    } else if (level.name.startsWith("text:list-level-style-")) {
                        levels.put(n, false);
                    }
                }
                listStyles.put(node.attr("style:name"), levels);
            } else if ("style:default-style".equals(node.name) && "paragraph".equals(node.attr("style:family"))) {
                final XmlNode text = node.child("style:text-properties");
                if (text != null && text.attr("fo:language") != null && !"zxx".equals(text.attr("fo:language"))) {
                    final String country = text.attr("fo:country");
                    defaultLanguage = text.attr("fo:language")
                            + (country == null || "none".equals(country) ? "" : "-" + country);
                }
            }
        }
    }

    private static void textProperties(XmlNode text, StyleInfo style) {
        final String weight = text.attr("fo:font-weight");
        if (weight != null) {
            style.bold = "bold".equals(weight) || toInt(weight, 400) >= 600;
        }
        final String fontStyle = text.attr("fo:font-style");
        if (fontStyle != null) {
            style.italic = "italic".equals(fontStyle) || "oblique".equals(fontStyle);
        }
        final String underline = text.attr("style:text-underline-style");
        if (underline != null) {
            style.underline = !"none".equals(underline);
        }
        final String strike = text.attr("style:text-line-through-style");
        if (strike != null) {
            style.strike = !"none".equals(strike);
        }
        final String position = text.attr("style:text-position");
        if (position != null) {
            final String first = position.trim().split("\\s+")[0];
            if ("super".equals(first)) {
                style.vert = Paragraph.VERT_SUPER;
            } else if ("sub".equals(first)) {
                style.vert = Paragraph.VERT_SUB;
            } else if (first.endsWith("%")) {
                final int percent = toInt(first.substring(0, first.length() - 1), 0);
                style.vert = percent > 0 ? Paragraph.VERT_SUPER : percent < 0 ? Paragraph.VERT_SUB : Paragraph.VERT_NONE;
            }
        }
        final String display = text.attr("text:display");
        if (display != null) {
            style.hidden = "none".equals(display);
        }
    }

    /** What a style and those it is based on make of text, over what it already has. */
    private void applyText(Paragraph.Style target, String family, String name) {
        final Boolean bold = resolve(family, name, 0);
        final Boolean italic = resolve(family, name, 1);
        final Boolean underline = resolve(family, name, 2);
        final Boolean strike = resolve(family, name, 3);
        if (bold != null) {
            target.bold = bold;
        }
        if (italic != null) {
            target.italic = italic;
        }
        if (underline != null) {
            target.underline = underline;
        }
        if (strike != null) {
            target.strike = strike;
        }
        for (int depth = 0; name != null && depth < 10; depth++) {
            final StyleInfo style = styles.get(family + "/" + name);
            if (style == null) {
                break;
            }
            if (style.vert >= 0) {
                target.vert = style.vert;
                break;
            }
            name = style.parent;
        }
    }

    private Boolean resolveHidden(String family, String name) {
        return resolve(family, name, 4);
    }

    /** A property along a style's parents: 0 bold, 1 italic, 2 underline, 3 strike, 4 hidden. */
    private Boolean resolve(String family, String name, int property) {
        for (int depth = 0; name != null && depth < 10; depth++) {
            final StyleInfo style = styles.get(family + "/" + name);
            if (style == null) {
                return null;
            }
            final Boolean value = property == 0 ? style.bold : property == 1 ? style.italic
                    : property == 2 ? style.underline : property == 3 ? style.strike : style.hidden;
            if (value != null) {
                return value;
            }
            name = style.parent;
        }
        return null;
    }

    private int resolveAlign(String name) {
        for (int depth = 0; name != null && depth < 10; depth++) {
            final StyleInfo style = styles.get("paragraph/" + name);
            if (style == null) {
                return -1;
            }
            if (style.align >= 0) {
                return style.align;
            }
            name = style.parent;
        }
        return -1;
    }

    /** A paragraph that is a heading by its style alone: Title and Subtitle. */
    private int headingFromStyle(String name) {
        for (int depth = 0; name != null && depth < 10; depth++) {
            final StyleInfo style = styles.get("paragraph/" + name);
            if (style == null) {
                return 0;
            }
            final String display = style.displayName == null ? "" : style.displayName.toLowerCase(Locale.US);
            if ("title".equals(display)) {
                return 1;
            }
            if ("subtitle".equals(display)) {
                return 3;
            }
            name = style.parent;
        }
        return 0;
    }

    private boolean ordered(String listStyle, int level) {
        final Map<Integer, Boolean> levels = listStyle == null ? null : listStyles.get(listStyle);
        if (levels == null) {
            return false;
        }
        final Boolean ordered = levels.get(level);
        return ordered != null && ordered;
    }

    private void readProperties() throws Exception {
        final XmlNode root = readXml("meta.xml");
        final XmlNode meta = root == null ? null : root.child("office:meta");
        String language = null;
        if (meta != null) {
            final XmlNode title = meta.child("dc:title");
            XmlNode author = meta.child("meta:initial-creator");
            if (author == null || author.text().trim().length() == 0) {
                author = meta.child("dc:creator");
            }
            final XmlNode lang = meta.child("dc:language");
            if (title != null) {
                book.setTitle(title.text());
            }
            if (author != null) {
                book.setAuthor(author.text());
            }
            language = lang == null ? null : lang.text().trim();
        }
        if (language == null || language.length() == 0) {
            language = defaultLanguage;
        }
        if (language != null) {
            book.setLanguage(language);
        }
    }

    private XmlNode readXml(String path) throws Exception {
        final ZipEntry entry = zip.getEntry(path);
        if (entry == null) {
            return null;
        }
        final InputStream in = zip.getInputStream(entry);
        try {
            final XmlPullParser xpp = XmlParser.buildPullParser();
            xpp.setInput(in, null);
            int event = xpp.getEventType();
            while (event != XmlPullParser.START_TAG && event != XmlPullParser.END_DOCUMENT) {
                event = xpp.next();
            }
            return event == XmlPullParser.START_TAG ? XmlNode.read(xpp) : null;
        } finally {
            in.close();
        }
    }

    // ---- helpers -------------------------------------------------------------------------------

    private static int alignment(String align) {
        if (align == null) {
            return -1;
        }
        if ("center".equals(align)) {
            return Paragraph.ALIGN_CENTER;
        }
        if ("end".equals(align) || "right".equals(align)) {
            return Paragraph.ALIGN_RIGHT;
        }
        if ("justify".equals(align)) {
            return Paragraph.ALIGN_JUSTIFY;
        }
        return Paragraph.ALIGN_LEFT;
    }

    private static int toInt(String value, int otherwise) {
        if (value == null) {
            return otherwise;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    /** Base64, as office:binary-data holds a picture; java.util.Base64 is API 26. */
    static byte[] base64(String text) {
        final ByteArrayOutputStream out = new ByteArrayOutputStream(text.length() * 3 / 4);
        int buffer = 0;
        int bits = 0;
        for (int i = 0; i < text.length(); i++) {
            final char c = text.charAt(i);
            final int value;
            if (c >= 'A' && c <= 'Z') {
                value = c - 'A';
            } else if (c >= 'a' && c <= 'z') {
                value = c - 'a' + 26;
            } else if (c >= '0' && c <= '9') {
                value = c - '0' + 52;
            } else if (c == '+' || c == '-') {
                value = 62;
            } else if (c == '/' || c == '_') {
                value = 63;
            } else if (c == '=') {
                break;
            } else {
                continue; // line breaks and spaces
            }
            buffer = ((buffer << 6) | value) & 0xFFFFFF;
            bits += 6;
            if (bits >= 8) {
                bits -= 8;
                out.write((buffer >> bits) & 0xFF);
            }
        }
        return out.toByteArray();
    }
}
