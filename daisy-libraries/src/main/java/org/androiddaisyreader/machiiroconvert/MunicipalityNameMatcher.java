package org.androiddaisyreader.machiiroconvert;

import org.androiddaisyreader.machiiroconvert.model.Municipality;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * マチイロには地方公共団体コードがないため、都道府県名と自治体名を正規化して突合する。
 */
public final class MunicipalityNameMatcher {

    private MunicipalityNameMatcher() {
    }

    /**
     * 比較用にUnicode正規化（NFKC）し、空白を除去する。
     */
    public static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC);
        return normalized.replaceAll("\\s+", "").trim();
    }

    /**
     * マイ広報紙の（都道府県、自治体名）から突合キーを作る。
     */
    public static String myKohoKey(String prefecture, String municipality) {
        String pref = normalize(prefecture);
        String name = normalize(municipality);
        if (pref.isEmpty()) {
            return name;
        }
        if (name.isEmpty() || name.equals(pref)) {
            return pref;
        }
        return pref + name;
    }

    /**
     * マチイロの自治体情報から突合キーを追加する。
     *
     * <p>マチイロの data-full-name は通常「都道府県＋自治体名」だが、
     * 「ひたちなか市」「東茨城郡茨城町」のように都道府県名が付かない場合や、
     * 郡名が付く場合もあるため、表記揺れを吸収したキーも追加する。</p>
     */
    public static void addMachiiroKeys(Set<String> keys, String prefecture, String fullName,
                                       String fallbackName) {
        if (keys == null) {
            return;
        }
        String pref = normalize(prefecture);
        String full = normalize(fullName);
        String fallback = normalize(fallbackName);
        if (full.isEmpty()) {
            full = fallback;
        }
        if (full.isEmpty()) {
            return;
        }
        if (pref.isEmpty()) {
            keys.add(full);
            return;
        }
        if (full.equals(pref)) {
            keys.add(pref);
            return;
        }

        String suffix = full.startsWith(pref) ? full.substring(pref.length()) : full;
        if (suffix.isEmpty()) {
            keys.add(pref);
            return;
        }
        keys.add(pref + suffix);

        // 「東茨城郡茨城町」のような郡付き表記は郡を除いたキーも許容する
        int gunIndex = suffix.indexOf('郡');
        if (gunIndex >= 0 && gunIndex < suffix.length() - 1) {
            String withoutGun = suffix.substring(gunIndex + 1);
            if (!withoutGun.isEmpty()) {
                keys.add(pref + withoutGun);
            }
        }

        // アンカーテキストしかない場合の表記揺れにも備える
        if (!fallback.isEmpty() && !fallback.equals(suffix)) {
            String fallbackSuffix = fallback.startsWith(pref)
                    ? fallback.substring(pref.length()) : fallback;
            if (!fallbackSuffix.isEmpty()) {
                keys.add(pref + fallbackSuffix);
            }
        }
    }

    /**
     * マチイロの自治体一覧から突合キー集合を作る。
     */
    public static Set<String> buildMachiiroKeys(List<Municipality> municipalities) {
        Set<String> keys = new HashSet<>();
        if (municipalities == null) {
            return keys;
        }
        for (Municipality municipality : municipalities) {
            if (municipality == null) {
                continue;
            }
            addMachiiroKeys(keys, municipality.getPrefecture(), municipality.getFullName(),
                    municipality.getName());
        }
        return keys;
    }

    /**
     * マイ広報紙の自治体がマチイロ一覧に含まれるかを判定する。
     */
    public static boolean isInMachiiro(String prefecture, String municipality,
                                       Set<String> machiiroKeys) {
        if (machiiroKeys == null || machiiroKeys.isEmpty()) {
            return false;
        }
        return machiiroKeys.contains(myKohoKey(prefecture, municipality));
    }

    /**
     * マチイロと突合するための完全名（都道府県＋自治体名）を作る。
     * 既に都道府県名を含むXML由来の名称はそのまま返す。
     */
    public static String toDisplayName(String prefecture, String municipality) {
        String pref = prefecture != null ? prefecture.trim() : "";
        String name = municipality != null ? municipality.trim() : "";
        if (name.isEmpty()) {
            return pref;
        }
        if (pref.isEmpty() || name.equals(pref) || name.startsWith(pref)) {
            return name;
        }
        return pref + name;
    }

    /**
     * 都道府県名を含む完全名がマチイロのキー集合に含まれるかを判定する。
     */
    public static boolean isFullNameInMachiiro(String fullName, Set<String> machiiroKeys) {
        if (machiiroKeys == null || machiiroKeys.isEmpty()) {
            return false;
        }
        String key = normalize(fullName);
        if (key.isEmpty()) {
            return false;
        }
        if (machiiroKeys.contains(key)) {
            return true;
        }
        // 「北海道森町」等から都道府県を切り出す代わりに、完全名で一致するキーを探す
        for (String machiiroKey : machiiroKeys) {
            if (machiiroKey.equals(key)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 内部URI（mykoho://{lgCode}/{myKohoCode}）を作る。
     */
    public static String toMyKohoUri(String lgCode, String myKohoCode) {
        String lg = normalize(lgCode);
        String koho = normalize(myKohoCode);
        if (lg.isEmpty() || koho.isEmpty()) {
            return "";
        }
        return String.format(Locale.ROOT, "mykoho://%s/%s", lg, koho);
    }
}
