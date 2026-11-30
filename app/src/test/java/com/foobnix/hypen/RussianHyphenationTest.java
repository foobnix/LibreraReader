package com.foobnix.hypen;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * Russian hyphenation of a justified paragraph that showed a whole line given to two words:
 *
 * <pre>
 * мраморная статуя обнажен-
 * ного                юноши-атлета.
 * Нескольким экспертам чу-
 * </pre>
 *
 * "Нескольким" could only break as "Несколь-ким", too long for the line: ruhyphen's optional
 * {@code .не8} never breaks off a leading "не". Librera drops it, so "Не-" fills the line.
 */
public class RussianHyphenationTest {

    private final DefaultHyphenator ru = new DefaultHyphenator(HyphenPattern.ru);

    private String hyphenate(String text) {
        final StringBuilder out = new StringBuilder();
        HypenUtils.resetTokenizer();
        HypenUtils.tokenize(text, new HypenUtils.TokensListener() {
            @Override
            public void findText(String word) {
                if (word.length() <= 3) {
                    out.append(word);
                } else {
                    ru.hyphenate(word, out, "-");
                }
            }

            @Override
            public void findOther(char ch) {
                // The text's own hyphens are shown as '=' to tell them from the breaks
                out.append(ch == '-' ? '=' : ch);
            }
        });
        return out.toString();
    }

    @Test
    public void paragraphWithTheWideGap() {
        assertEquals("мра-мор-ная ста-туя об-на-жен-но-го юно-ши=ат-ле-та. Не-сколь-ким экс-пер-там чу-тье",
                hyphenate("мраморная статуя обнаженного юноши-атлета. Нескольким экспертам чутье"));
    }

    @Test
    public void capitalLetterBreaksAsLowerCase() {
        assertEquals(hyphenate("нескольким"), hyphenate("Нескольким").toLowerCase());
        assertEquals("НЕ-СКОЛЬ-КИМ", hyphenate("НЕСКОЛЬКИМ"));
    }

    @Test
    public void trailingNeBreaksToo() {
        assertEquals("впол-не", hyphenate("вполне"));
        assertEquals("не-уда-ча", hyphenate("неудача"));
    }
}
