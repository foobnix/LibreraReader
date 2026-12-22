package com.foobnix.hypen;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Random;

/**
 * HypenUtils.scan must leave the place in the markup exactly where tokenize leaves it, or a book
 * hyphenated in batches on several threads would come out different from one done in one go.
 */
public class HypenUtilsScanTest {

    private static final String[] PARTS = {
            "<p>", "</p>", "<p class=\"a\"", ">", "<", "/>", "&amp;", "&", ";", "_", "word ", "hyphenation ",
            "<style>", "<style type=\"text/css\">", "</style>", "<STYLE>", "</STYLE ", "<styled>", "<script>",
            "</script>", "<script src=\"x\"/>", "<br/>", "text-anchor: middle;", ".a { b: c }", "</",
            "<title>", "</title>", "<a id=\"1\"></a>", "été ", "хорошо ",
            " ", "\n", "/", "<!-- c -->", "<!--", "-->", "<![CDATA[", "]]>", "<a title=\"x > y\">", "<a title='", "'", "\"", "=", "<image l:href=\"#i\"/>",
    };

    private static final HypenUtils.TokensListener NOTHING = new HypenUtils.TokensListener() {
        @Override
        public void findText(String text) {
        }

        @Override
        public void findOther(char ch) {
        }
    };

    @Test
    public void scanEndsWhereTokenizeEnds() {
        final Random random = new Random(42);
        for (int round = 0; round < 3000; round++) {
            HypenUtils.resetTokenizer();
            final HypenUtils.TokenizerState scan = new HypenUtils.TokenizerState();
            final int lines = 1 + random.nextInt(30);
            for (int l = 0; l < lines; l++) {
                final StringBuilder line = new StringBuilder();
                final int parts = random.nextInt(12);
                for (int p = 0; p < parts; p++) {
                    line.append(PARTS[random.nextInt(PARTS.length)]);
                }
                HypenUtils.tokenize(line.toString(), NOTHING);
                HypenUtils.scan(scan, line.toString());
                assertEquals("round " + round + " line " + l + ": " + line, HypenUtils.tokenizerState(), scan);
            }
        }
    }

    @Test
    public void aThreadStartsWhereItIsPut() {
        HypenUtils.resetTokenizer();
        final HypenUtils.TokenizerState inStyle = new HypenUtils.TokenizerState();
        HypenUtils.scan(inStyle, "<style>.extraordinary {");
        HypenUtils.setTokenizerState(inStyle);
        assertEquals(inStyle, HypenUtils.tokenizerState());
        final StringBuilder words = new StringBuilder();
        HypenUtils.tokenize("text-anchor } </style> after", new HypenUtils.TokensListener() {
            @Override
            public void findText(String text) {
                words.append('[').append(text).append(']');
            }

            @Override
            public void findOther(char ch) {
            }
        });
        // nothing inside the stylesheet is a word
        assertEquals("[after]", words.toString());
    }
}
