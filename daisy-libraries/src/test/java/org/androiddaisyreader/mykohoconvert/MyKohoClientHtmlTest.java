package org.androiddaisyreader.mykohoconvert;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MyKohoClientHtmlTest {

    @TempDir
    Path tempDir;

    @Test
    void parseMunicipalities_extractsOnlyMunicipalitySectionsAndValidLinks() {
        String html = "<html><body>"
                + "<section class=\"areaSection\" id=\"hokkaido\">"
                + "<details class=\"areaBox-Item\"><summary class=\"areaBox-Item_Title\">北海道</summary>"
                + "<ul class=\"areaList\">"
                + "<li><a href=\"https://mykoho.jp/lg/013455/269040\" class=\"areaList-Item_Link\">森町</a></li>"
                + "<li><a href=\"/lg/011002/153028\" class=\"areaList-Item_Link\">札幌市</a></li>"
                + "<li><a href=\"https://mykoho.jp/lg/013455/269040\" class=\"areaList-Item_Link\">森町（重複）</a></li>"
                + "<li><a href=\"https://mykoho.jp/lg/12345/1\" class=\"areaList-Item_Link\">不正コード</a></li>"
                + "</ul></details></section>"
                + "<section class=\"areaSection\" id=\"others\">"
                + "<details class=\"areaBox-Item\"><summary class=\"areaBox-Item_Title\">総務省</summary>"
                + "<a href=\"https://mykoho.jp/lg/000001/53010\" class=\"areaList-Item_Link\">総務省</a>"
                + "</details></section>"
                + "</body></html>";
        MyKohoClient client = new MyKohoClient(new okhttp3.OkHttpClient(), 0);
        List<MyKohoInfo> result = client.parseMunicipalities(html);
        assertEquals(2, result.size());
        assertEquals("北海道", result.get(0).getPrefecture());
        assertEquals("森町", result.get(0).getMunicipality());
        assertEquals("013455", result.get(0).getLgCode());
        assertEquals("269040", result.get(0).getMyKohoCode());
        assertEquals("https://mykoho.jp/lg/011002/153028", result.get(1).getLgUrl());
    }

    @Test
    void parseArticle_extractsBodyImagesAudioAndStripsScripts() throws Exception {
        String base = "https://mykoho.jp";
        String html = "<html><body><article class=\"content\">"
                + "<header class=\"postHeader\"><h1 class=\"postTitle\">"
                + "<span class=\"kohoPostCategory\">その他</span> テスト記事</h1>"
                + "<time datetime=\"2027-01-01\">2027年1月1日</time>"
                + "<div class=\"postHeader-Bottom\"><div id=\"readerBox\">"
                + "<audio id=\"audio_player\" src=\"" + base + "/audio/a.mp3\"></audio>"
                + "</div></div></header>"
                + "<div class=\"postBody\">"
                + "<p>本文<br>続き</p>"
                + "<img src=\"/wp-content/uploads/pic.jpg\" "
                + "alt=\"写真\" srcset=\"x.jpg 1x\" />"
                + "<img src=\"/wp-content/uploads/pic.jpg\" alt=\"同じ写真\" />"
                + "<img src=\"data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==\" "
                + "data-src=\"/wp-content/uploads/lazy.png\" alt=\"遅延画像\" />"
                + "<script>alert(1)</script>"
                + "<a href=\"/link\">リンク</a>"
                + "</div>"
                + "<aside class=\"relatedPosts\"><p>関連記事</p></aside>"
                + "</article></body></html>";
        MyKohoClient client = new MyKohoClient(new okhttp3.OkHttpClient(), 0);
        MyKohoArticle article = client.parseArticle(
                html, base + "/article/013455/11111111/1001", 3);

        assertEquals("テスト記事", article.getTitle());
        assertEquals("2027-01-01", article.getPublishedDate());
        assertEquals("1001", article.getArticleId());
        assertEquals(base + "/audio/a.mp3", article.getAudioUrl());
        assertEquals(2, article.getImages().size());
        MyKohoImage image = article.getImages().get(0);
        assertEquals(base + "/wp-content/uploads/pic.jpg", image.getSourceUrl());
        assertEquals("images/article_0003_img_0001.jpg", image.getHref());
        assertEquals(base + "/wp-content/uploads/lazy.png", article.getImages().get(1).getSourceUrl());
        assertEquals("images/article_0003_img_0002.png", article.getImages().get(1).getHref());
        assertTrue(article.getBodyHtml().contains("images/article_0003_img_0001.jpg"));
        assertTrue(article.getBodyHtml().contains("images/article_0003_img_0002.png"));
        assertTrue(article.getBodyHtml().contains("alt=\"写真\""));
        assertTrue(article.getBodyHtml().contains("href=\"https://mykoho.jp/link\""));
        assertFalse(article.getBodyHtml().contains("<script"));
        assertFalse(article.getBodyHtml().contains("関連記事"));
    }

    @Test
    void parseArticle_rejectsEmptyBody() {
        String html = "<html><body><article class=\"content\">"
                + "<h1 class=\"postTitle\">空記事</h1>"
                + "<div class=\"postBody\"></div>"
                + "</article></body></html>";
        MyKohoClient client = new MyKohoClient(new okhttp3.OkHttpClient(), 0);
        IOException ex = assertThrows(IOException.class,
                () -> client.parseArticle(html, "https://mykoho.jp/article/013455/11111111/1", 1));
        assertTrue(ex.getMessage().contains("記事本文"));
    }
}
