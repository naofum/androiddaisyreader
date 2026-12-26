package org.androiddaisyreader.mykohoconvert;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okio.Buffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MyKohoClientDownloadTest {

    private MockWebServer server;
    private OkHttpClient httpClient;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        httpClient = new OkHttpClient();
    }

    @AfterEach
    void tearDown() throws Exception {
        httpClient.dispatcher().executorService().shutdown();
        server.shutdown();
    }

    @Test
    void downloadEpub_downloadsPaginatedArticlesImagesAndOptionalAudio(@TempDir Path tempDir)
            throws Exception {
        String base = server.url("/").toString().replaceAll("/$", "");

        String lgHtml = "<html><body><article class=\"content\">"
                + "<div class=\"jichitaiPosts-More\">"
                + "<a href=\"" + base + "/koho/013455/11111111\" class=\"btn-primary btn-arrow-white\">最新号</a>"
                + "</div></article></body></html>";
        String issuePage1 = issueHtml(base, "テスト広報 1月号", "2027年01月01日", "北海道森町",
                "1001", "1月号", base + "/koho/013455/11111111/page/2");
        String issuePage2 = issueHtml(base, "", "", "", "1002", "2月号", null);
        String article1 = articleHtml(base, "1001", "最初の記事", "2027-01-01",
                "<p>本文1<br>続き</p><img src=\"/img/pic.jpg\" alt=\"写真\"/>"
                        + "<script>alert(1)</script>",
                base + "/audio/a1.mp3");
        String article2 = articleHtml(base, "1002", "次の記事", "2027-01-01",
                "<p>音声なしの本文</p>", null);
        byte[] mp3Bytes = readResource("/sample.mp3");

        server.enqueue(new MockResponse().setBody(lgHtml));
        server.enqueue(new MockResponse().setBody(issuePage1));
        server.enqueue(new MockResponse().setBody(issuePage2));
        server.enqueue(new MockResponse().setBody(article1));
        server.enqueue(new MockResponse().setBody(new Buffer().write(new byte[]{
                (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xD9})));
        server.enqueue(new MockResponse().setBody(new Buffer().write(mp3Bytes)));
        server.enqueue(new MockResponse().setBody(article2));

        MyKohoClient client = new MyKohoClient(httpClient, 0, base);
        File epub = client.downloadEpub("013455", "269040", tempDir.toFile());
        client.close();

        assertTrue(epub.isFile());
        assertEquals(7, server.getRequestCount());
        try (ZipFile zip = new ZipFile(epub)) {
            assertNotNull(zip.getEntry("OEBPS/content.opf"));
            assertNotNull(zip.getEntry("OEBPS/nav.xhtml"));
            assertNotNull(zip.getEntry("OEBPS/chapter_0001.xhtml"));
            assertNotNull(zip.getEntry("OEBPS/chapter_0002.xhtml"));
            assertNotNull(zip.getEntry("OEBPS/images/article_0001_img_0001.jpg"));
            assertNotNull(zip.getEntry("OEBPS/audio/chapter_0001.mp3"));
            assertNotNull(zip.getEntry("OEBPS/smil/chapter_0001.smil"));
            assertNull(zip.getEntry("OEBPS/smil/chapter_0002.smil"));
            assertNull(zip.getEntry("OEBPS/audio/chapter_0002.mp3"));

            String opf = readEntry(zip, "OEBPS/content.opf");
            assertTrue(opf.contains("version=\"3.0\""));
            assertTrue(opf.contains("media-overlay=\"smil_0001\""));
            assertTrue(opf.contains("テスト広報 1月号"));
            assertTrue(opf.contains("北海道森町"));

            String chapter1 = readEntry(zip, "OEBPS/chapter_0001.xhtml");
            assertTrue(chapter1.contains("<h1 id=\"title_0001\">"));
            assertTrue(chapter1.contains("<span id=\"s001_0001\">2027-01-01</span>"));
            assertTrue(chapter1.contains("<span id=\"s001_0002\">本文1</span>"));
            assertTrue(chapter1.contains("<span id=\"s001_0003\">続き</span>"));
            assertTrue(chapter1.contains("最初の記事"));
            assertTrue(chapter1.contains("images/article_0001_img_0001.jpg"));
            assertTrue(chapter1.contains("本文1"));
            assertFalse(chapter1.contains("<script"));

            String smil = readEntry(zip, "OEBPS/smil/chapter_0001.smil");
            assertTrue(smil.contains("../chapter_0001.xhtml#title_0001"));
            assertTrue(smil.contains("../chapter_0001.xhtml#s001_0002"));
            assertTrue(smil.contains("../chapter_0001.xhtml#s001_0003"));
            assertTrue(smil.contains("../audio/chapter_0001.mp3"));
            assertTrue(smil.contains("clipBegin=\"0.000s\""));
            assertTrue(smil.contains("clipEnd=\""));
            assertEquals(4, countOccurrences(smil, "<par id=\"par_"));

            String chapter2 = readEntry(zip, "OEBPS/chapter_0002.xhtml");
            assertTrue(chapter2.contains("次の記事"));
            assertTrue(chapter2.contains("音声なしの本文"));
        }
        assertEquals(1, Files.list(tempDir.resolve("images")).count());
    }

    @Test
    void downloadEpub_failsWithoutRetryWhenReferencedImageIsNotFound(@TempDir Path tempDir)
            throws Exception {
        String base = server.url("/").toString().replaceAll("/$", "");
        String lgHtml = simpleLgHtml(base);
        String issuePage = issueHtml(base, "テスト広報", "2027年01月01日", "北海道森町",
                "1001", "記事", null);
        String article = articleHtml(base, "1001", "記事", "2027-01-01",
                "<p>本文</p><img src=\"/img/missing.jpg\" alt=\"写真\"/>", null);

        server.enqueue(new MockResponse().setBody(lgHtml));
        server.enqueue(new MockResponse().setBody(issuePage));
        server.enqueue(new MockResponse().setBody(article));
        server.enqueue(new MockResponse().setResponseCode(404));

        MyKohoClient client = new MyKohoClient(httpClient, 0, base);
        assertThrows(java.io.IOException.class,
                () -> client.downloadEpub("013455", "269040", tempDir.toFile()));
        client.close();

        assertEquals(4, server.getRequestCount());
        assertFalse(tempDir.resolve("images/article_0001_img_0001.jpg").toFile().exists());
    }

    @Test
    void fetchLatestIssue_fallsBackToPostNavChainWhenIssueListIsEmpty(@TempDir Path tempDir)
            throws Exception {
        String base = server.url("/").toString().replaceAll("/$", "");
        String lgHtml = "<html><body><article class=\"content\">"
                + "<ul class=\"kohoPost-Items\"><li class=\"kohoPost-Item\">"
                + "<a href=\"" + base + "/article/013455/11111111/1001\" class=\"kohoPost-Item_Link\">先頭</a>"
                + "</li></ul>"
                + "<div class=\"jichitaiPosts-More\">"
                + "<a href=\"" + base + "/koho/013455/11111111\" class=\"btn-primary btn-arrow-white\">最新号</a>"
                + "</div></article></body></html>";
        String emptyIssue = "<html><body><article class=\"content\">"
                + "<h1 class=\"kohoHeader-Title\">テスト広報</h1></article></body></html>";
        String article1 = "<html><body><article class=\"content\">"
                + "<div class=\"postBody\"><p>1</p></div>"
                + "<ul class=\"postNav-Items\"><li class=\"postNav-Item postNav-Next\">"
                + "<a href=\"" + base + "/article/013455/11111111/1002\" "
                + "class=\"postNav-PageLink\" rel=\"next\">次</a></li></ul>"
                + "</article></body></html>";
        String article2 = "<html><body><article class=\"content\">"
                + "<div class=\"postBody\"><p>2</p></div>"
                + "</article></body></html>";

        server.enqueue(new MockResponse().setBody(lgHtml));
        server.enqueue(new MockResponse().setBody(emptyIssue));
        server.enqueue(new MockResponse().setBody(article1));
        server.enqueue(new MockResponse().setBody(article2));

        MyKohoClient client = new MyKohoClient(httpClient, 0, base);
        MyKohoIssue issue = client.fetchLatestIssue("013455", "269040");
        client.close();

        assertEquals(2, issue.getArticleUrls().size());
        assertEquals(base + "/article/013455/11111111/1001", issue.getArticleUrls().get(0));
        assertEquals(base + "/article/013455/11111111/1002", issue.getArticleUrls().get(1));
        assertEquals(4, server.getRequestCount());
    }

    private static String simpleLgHtml(String base) {
        return "<html><body><article class=\"content\">"
                + "<div class=\"jichitaiPosts-More\">"
                + "<a href=\"" + base + "/koho/013455/11111111\" class=\"btn-primary btn-arrow-white\">最新号</a>"
                + "</div></article></body></html>";
    }

    private static String issueHtml(String base, String title, String date, String municipality,
                                    String firstArticleId, String firstArticleTitle, String nextPageUrl) {
        StringBuilder sb = new StringBuilder();
        sb.append("<html><body><article class=\"content\">");
        if (!title.isEmpty()) {
            sb.append("<h1 class=\"kohoHeader-Title\">").append(title).append("</h1>");
        }
        if (!date.isEmpty() || !municipality.isEmpty()) {
            sb.append("<dl class=\"kohoHeader-Info\">");
            if (!municipality.isEmpty()) {
                sb.append("<div class=\"kohoHeader-Info_Item\"><dt>自治体</dt><dd>")
                        .append("<a href=\"").append(base).append("/lg/013455/269040\">")
                        .append(municipality).append("</a></dd></div>");
            }
            if (!date.isEmpty()) {
                sb.append("<div class=\"kohoHeader-Info_Item\"><dt>発行日</dt><dd>")
                        .append(date).append("</dd></div>");
            }
            sb.append("</dl>");
        }
        sb.append("<ul class=\"kohoPost-Items\"><li class=\"kohoPost-Item\">")
                .append("<a href=\"").append(base).append("/article/013455/11111111/")
                .append(firstArticleId).append("\" class=\"kohoPost-Item_Link\">")
                .append(firstArticleTitle).append("</a></li></ul>");
        if (nextPageUrl != null) {
            sb.append("<div class=\"pagination\"><ul class=\"pagination-Items\">")
                    .append("<li><a href=\"").append(nextPageUrl).append("\">2</a></li>")
                    .append("</ul></div>");
        }
        sb.append("</article><aside class=\"relatedPosts\"><ul class=\"kohoPost-Items\">")
                .append("<li class=\"kohoPost-Item\"><a href=\"").append(base)
                .append("/article/013455/11111111/9999\" class=\"kohoPost-Item_Link\">関連</a></li>")
                .append("</ul></aside></body></html>");
        return sb.toString();
    }

    private static String articleHtml(String base, String articleId, String title, String date,
                                      String bodyHtml, String audioUrl) {
        StringBuilder sb = new StringBuilder();
        sb.append("<html><body><article class=\"content\">");
        sb.append("<header class=\"postHeader\"><h1 class=\"postTitle\">")
                .append("<span class=\"kohoPostCategory\">その他</span> ")
                .append(title).append("</h1>");
        sb.append("<time datetime=\"").append(date).append("\">").append(date).append("</time>");
        if (audioUrl != null) {
            sb.append("<div class=\"postHeader-Bottom\"><div id=\"readerBox\">")
                    .append("<audio id=\"audio_player\" src=\"").append(audioUrl).append("\"></audio>")
                    .append("</div></div>");
        }
        sb.append("</header><div class=\"postBody\">").append(bodyHtml).append("</div>");
        sb.append("<aside class=\"relatedPosts\"><p>関連記事</p></aside>");
        sb.append("</article></body></html>");
        return sb.toString();
    }

    private static byte[] readResource(String name) throws Exception {
        try (InputStream in = MyKohoClientDownloadTest.class.getResourceAsStream(name)) {
            assertNotNull(in);
            return in.readAllBytes();
        }
    }

    private static String readEntry(ZipFile zip, String name) throws Exception {
        ZipEntry entry = zip.getEntry(name);
        assertNotNull(entry);
        try (InputStream in = zip.getInputStream(entry)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}
