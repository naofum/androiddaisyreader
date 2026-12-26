package org.androiddaisyreader.mykohoconvert;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * マイ広報紙の1記事分の解析結果。
 */
public class MyKohoArticle {

    private final String url;
    private final String articleId;
    private final String title;
    private final String publishedDate;
    private final String bodyHtml;
    private final String audioUrl;
    private final List<MyKohoImage> images;

    public MyKohoArticle(String url, String articleId, String title, String publishedDate,
                         String bodyHtml, String audioUrl, List<MyKohoImage> images) {
        this.url = url;
        this.articleId = articleId;
        this.title = title;
        this.publishedDate = publishedDate;
        this.bodyHtml = bodyHtml;
        this.audioUrl = audioUrl;
        this.images = images != null
                ? Collections.unmodifiableList(new ArrayList<>(images))
                : Collections.emptyList();
    }

    public String getUrl() {
        return url;
    }

    public String getArticleId() {
        return articleId;
    }

    public String getTitle() {
        return title;
    }

    public String getPublishedDate() {
        return publishedDate;
    }

    public String getBodyHtml() {
        return bodyHtml;
    }

    public String getAudioUrl() {
        return audioUrl;
    }

    public List<MyKohoImage> getImages() {
        return images;
    }
}
