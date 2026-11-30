package com.foobnix.hypen;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The TeX hyphenation patterns of each language Librera hyphenates.
 *
 * The patterns are the files of hyph-utf8 (https://github.com/hyphenation/tex-hyphen,
 * hyph-utf8/tex/generic/hyph-utf8/patterns/txt), copied unchanged into
 * {@code src/main/resources/hyphen/} - taken at commit 5684c0f51c0b, 2026-02-24. To update them,
 * copy the newer files over; a change Librera wants on top of TeX goes in {@link #dropped}, never
 * into the files themselves.
 *
 * leftMin / rightMin are Librera's own, kept from the patterns it used before (hypher.js), which
 * in a few languages ask for more letters on a side than TeX's typesetting defaults.
 *
 * A language's file is read only when a book in it is hyphenated, see {@link #patterns()}.
 */
public enum HyphenPattern {

    error("error", 0, 0),
    en("en", 2, 3, "en-us"),
    es("es", 2, 2, "es"),
    da("da", 2, 2, "da"),
    ga("ga", 2, 2, "ga"),
    hy("hy", 1, 2, "hy"),
    gu("gu", 2, 2, "gu"),
    uk("uk", 2, 2, "uk"),
    bn("bn", 2, 2, "bn"),
    hi("hi", 2, 2, "hi"),
    sl("sl", 2, 2, "sl"),
    pl("pl", 2, 2, "pl"),
    eo("eo", 2, 2, "eo"),
    et("et", 3, 3, "et"),
    it("it", 2, 2, "it"),
    cs("cs", 2, 2, "cs"),
    fr("fr", 3, 3, "fr"),
    pt("pt", 2, 4, "pt"),
    lt("lt", 2, 2, "lt"),
    /** Polytonic patterns: they also cover monotonic text, the tonos as well as the oxia. */
    el("el", 2, 2, "el-polyton"),
    ca("ca", 3, 3, "ca"),
    kn("kn", 2, 2, "kn"),
    ml("ml", 2, 2, "ml"),
    tr("tr", 2, 2, "tr"),
    fi("fi", 2, 2, "fi"),
    ta("ta", 2, 2, "ta"),
    sk("sk", 2, 2, "sk"),
    te("te", 2, 2, "te"),
    de("de", 2, 2, "de-1996"),
    ro("ro", 2, 3, "ro"),
    /** Serbian is written in both scripts: the Latin and the Cyrillic sets share no letter. */
    sr("sr", 2, 2, "sh-latn", "sr-cyrl"),
    lv("lv", 2, 3, "lv"),
    /**
     * Without {@code .не8 8не.}: ruhyphen's optional rule that never breaks off a leading or
     * trailing "не" (README of ruhyphen: "ne" means "not", and a reader might stumble on it).
     * Russian dictionaries hyphenate "не-сколь-ко", "впол-не", and in a narrow justified column the
     * rule left a whole line to a word or two: "ного юноши-атлета." stretched across the page
     * because "Нескольким" could only break as "Несколь-ким", which did not fit.
     */
    ru("ru", 2, 2, new String[]{"ru"}, ".не8", "8не."),
    be("be", 2, 2, "be"),
    sv("sv", 2, 2, "sv"),
    la("la", 2, 2, "la"),
    nl("nl", 2, 2, "nl");

    public final String lang;
    public final int leftMin;
    public final int rightMin;
    /** The hyph-utf8 tags of the pattern files, as in {@code hyph-<tag>.pat.txt}. */
    private final String[] files;
    /** Patterns of the files Librera leaves out. */
    private final List<String> dropped;

    HyphenPattern(String lang, int leftMin, int rightMin, String... files) {
        this(lang, leftMin, rightMin, files, new String[0]);
    }

    HyphenPattern(String lang, int leftMin, int rightMin, String[] files, String... dropped) {
        this.lang = lang;
        this.leftMin = leftMin;
        this.rightMin = rightMin;
        this.files = files;
        this.dropped = Arrays.asList(dropped);
    }

    /** The resource a pattern file is read from. */
    static String resource(String tag) {
        return "/hyphen/hyph-" + tag + ".pat.txt";
    }

    /** The patterns, TeX's notation: {@code .}  marks a word's edge, a digit the break value there. */
    public List<String> patterns() throws IOException {
        final List<String> out = new ArrayList<>();
        for (String tag : files) {
            final InputStream in = HyphenPattern.class.getResourceAsStream(resource(tag));
            if (in == null) {
                throw new IOException("No hyphenation patterns " + resource(tag));
            }
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    line = line.trim();
                    if (!line.isEmpty() && !dropped.contains(line)) {
                        out.add(line);
                    }
                }
            }
        }
        return out;
    }
}
