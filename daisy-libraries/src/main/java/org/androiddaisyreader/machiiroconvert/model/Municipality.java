package org.androiddaisyreader.machiiroconvert.model;

/**
 * マチイロに掲載されている自治体を表すデータクラス。
 * 自治体一覧ページの &lt;a href&gt; から抽出した情報を保持する。
 */
public class Municipality {

    private final String id;
    private final String name;
    private final String url;
    private final String prefecture;
    private final String fullName;

    /**
     * @param id   自治体ID（/lp/{自治体ID} の ID 部分）
     * @param name 自治体名（アンカーテキスト）
     * @param url  自治体のランディングページURL（https://machiiro.town/lp/{自治体ID}）
     */
    public Municipality(String id, String name, String url) {
        this(id, name, url, "", "");
    }

    /**
     * @param id         自治体ID
     * @param name       表示名（アンカーテキスト）
     * @param url        ランディングページURL
     * @param prefecture 都道府県名（不明な場合は空文字）
     * @param fullName   一覧ページの data-full-name（不明な場合は name）
     */
    public Municipality(String id, String name, String url, String prefecture, String fullName) {
        this.id = id;
        this.name = name;
        this.url = url;
        this.prefecture = prefecture != null ? prefecture : "";
        this.fullName = fullName != null ? fullName : "";
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getUrl() {
        return url;
    }

    public String getPrefecture() {
        return prefecture;
    }

    public String getFullName() {
        return fullName;
    }

    @Override
    public String toString() {
        return "Municipality{id='" + id + "', name='" + name + "'}";
    }
}
