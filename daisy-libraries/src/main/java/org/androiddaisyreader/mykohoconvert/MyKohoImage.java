package org.androiddaisyreader.mykohoconvert;

/**
 * マイ広報紙の記事本文に含まれる画像情報。
 */
public class MyKohoImage {

    private final String sourceUrl;
    private final String href;

    /**
     * @param sourceUrl 元画像の絶対URL
     * @param href      EPUB内の相対パス（例: images/article_0001_img_0001.jpg）
     */
    public MyKohoImage(String sourceUrl, String href) {
        this.sourceUrl = sourceUrl;
        this.href = href;
    }

    public String getSourceUrl() {
        return sourceUrl;
    }

    public String getHref() {
        return href;
    }
}
