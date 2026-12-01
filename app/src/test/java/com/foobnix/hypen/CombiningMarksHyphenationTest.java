package com.foobnix.hypen;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.text.Normalizer;

/**
 * Words whose letters carry combining marks, through the tokenizer as a book's text goes.
 *
 * Indic scripts write vowel signs and the virama as marks. The tokenizer used to end a word at
 * every char that is not a letter, so हिन्दी reached the hyphenator as ह, न, द - each too short to
 * break - and no Indic book was ever hyphenated. The breaks expected here are TeX's (a plain Liang
 * implementation run on the hyph-utf8 files).
 */
public class CombiningMarksHyphenationTest {

    private static String hyphenate(HyphenPattern pattern, String text) {
        final DefaultHyphenator hyphenator = new DefaultHyphenator(pattern);
        final StringBuilder out = new StringBuilder();
        HypenUtils.resetTokenizer();
        HypenUtils.tokenize(text, new HypenUtils.TokensListener() {
            @Override
            public void findText(String word) {
                // As HypenUtils.applyHypnes: a word of three chars or fewer is left alone
                if (word.length() <= 3) {
                    out.append(word);
                } else {
                    hyphenator.hyphenate(word, out, "-");
                }
            }

            @Override
            public void findOther(char ch) {
                out.append(ch);
            }
        });
        return out.toString();
    }

    @Test
    public void hindi() {
        assertEquals("हि-न्दी भा-र-तीय सं-वि-धान वि-श्व-वि-द्या-लय",
                hyphenate(HyphenPattern.hi, "हिन्दी भारतीय संविधान विश्वविद्यालय"));
    }

    @Test
    public void bengali() {
        assertEquals("বাং-লা ভা-ষা বি-শ্ব-বি-দ্যা-ল-য়",
                hyphenate(HyphenPattern.bn, "বাংলা ভাষা বিশ্ববিদ্যালয়"));
    }

    @Test
    public void tamil() {
        assertEquals("தமிழ் மொ-ழி பல்-க-லைக்-க-ழ-கம்",
                hyphenate(HyphenPattern.ta, "தமிழ் மொழி பல்கலைக்கழகம்"));
    }

    @Test
    public void otherIndicScripts() {
        assertEquals("తె-లు-గు వి-శ్వ-వి-ద్యా-ల-యం", hyphenate(HyphenPattern.te, "తెలుగు విశ్వవిద్యాలయం"));
        assertEquals("ಕನ್ನಡ ವಿ-ಶ್ವ-ವಿ-ದ್ಯಾ-ಲಯ", hyphenate(HyphenPattern.kn, "ಕನ್ನಡ ವಿಶ್ವವಿದ್ಯಾಲಯ"));
        assertEquals("മല-യാ-ളം സർ-വ്വ-ക-ലാ-ശാല", hyphenate(HyphenPattern.ml, "മലയാളം സർവ്വകലാശാല"));
        assertEquals("ગુ-જ-રા-તી વિ-શ્વ-વિ-દ્યા-લય", hyphenate(HyphenPattern.gu, "ગુજરાતી વિશ્વવિદ્યાલય"));
    }

    /**
     * Decomposed Latin (a + U+0301) is now one word too. Without the guard the Czech patterns break
     * before the accent itself: "ne-za-́-vis-lost".
     */
    @Test
    public void decomposedAccentStaysOnItsLetter() {
        final String czech = hyphenate(HyphenPattern.cs, Normalizer.normalize("nezávislost", Normalizer.Form.NFD));
        assertEquals("ne-zá-vis-lost", Normalizer.normalize(czech, Normalizer.Form.NFC));

        final String turkish = hyphenate(HyphenPattern.tr, Normalizer.normalize("bağımsızlık", Normalizer.Form.NFD));
        assertEquals("ba-ğım-sız-lık", Normalizer.normalize(turkish, Normalizer.Form.NFC));
    }

    @Test
    public void composedTextUnchanged() {
        assertEquals("ne-zá-vis-lost", hyphenate(HyphenPattern.cs, "nezávislost"));
        assertEquals("Не-сколь-ким экс-пер-там", hyphenate(HyphenPattern.ru, "Нескольким экспертам"));
        assertEquals("Sil-ben-tren-nung, hy-phen-ation", hyphenate(HyphenPattern.de, "Silbentrennung,")
                + " " + hyphenate(HyphenPattern.en, "hyphenation"));
    }

    @Test
    public void marksAreWordChars() {
        assertEquals(true, HypenUtils.isWordChar('ि'));  // Devanagari vowel sign i
        assertEquals(true, HypenUtils.isWordChar('्'));  // virama
        assertEquals(true, HypenUtils.isWordChar('‍'));  // zero width joiner
        assertEquals(true, HypenUtils.isWordChar('́'));  // combining acute
        assertEquals(false, HypenUtils.isWordChar('­')); // soft hyphen
        assertEquals(false, HypenUtils.isWordChar('-'));
        assertEquals(false, HypenUtils.isWordChar(' '));
    }
}
