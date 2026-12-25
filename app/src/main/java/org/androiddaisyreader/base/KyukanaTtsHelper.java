package org.androiddaisyreader.base;

import android.util.Log;

import java.util.ArrayList;
import java.util.List;

import io.github.naofum.kyukana.KanaStyle;
import io.github.naofum.kyukana.KanaStyleDetector;
import io.github.naofum.kyukana.KyuKanaConverter;

/**
 * 旧かなづかい（歴史的仮名遣い）の書籍を、TTS読み上げ用に現代かなづかいへ変換する。
 *
 * <p>判定は書籍の先頭から最大2000文字のサンプルで行い、結果はこのインスタンス
 * （＝読書セッション）の間キャッシュする。変換対象はTTSへ渡す文だけで、
 * 画面表示・ハイライト・しおり用の原文は変更しない。</p>
 */
public class KyukanaTtsHelper {

    private static final String TAG = "KyukanaTts";

    /** 判定に使うサンプルの最大文字数。 */
    public static final int SAMPLE_LENGTH = 2000;
    /** これ未満のサンプルでは判定しない。 */
    public static final int MIN_SAMPLE_LENGTH = 100;

    private final boolean enabled;
    private final KyuKanaConverter converter;
    private KanaStyle style;
    private boolean prepared;

    /**
     * @param enabled 設定で変換が有効か
     */
    public KyukanaTtsHelper(boolean enabled) {
        this.enabled = enabled;
        this.converter = enabled ? KyuKanaConverter.getDefault() : null;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public boolean isPrepared() {
        return prepared;
    }

    public KanaStyle getStyle() {
        return style;
    }

    public boolean isKyukana() {
        return enabled && prepared && style == KanaStyle.KYUKANA;
    }

    /**
     * サンプルから旧かなづかいかを判定する。
     * 100文字未満の場合は判定せず、未判定のまま返す。
     *
     * @param sample 書籍先頭の本文サンプル
     */
    public void prepareFromSample(CharSequence sample) {
        if (!enabled || prepared || sample == null
                || sample.length() < MIN_SAMPLE_LENGTH) {
            return;
        }
        String limited = sample.length() > SAMPLE_LENGTH
                ? sample.subSequence(0, SAMPLE_LENGTH).toString()
                : sample.toString();
        try {
            style = KanaStyleDetector.detect(limited);
        } catch (RuntimeException e) {
            Log.w(TAG, "kana style detection failed", e);
            style = KanaStyle.UNKNOWN;
        }
        prepared = true;
        Log.i(TAG, "kana style=" + style);
    }

    /**
     * TTSへ渡す文を変換する。旧かなづかいと判定されていなければ原文を返す。
     */
    public String convertForTts(String text) {
        if (!isKyukana() || text == null || text.isEmpty()) {
            return text;
        }
        try {
            return converter.convert(text);
        } catch (RuntimeException e) {
            Log.w(TAG, "kyukana conversion failed; using source text", e);
            return text;
        }
    }

    /**
     * 文のリストをまとめてTTS用に変換する。変換対象外なら同じ内容のリストを返す。
     */
    public List<String> convertAllForTts(List<String> texts) {
        if (texts == null) {
            return new ArrayList<>();
        }
        if (!isKyukana()) {
            return texts;
        }
        List<String> converted = new ArrayList<>(texts.size());
        for (String text : texts) {
            converted.add(convertForTts(text));
        }
        return converted;
    }
}
