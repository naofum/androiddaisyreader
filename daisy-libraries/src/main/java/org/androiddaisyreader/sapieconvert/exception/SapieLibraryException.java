package org.androiddaisyreader.sapieconvert.exception;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * サピエ図書館アクセス時に発生する例外。
 * ログイン失敗、ネットワークエラー、図書が見つからない場合などにスローされる。
 */
public class SapieLibraryException extends Exception {

    /** 機微情報を含まない診断用キー・バリュー。エラースナップショットへ引き継ぐ。 */
    private final Map<String, String> diagnostics = new LinkedHashMap<>();

    public SapieLibraryException(String message) {
        super(message);
    }

    public SapieLibraryException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * 診断情報を追加する（トークン・Cookie値・パスワード等は入れないこと）。
     */
    public SapieLibraryException withDiagnostic(String key, String value) {
        if (key != null && value != null) {
            diagnostics.put(key, value);
        }
        return this;
    }

    /**
     * 追加された診断情報のコピーを返す。
     */
    public Map<String, String> getDiagnostics() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(diagnostics));
    }
}
