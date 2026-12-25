package org.androiddaisyreader.base;

import org.junit.Test;

import io.github.naofum.kyukana.KanaStyle;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * KyukanaTtsHelperのユニットテスト。
 */
public class KyukanaTtsHelperTest {

    private static final String OLD_SENTENCE =
            "私はさう思ひますが、彼は違ふと言つてゐました。";
    private static final String MODERN_SENTENCE =
            "私はそう思いますが、彼は違うと言っていました。";

    private static String repeat(String text, int count) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < count; i++) {
            sb.append(text);
        }
        return sb.toString();
    }

    @Test
    public void prepareFromSample_detectsKyukanaAndConvertsTtsText() {
        KyukanaTtsHelper helper = new KyukanaTtsHelper(true);

        helper.prepareFromSample(repeat(OLD_SENTENCE, 5));

        assertTrue(helper.isPrepared());
        assertEquals(KanaStyle.KYUKANA, helper.getStyle());
        assertTrue(helper.isKyukana());
        assertEquals(MODERN_SENTENCE, helper.convertForTts(OLD_SENTENCE));
    }

    @Test
    public void prepareFromSample_detectsGendaiAndKeepsText() {
        KyukanaTtsHelper helper = new KyukanaTtsHelper(true);

        helper.prepareFromSample(repeat(MODERN_SENTENCE, 5));

        assertTrue(helper.isPrepared());
        assertEquals(KanaStyle.GENDAI, helper.getStyle());
        assertFalse(helper.isKyukana());
        assertEquals(MODERN_SENTENCE, helper.convertForTts(MODERN_SENTENCE));
    }

    @Test
    public void prepareFromSample_shortSampleIsNotJudged() {
        KyukanaTtsHelper helper = new KyukanaTtsHelper(true);

        helper.prepareFromSample(OLD_SENTENCE);

        assertFalse(helper.isPrepared());
        assertNull(helper.getStyle());
        assertEquals(OLD_SENTENCE, helper.convertForTts(OLD_SENTENCE));
    }

    @Test
    public void disabledHelperDoesNotConvert() {
        KyukanaTtsHelper helper = new KyukanaTtsHelper(false);

        helper.prepareFromSample(repeat(OLD_SENTENCE, 5));

        assertFalse(helper.isPrepared());
        assertFalse(helper.isKyukana());
        assertEquals(OLD_SENTENCE, helper.convertForTts(OLD_SENTENCE));
    }
}
