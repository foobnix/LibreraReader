package com.foobnix.hypen;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

public class HyphenPatternTest {

    private static String hyphenate(HyphenPattern pattern, String word) {
        final StringBuilder out = new StringBuilder();
        new DefaultHyphenator(pattern).hyphenate(word, out, "-");
        return out.toString();
    }

    @Test
    public void everyLanguageHasItsPatterns() throws Exception {
        for (HyphenPattern p : HyphenPattern.values()) {
            if (p == HyphenPattern.error) {
                continue;
            }
            assertFalse(p.name(), p.patterns().isEmpty());
            new DefaultHyphenator(p);
        }
    }

    /**
     * A long word of each language, broken as TeX breaks it with these patterns and Librera's
     * hyphenmins (checked against a plain Liang implementation run on the hyph-utf8 files).
     */
    @Test
    public void everyLanguageBreaksALongWord() {
        final Map<HyphenPattern, String> words = new HashMap<>();
        words.put(HyphenPattern.en, "hy-phen-ation");
        words.put(HyphenPattern.es, "pa-ra-le-le-pípe-do");
        words.put(HyphenPattern.da, "uaf-hæn-gig-hed");
        words.put(HyphenPattern.ga, "neamh-spleách-as");
        words.put(HyphenPattern.hy, "հա-յաստանյան");
        words.put(HyphenPattern.gu, "ગુ-જ-રા-તી-ભા-ષા");
        words.put(HyphenPattern.uk, "укра-їн-сько-го");
        words.put(HyphenPattern.bn, "বাং-লা-ভা-ষা");
        words.put(HyphenPattern.hi, "हि-न्दी-भा-षा");
        words.put(HyphenPattern.sl, "pre-bi-val-stvo");
        words.put(HyphenPattern.pl, "nie-za-leż-ność");
        words.put(HyphenPattern.eo, "es-pe-ran-to-lin-g-vo");
        words.put(HyphenPattern.et, "ise-seis-vus");
        words.put(HyphenPattern.it, "pre-ci-pi-te-vo-lis-si-me-vol-men-te");
        words.put(HyphenPattern.cs, "ne-zá-vis-lost");
        words.put(HyphenPattern.fr, "anti-cons-ti-tu-tion-nel-le-ment");
        words.put(HyphenPattern.pt, "in-cons-ti-tu-ci-o-na-lis-si-ma-mente");
        words.put(HyphenPattern.lt, "ne-pri-klau-so-my-bė");
        words.put(HyphenPattern.el, "ανε-ξαρ-τη-σία");
        words.put(HyphenPattern.ca, "inde-pen-dèn-cia");
        words.put(HyphenPattern.kn, "ಕನ್ನ-ಡ-ಭಾ-ಷೆ");
        words.put(HyphenPattern.ml, "മല-യാ-ള-ഭാഷ");
        words.put(HyphenPattern.tr, "ba-ğım-sız-lık");
        words.put(HyphenPattern.fi, "it-se-näi-syys");
        words.put(HyphenPattern.ta, "தமிழ்-மொ-ழி");
        words.put(HyphenPattern.sk, "ne-zá-vis-losť");
        words.put(HyphenPattern.te, "తె-లు-గు-భాష");
        words.put(HyphenPattern.de, "Sil-ben-tren-nung");
        words.put(HyphenPattern.ro, "in-de-pen-dența");
        words.put(HyphenPattern.lv, "ne-at-ka-rība");
        words.put(HyphenPattern.ru, "не-за-ви-си-мость");
        words.put(HyphenPattern.be, "неза-ле-ж-насць");
        words.put(HyphenPattern.sv, "själv-stän-dig-het");
        words.put(HyphenPattern.la, "in-de-pen-den-tia");
        words.put(HyphenPattern.nl, "on-af-han-ke-lijk-heid");
        words.put(HyphenPattern.sr, "ne-za-vi-snost");

        for (HyphenPattern p : HyphenPattern.values()) {
            if (p == HyphenPattern.error) {
                continue;
            }
            final String expected = words.get(p);
            assertTrue("no word for " + p, expected != null);
            assertEquals(p.name(), expected, hyphenate(p, expected.replace("-", "")));
        }
    }

    /** hyph-uk has no rule like Russian's {@code .не8}: "не" and "ні" break off at either end. */
    @Test
    public void ukrainianBreaksOffNeAndNi() {
        assertEquals("не-ба-га-то", hyphenate(HyphenPattern.uk, "небагато"));
        assertEquals("Не-спо-ді-ва-но", hyphenate(HyphenPattern.uk, "Несподівано"));
        assertEquals("ні-ко-ли", hyphenate(HyphenPattern.uk, "ніколи"));
        assertEquals("Ні-за-що", hyphenate(HyphenPattern.uk, "Нізащо"));
        assertEquals("рів-не", hyphenate(HyphenPattern.uk, "рівне"));
        assertEquals("дав-ні-ше", hyphenate(HyphenPattern.uk, "давніше"));
    }

    @Test
    public void serbianBothScripts() {
        assertEquals("ne-za-vi-snost", hyphenate(HyphenPattern.sr, "nezavisnost"));
        assertEquals("не-за-ви-сност", hyphenate(HyphenPattern.sr, "независност"));
    }

    @Test
    public void dottedCapitalIDoesNotShiftTheBreaks() {
        // String.toLowerCase(Locale.US) makes "İ" two chars, which shifted every break after it
        assertEquals(hyphenate(HyphenPattern.tr, "istanbul"), hyphenate(HyphenPattern.tr, "İstanbul").replace('İ', 'i'));
    }
}
