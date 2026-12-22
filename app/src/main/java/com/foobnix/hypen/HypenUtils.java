package com.foobnix.hypen;

import com.foobnix.android.utils.LOG;
import com.foobnix.android.utils.TxtUtils;
import com.foobnix.model.AppData;
import com.foobnix.model.AppState;
import com.foobnix.model.SimpleMeta;
import com.foobnix.pdf.info.model.BookCSS;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringTokenizer;
import java.util.concurrent.ConcurrentHashMap;


public class HypenUtils {

    /**
     * The soft hyphen the hyphenator breaks words with, written as a numeric character reference
     * rather than {@code &shy;}.
     *
     * The name {@code shy} is an HTML entity. It is not defined in XML, and the books this is
     * written into are XHTML carrying no DTD that would define it - so an XML parser stops dead
     * at the first one. MuPDF parses the markup loosely and never minded, but foliate-js hands
     * each section to the browser's own XML parser, which rejects the document and renders only
     * the part before the first break. A hyphenated section came out blank: an empty reading page
     * and an empty thumbnail for every page in it. {@code &#173;} is the same character, is valid
     * XML with no DTD at all, and is read identically by both engines.
     */
    public static final String SHY = "&#173;";
    /**
     * Raised whenever the hyphenation patterns change: it is part of the name of every converted
     * book, so a book hyphenated with the old patterns is converted again.
     * 2: the hyph-utf8 patterns of 2026, Russian breaks off "не".
     * 3: words keep their combining marks, so Indic scripts are hyphenated.
     * 4: attribute values with a '>' in them, comments and CDATA are left as they are.
     */
    public static final int PATTERNS_VERSION = 4;
    /** Every word hyphenated so far, shared by the threads a book is converted on. */
    public static final Map<String, String> cache = new ConcurrentHashMap<>();
    private static volatile DefaultHyphenator instance = new DefaultHyphenator(HyphenPattern.error);

    /**
     * Where the tokenizer is in the markup. It carries over from one line to the next, as a tag or
     * a stylesheet can span lines, and is reset at the start of each file. Each thread has its
     * own: an EPUB's files are hyphenated on several at once (EpubExtractor), and one thread
     * reading another's "inside a tag" would leave a whole line unhyphenated or hyphenate a tag.
     */
    public static final class TokenizerState {
        boolean ignore;
        boolean ignore1;
        /** The tag being read if it opens a stylesheet or a script, whose text is not book text. */
        String rawOpening;
        /** The stylesheet or script being read: a soft hyphen in `text-anchor` breaks the rule. */
        String rawElement;
        /** The quote that closes the attribute value being read, 0 outside one: a '>' is allowed in it. */
        char quote;
        /** What ends the comment or CDATA section being read, null outside one. */
        String section;

        /** Whether the char just passed by {@link #next} is markup, a stylesheet or an entity, not text. */
        boolean isMarkup() {
            return ignore || ignore1 || rawElement != null || section != null;
        }

        /** Moves past the char at {@code i}. */
        void next(final String in, final int i, final char ch) {
            if (section != null) {
                if (ch == '>' && i >= 2 && in.startsWith(section, i - 2)) {
                    section = null;
                }
                return;
            }
            if (rawElement != null) {
                if (ch == '<' && isTagAt(in, i, "</" + rawElement)) {
                    rawElement = null;
                    ignore1 = true;
                }
                return;
            }
            if (quote != 0) {
                if (ch != '<') {
                    if (ch == quote) {
                        quote = 0;
                    }
                    return;
                }
                // Not allowed in a value: its closing quote is missing, and here is the next tag
                quote = 0;
            }
            switch (ch) {
                case '<':
                    ignore = false; // an entity does not go on into a tag
                    if (in.startsWith("<!--", i)) {
                        section = "-->";
                    } else if (in.startsWith("<![CDATA[", i)) {
                        section = "]]>";
                    } else {
                        ignore1 = true;
                        if (isTagAt(in, i, "<style")) {
                            rawOpening = "style";
                        } else if (isTagAt(in, i, "<script")) {
                            rawOpening = "script";
                        }
                    }
                    break;
                case '>':
                    ignore1 = false;
                    if (rawOpening != null) {
                        final boolean selfClosed = i > 0 && in.charAt(i - 1) == '/';
                        rawElement = selfClosed ? null : rawOpening;
                        rawOpening = null;
                    }
                    break;
                case '"':
                case '\'':
                    if (ignore1 && isAfterEquals(in, i)) {
                        quote = ch;
                    }
                    break;
                case '&':
                    if (!ignore1) {
                        ignore = true;
                    }
                    break;
                case ';':
                case '_':
                    ignore = false;
                    break;
                default:
                    break;
            }
        }

        private static boolean isAfterEquals(final String in, int i) {
            do {
                i--;
            } while (i >= 0 && Character.isWhitespace(in.charAt(i)));
            return i >= 0 && in.charAt(i) == '=';
        }

        public TokenizerState copy() {
            final TokenizerState copy = new TokenizerState();
            copy.ignore = ignore;
            copy.ignore1 = ignore1;
            copy.rawOpening = rawOpening;
            copy.rawElement = rawElement;
            copy.quote = quote;
            copy.section = section;
            return copy;
        }

        @Override
        public boolean equals(Object o) {
            if (!(o instanceof TokenizerState)) {
                return false;
            }
            final TokenizerState t = (TokenizerState) o;
            return ignore == t.ignore && ignore1 == t.ignore1 && eq(rawOpening, t.rawOpening)
                    && eq(rawElement, t.rawElement) && quote == t.quote && eq(section, t.section);
        }

        @Override
        public int hashCode() {
            return (ignore ? 1 : 0) + (ignore1 ? 2 : 0);
        }

        @Override
        public String toString() {
            return "ignore=" + ignore + " ignore1=" + ignore1 + " rawOpening=" + rawOpening
                    + " rawElement=" + rawElement + " quote=" + (int) quote + " section=" + section;
        }

        private static boolean eq(String a, String b) {
            return a == null ? b == null : a.equals(b);
        }
    }

    /** A copy of this thread's place in the markup. */
    public static TokenizerState tokenizerState() {
        return STATE.get().copy();
    }

    /** Puts this thread at a place in the markup, as if it had just tokenized up to there. */
    public static void setTokenizerState(final TokenizerState state) {
        final TokenizerState mine = STATE.get();
        mine.ignore = state.ignore;
        mine.ignore1 = state.ignore1;
        mine.rawOpening = state.rawOpening;
        mine.rawElement = state.rawElement;
        mine.quote = state.quote;
        mine.section = state.section;
    }

    /**
     * Moves {@code state} past {@code in} exactly as {@link #tokenize} moves its own, without
     * finding the words: so a long text can be cut in pieces and each piece hyphenated on a
     * thread of its own, starting from the place the one before it ended.
     */
    public static void scan(final TokenizerState state, final String in) {
        final int length = in.length();
        for (int i = 0; i < length; i++) {
            state.next(in, i, in.charAt(i));
        }
    }

    private static final ThreadLocal<TokenizerState> STATE = new ThreadLocal<TokenizerState>() {
        @Override
        protected TokenizerState initialValue() {
            return new TokenizerState();
        }
    };

    public static void applyLanguage(String lang) {
        if (lang == null) {
            return;
        }
        try {
            if (lang.length() > 2) {
                lang = lang.substring(0, 2).toLowerCase(Locale.US);
            }
            if ("sp".equals(lang)) {
                lang = "es";
            }

            HyphenPattern pattern = HyphenPattern.error;

            HyphenPattern[] values = HyphenPattern.values();
            for (HyphenPattern p : values) {
                if (p.lang.equals(lang)) {
                    pattern = p;
                }
            }
            if (instance.pattern != pattern) {
                instance = new DefaultHyphenator(pattern);
                cache.clear();
            }
        } catch (Exception e) {
            LOG.e(e);
            instance = new DefaultHyphenator(HyphenPattern.error);
        }
        LOG.d("My-pattern-lang", instance.pattern.lang);

    }

    public static String applyHypnes(String htmlEncode) {
        List<SimpleMeta> replacements = AppData.get().getAllTextReplaces();
        return applyHypnesNewMy(htmlEncode, replacements);
    }

    public static String applyHypnes(String htmlEncode, List<SimpleMeta> replacements) {
        return applyHypnesNewMy(htmlEncode, replacements);
    }

    private static String applyHypnesNewMy(final String input2, List<SimpleMeta> replacements) {
        if (input2 == null || input2.length() == 0) {
            return "";
        }
        // Read once per line rather than once per word: AppState.get() is synchronized
        final AppState state = AppState.get();
        return applyHypnes(input2, replacements, state.isBionicMode, BookCSS.get().isAutoHypens,
                state.isEnableTextReplacement);
    }

    /**
     * The same, with the settings it reads passed in. A converter reads them once per file: on
     * the threads a book is converted on, the lock AppState.get() takes on every line is a queue.
     */
    public static String applyHypnes(final String input2, List<SimpleMeta> replacements,
                                      final boolean bionic, final boolean hyphens,
                                      final boolean textReplacement) {
        if (input2 == null || input2.length() == 0) {
            return "";
        }
        final DefaultHyphenator hyphenator = instance;
        String input = textReplacement ? replace(input2, replacements) : input2;

        // Room for a soft hyphen in a word in every few, so the text is not copied as it grows
        final StringBuilder res = new StringBuilder(input.length() + input.length() / 4);

        tokenize(input, new TokensListener() {

            @Override
            public void findOther(char ch) {
                res.append(ch);
            }

            @Override
            public void findText(String w) {


                if (bionic) {
                    res.append(TxtUtils.toBionicWord(w));
                    return;
                }
                if (!hyphens) {
                    res.append(w);
                    return;
                }

                if (w.length() <= 3) {
                    res.append(w);
                } else {
                    String obj = cache.get(w);
                    if (obj != null) {
                        res.append(obj);
                    } else {
                        try {
                            StringBuilder result = new StringBuilder();
                            hyphenator.hyphenate(w, result, SHY);
                            String join = result.toString();
                            res.append(join);
                            cache.put(w, join);
                        } catch (Exception e) {
                            res.append(w);
                            cache.put(w, w);
                        }
                    }
                }
            }

        });

        String out = res.toString();
        //LOG.d("applyHypnesNewMy-out",out);

        return out;
    }

    /** The user's text replacements applied to a line, as applyHypnes does before hyphenating. */
    public static String replace(String input, List<SimpleMeta> replacements) {
        if (replacements == null) {
            return input;
        }
        for (SimpleMeta it : replacements) {
            if (TxtUtils.isNotEmpty(it.name)) {
                if (it.name.startsWith("*")) {
                    String regexp = it.name.substring(1);
                    input = TxtUtils.replaceAll(input, regexp, it.path);
                } else {
                    input = input.replace(it.name, it.path);
                }
            }
        }
        return input;
    }

    public static String applyHypnesOld2(String input) {
        if (input == null || input.length() == 0) {
            return "";
        }
        // hack
        input = input.replace("<", " <").replace(">", "> ");

        StringTokenizer split = new StringTokenizer(input, " ", true);
        StringBuilder res = new StringBuilder();

        while (split.hasMoreTokens()) {
            String w = split.nextToken();

            if (w.equals(" ")) {
                res.append(" ");
                continue;
            }

            if (w.length() <= 3) {
                res.append(w);
                continue;
            }

            if (w.contains("<") || w.contains(">") || w.contains("=") || w.contains("&")) {
                res.append(w);
                continue;
            }

            char first = w.charAt(0);
            boolean startWithOther = false;
            if (!Character.isLetter(first)) {
                startWithOther = true;
                w = w.substring(1, w.length());
            }

            int endIndex = -1;
            String last = "";
            for (int i = w.length() / 2 + 1; i < w.length(); i++) {
                if (!Character.isLetter(w.charAt(i))) {
                    endIndex = i;
                    last = w.substring(endIndex);
                    w = w.substring(0, endIndex);
                    break;
                }
            }

            String result = null;
            if (w.contains("-")) {
                int find = w.indexOf("-");
                String p1 = w.substring(0, find);
                String p2 = w.substring(find + 1, w.length());
                result = join(instance.hyphenate(p1), SHY) + "-" + join(instance.hyphenate(p2), SHY);
                if (p2.contains("-")) {
                    result = result.replace("-" + SHY, "-");
                }

            } else {
                result = join(instance.hyphenate(w), SHY);
            }

            if (startWithOther) {
                result = String.valueOf(first) + result;
            }

            if (endIndex > 1) {
                result = result + last;
            }
            res.append(result);

        }

        String result = res.toString();
        result = result.replace(" <", "<").replace("> ", ">");
        return result;
    }

    public static String join(List<String> list, String delimiter) {
        if (list == null || list.size() == 0) {
            return "";
        }
        StringBuilder result = new StringBuilder(list.get(0));
        for (int i = 1; i < list.size(); i++) {
            result.append(delimiter).append(list.get(i));
        }
        String string = result.toString();
        return string;
        // return string.replace(SHY + SHY, SHY);
    }

    /** Forgets this thread's place in the markup, at the start of a file. */
    public static void resetTokenizer() {
        final TokenizerState state = STATE.get();
        state.ignore = false;
        state.ignore1 = false;
        state.rawOpening = null;
        state.rawElement = null;
        state.quote = 0;
        state.section = null;
    }

    private static boolean isTagAt(String in, int at, String tag) {
        final int end = at + tag.length();
        if (!in.regionMatches(true, at, tag, 0, tag.length())) {
            return false;
        }
        if (end == in.length()) {
            return true;
        }
        final char next = in.charAt(end);
        return next == '>' || next == '/' || Character.isWhitespace(next);
    }


    /**
     * Whether a char belongs to a word. Letters, and the marks written on them: Indic scripts
     * write vowel signs and the virama as combining marks, and joiners shape the conjuncts - split
     * at them, हिन्दी came to the hyphenator as ह, न, द, each too short to break, so those
     * languages were never hyphenated. Decomposed Latin (e + U+0301) stays one word as well.
     */
    static boolean isWordChar(char ch) {
        return Character.isLetter(ch) || DefaultHyphenator.isMarkOrJoiner(ch);
    }

    public static void tokenize(String in, TokensListener listener) {
        final TokenizerState state = STATE.get();
        StringBuilder res = new StringBuilder();
        final int length = in.length();
        for (int i = 0; i < length; i++) {
            char ch = in.charAt(i);
            state.next(in, i, ch);

            if (state.isMarkup()) {
                if (res.length() > 0) {
                    listener.findText(res.toString());
                    res.setLength(0);
                }

                listener.findOther(ch);
                continue;
            }

            if (isWordChar(ch)) {
                res.append(ch);
            } else {
                if (res.length() > 0) {
                    listener.findText(res.toString());
                    res.setLength(0);
                }
                listener.findOther(ch);
            }

        }
        if (res.length() > 0) {
            listener.findText(res.toString());
            res.setLength(0);
        }

    }

    public static interface TokensListener {
        void findText(String text);

        void findOther(char ch);
    }
}
