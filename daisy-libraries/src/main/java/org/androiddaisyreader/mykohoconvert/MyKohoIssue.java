package org.androiddaisyreader.mykohoconvert;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * マイ広報紙の最新号（広報紙）情報。
 */
public class MyKohoIssue {

    private final String lgCode;
    private final String myKohoCode;
    private final String kohoCode;
    private final String issueUrl;
    private final String title;
    private final String publishedDate;
    private final String municipalityName;
    private final List<String> articleUrls;

    public MyKohoIssue(String lgCode, String myKohoCode, String kohoCode, String issueUrl,
                       String title, String publishedDate, String municipalityName,
                       List<String> articleUrls) {
        this.lgCode = lgCode;
        this.myKohoCode = myKohoCode;
        this.kohoCode = kohoCode;
        this.issueUrl = issueUrl;
        this.title = title;
        this.publishedDate = publishedDate;
        this.municipalityName = municipalityName;
        this.articleUrls = articleUrls != null
                ? Collections.unmodifiableList(new ArrayList<>(articleUrls))
                : Collections.emptyList();
    }

    public String getLgCode() {
        return lgCode;
    }

    public String getMyKohoCode() {
        return myKohoCode;
    }

    public String getKohoCode() {
        return kohoCode;
    }

    public String getIssueUrl() {
        return issueUrl;
    }

    public String getTitle() {
        return title;
    }

    public String getPublishedDate() {
        return publishedDate;
    }

    public String getMunicipalityName() {
        return municipalityName;
    }

    public List<String> getArticleUrls() {
        return articleUrls;
    }
}
