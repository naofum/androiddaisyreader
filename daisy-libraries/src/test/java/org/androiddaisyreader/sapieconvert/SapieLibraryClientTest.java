package org.androiddaisyreader.sapieconvert;

import okhttp3.MediaType;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.Source;
import okio.Timeout;
import org.androiddaisyreader.download.DownloadProgressListener;
import org.androiddaisyreader.sapieconvert.exception.SapieLibraryException;
import org.androiddaisyreader.sapieconvert.model.Book;
import org.androiddaisyreader.sapieconvert.model.SearchResult;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * SapieLibraryClientのユニットテスト。
 * 検索結果HTMLのパースロジックを検証する。
 */
class SapieLibraryClientTest {

    private final SapieLibraryClient client = new SapieLibraryClient("testuser", "testpass");

    // ========== 検索結果パースのテスト ==========

    @Test
    void testParseSearchResult_normalHtml() {
        String html = "<html><body>"
                + "<strong>該当件数：104件<br>1ページに50件まで表示します</strong>"
                + "<table class=\"FULL\"><tbody>"
                + row("4828134", "テスト図書1", "著者A", "音声デイジー", "3時間19分", "2016年", "府立図書館")
                + row("4685244", "テスト図書2", "著者B", "テキストデイジー", "8時間17分", "2012年", "三重県立図書館")
                + "</tbody></table>"
                + "<form method=\"post\" action=\"CN1MN1\">"
                + "  <input type=\"hidden\" name=\"S00221\" value=\"139348240\">"
                + "  <input type=\"hidden\" name=\"RTNTME\" value=\"121048300\">"
                + "</form>"
                + "</body></html>";

        SearchResult result = client.parseSearchResult(html, 1);

        assertEquals(104, result.getTotalCount());
        assertTrue(result.isHasNext());
        assertEquals("139348240", result.getSessionToken());

        List<Book> books = result.getBooks();
        assertEquals(2, books.size());

        assertEquals("4828134", books.get(0).getId());
        assertEquals("テスト図書1", books.get(0).getTitle());
        assertEquals("著者A", books.get(0).getAuthor());
        assertEquals("音声デイジー", books.get(0).getType());
        assertEquals("3時間19分", books.get(0).getTime());
        assertEquals("2016年", books.get(0).getPublisher());
        assertEquals("府立図書館", books.get(0).getLibrary());

        // ダウンロードフォームが抽出され、S00224 が bookId と一致すること
        java.util.Map<String, String> form = books.get(0).getDownloadForm();
        assertNotNull(form);
        assertEquals("J31DWN21", form.get("S00101"));
        assertEquals("4828134", form.get("S00224"));
        assertEquals("ASaTW4QRir2", form.get("S00102"));
        assertEquals("1", form.get("S00215"));
        // submit ボタンは除外されること
        assertFalse(form.containsValue("ダウン"));
    }

    @Test
    void testParseSearchResult_buttonSubmitForm() {
        String html = "<html><body>"
                + "<strong>該当件数：2件</strong>"
                + "<table class=\"FULL\"><tbody>"
                + row("1831603", "怪盗ジバコ（文春文庫　き１－８）", "北杜夫著", "音声デイジー",
                        "7時間50分", "2009年", "延岡ラ点図")
                + buttonRow("4237354", "怪盗ジバコの復活", "北杜夫　著", "音声デイジー",
                        "6時間52分", "1989年", "三島市立図")
                + "</tbody></table>"
                + "</body></html>";

        SearchResult result = client.parseSearchResult(html, 1);

        assertEquals(2, result.getBooks().size());

        Book first = result.getBooks().get(0);
        assertEquals("1831603", first.getId());
        assertEquals("1831603", first.getDownloadForm().get("S00224"));

        // <button type="submit"> の行でもフォームが抽出されること
        Book second = result.getBooks().get(1);
        assertEquals("4237354", second.getId());
        assertFalse(second.getDownloadForm().isEmpty(),
                "button[type=submit] のフォームも抽出されること");
        assertEquals("4237354", second.getDownloadForm().get("S00224"));
        assertEquals("5", second.getDownloadForm().get("S00215"));
    }

    @Test
    void testParseSearchResult_prefersFormS00224AsBookId() {
        String html = "<html><body>"
                + "<strong>該当件数：1件</strong>"
                + "<table class=\"FULL\"><tbody>"
                + "<tr>"
                + "<td class=\"RIGHT\">1</td>"
                + "<td><a href=\"CN1MN1?S00101=J00DTL14&amp;S00102=X&amp;S00103=Y"
                + "&amp;S00221=1&amp;S00222=1111111&amp;RTNTME=9\">タイトル</a></td>"
                + "<td>著者</td>"
                + "<td>図書<span class=\"BR2\">音声デイジー</span></td>"
                + "<td>1時間</td>"
                + "<td>2000年</td>"
                + "<td>図書館</td>"
                + "<td><form method=\"post\" action=\"https://cntdwn.sapie.or.jp/download/download.aspx\">"
                + "<input type=\"hidden\" name=\"S00101\" value=\"J31DWN21\">"
                + "<input type=\"hidden\" name=\"S00224\" value=\"2222222\">"
                + "<input type=\"submit\" value=\"ダウン\">"
                + "</form></td>"
                + "</tr>"
                + "</tbody></table>"
                + "</body></html>";

        SearchResult result = client.parseSearchResult(html, 1);

        assertEquals(1, result.getBooks().size());
        // 詳細リンクの S00222=1111111 ではなく、ダウンロードフォームの S00224=2222222 を採用すること
        assertEquals("2222222", result.getBooks().get(0).getId());
        assertEquals("2222222", result.getBooks().get(0).getDownloadForm().get("S00224"));
    }

    @Test
    void testParseSearchResult_setJ31WithBaseForm() {
        String html = "<html><body>"
                + "<strong>該当件数：2件</strong>"
                + "<form method=\"post\" action=\"CN1MN1\" name=\"FDOWN\">"
                + "<input type=\"hidden\" name=\"S00101\" value=\"J01LST31\">"
                + "<input type=\"hidden\" name=\"S00102\" value=\"gYbBYN07JcB\">"
                + "<input type=\"hidden\" name=\"S00103\" value=\"8MKqQSM$id\">"
                + "<input type=\"hidden\" name=\"RTNTME\" value=\"204915588\">"
                + "<input type=\"hidden\" name=\"S00212\" value=\"\">"
                + "<input type=\"hidden\" name=\"S00221\" value=\"143018647\">"
                + "<input type=\"hidden\" name=\"S00222\" value=\"\">"
                + "<input type=\"hidden\" name=\"S00230\" value=\"\">"
                + "</form>"
                + "<table class=\"FULL\"><tbody>"
                + "<tr><td class=\"RIGHT\">1</td>"
                + "<td><a href=\"CN1MN1?S00101=J00DTL14&amp;S00222=1946064\">これからの出来事</a></td>"
                + "<td>星新一</td><td>図書<span class=\"BR2\">音声デイジー</span></td>"
                + "<td>3時間17分</td><td>1985年</td><td>新潮社</td>"
                + "<td><input type=\"button\" value=\"ダウンロード\" "
                + "onclick=\"setJ31(1946064,22,1);\"></td></tr>"
                + "<tr><td class=\"RIGHT\">2</td>"
                + "<td><a href=\"CN1MN1?S00101=J00DTL14&amp;S00222=4389209\">作品B</a></td>"
                + "<td>著者B</td><td>図書<span class=\"BR2\">音声デイジー</span></td>"
                + "<td>3時間23分</td><td>2005年</td><td>出版社B</td>"
                + "<td><button type=\"button\" onclick=\"setJ31(4389209,22,5);\">国会からダウンロード</button></td>"
                + "</tr></tbody></table></body></html>";

        SearchResult result = client.parseSearchResult(html, 1);

        assertEquals(2, result.getBooks().size());

        Book first = result.getBooks().get(0);
        assertEquals("1946064", first.getId());
        java.util.Map<String, String> form1 = first.getDownloadForm();
        assertEquals("J01LST31", form1.get("S00101"));
        assertEquals("gYbBYN07JcB", form1.get("S00102"));
        assertEquals("8MKqQSM$id", form1.get("S00103"));
        assertEquals("204915588", form1.get("RTNTME"));
        assertEquals("143018647", form1.get("S00221"));
        assertEquals("1946064", form1.get("S00222"));
        assertEquals("1946064", form1.get("S00224"));
        assertEquals("22", form1.get("S00202"));
        assertEquals("1", form1.get("S00215"));
        assertTrue(form1.get("__action__").endsWith("/cgi-bin/CN1MN1"));

        Book second = result.getBooks().get(1);
        assertEquals("4389209", second.getId());
        assertEquals("4389209", second.getDownloadForm().get("S00224"));
        assertEquals("5", second.getDownloadForm().get("S00215"));
    }

    @Test
    void testExtractFormFromDoc_prefersDownloadActionWithoutSubmit() {
        String html = "<html><body>"
                + "<form method=\"post\" action=\"https://cntdwn.sapie.or.jp/download/download.aspx\" name=\"FDOWN\">"
                + "<input type=\"hidden\" name=\"S00101\" value=\"J00DTL34\">"
                + "<input type=\"hidden\" name=\"S00102\" value=\"token2\">"
                + "<input type=\"hidden\" name=\"S00103\" value=\"token3\">"
                + "<input type=\"hidden\" name=\"RTNTME\" value=\"999\">"
                + "<input type=\"hidden\" name=\"S00202\" value=\"22\">"
                + "<input type=\"hidden\" name=\"S00212\" value=\"\">"
                + "<input type=\"hidden\" name=\"S00215\" value=\"1\">"
                + "<input type=\"hidden\" name=\"S00222\" value=\"1743696\">"
                + "<input type=\"hidden\" name=\"S00224\" value=\"1743696\">"
                + "<input type=\"hidden\" name=\"S00263\" value=\"J01LST11\">"
                + "</form>"
                + "<form method=\"post\" action=\"CN1MN1\">"
                + "<input type=\"hidden\" name=\"S00101\" value=\"J01SC306\">"
                + "<input type=\"hidden\" name=\"S00102\" value=\"token2\">"
                + "<input type=\"hidden\" name=\"S00103\" value=\"token3\">"
                + "<input type=\"submit\" value=\"検索結果ダウンロード\">"
                + "</form></body></html>";

        Document doc = Jsoup.parse(html);
        Map<String, String> form = client.extractFormFromDoc(doc);

        assertEquals("https://cntdwn.sapie.or.jp/download/download.aspx",
                form.get(SapieLibraryClient.FORM_ACTION_KEY));
        assertEquals("1743696", form.get("S00224"));
        assertEquals("22", form.get("S00202"));
        assertEquals("1", form.get("S00215"));
        assertEquals("J01LST11", form.get("S00263"));
    }

    @Test
    void testBuildAuthenticatedDownloadForm_mergesFreshTokensWithSelection() {
        String pageHtml = "<html><body>"
                + "<form method=\"post\" action=\"https://cntdwn.sapie.or.jp/download/download.aspx\" name=\"FDOWN\">"
                + "<input type=\"hidden\" name=\"S00101\" value=\"J31DWN21\">"
                + "<input type=\"hidden\" name=\"S00102\" value=\"fresh2\">"
                + "<input type=\"hidden\" name=\"S00103\" value=\"fresh3\">"
                + "<input type=\"hidden\" name=\"RTNTME\" value=\"777\">"
                + "<input type=\"hidden\" name=\"S00202\" value=\"\">"
                + "<input type=\"hidden\" name=\"S00212\" value=\"\">"
                + "<input type=\"hidden\" name=\"S00215\" value=\"\">"
                + "<input type=\"hidden\" name=\"S00222\" value=\"\">"
                + "<input type=\"hidden\" name=\"S00224\" value=\"\">"
                + "<input type=\"hidden\" name=\"S00263\" value=\"J01LST11\">"
                + "</form></body></html>";
        Map<String, String> original = new LinkedHashMap<>();
        original.put("S00202", "33");
        original.put("S00215", "1");
        original.put("S00222", "4373262");
        original.put("S00224", "4373262");

        Map<String, String> merged = client.buildAuthenticatedDownloadForm(
                Jsoup.parse(pageHtml), original);

        assertNotNull(merged);
        assertEquals("https://cntdwn.sapie.or.jp/download/download.aspx",
                merged.get(SapieLibraryClient.FORM_ACTION_KEY));
        assertEquals("J31DWN21", merged.get("S00101"));
        assertEquals("fresh2", merged.get("S00102"));
        assertEquals("fresh3", merged.get("S00103"));
        assertEquals("777", merged.get("RTNTME"));
        assertEquals("33", merged.get("S00202"));
        assertEquals("1", merged.get("S00215"));
        assertEquals("4373262", merged.get("S00222"));
        assertEquals("4373262", merged.get("S00224"));
    }

    @Test
    void testBuildAuthenticatedDownloadForm_requiresDownloadAction() {
        String pageHtml = "<html><body>"
                + "<form method=\"post\" action=\"CN1MN1\" name=\"FDOWN\">"
                + "<input type=\"hidden\" name=\"S00101\" value=\"J01LST31\">"
                + "<input type=\"hidden\" name=\"S00102\" value=\"fresh2\">"
                + "<input type=\"hidden\" name=\"RTNTME\" value=\"777\">"
                + "<input type=\"hidden\" name=\"S00224\" value=\"\">"
                + "</form></body></html>";
        Map<String, String> original = new LinkedHashMap<>();
        original.put("S00224", "4373262");

        assertNull(client.buildAuthenticatedDownloadForm(Jsoup.parse(pageHtml), original));
    }

    @Test
    void testIsBookFileRejectsTextAndHtml() throws Exception {
        File text = Files.createTempFile("sapie-text", ".txt").toFile();
        File zip = Files.createTempFile("sapie-book", ".zip").toFile();
        try {
            Files.write(text.toPath(), "TNK1224 search result text".getBytes(StandardCharsets.UTF_8));
            Files.write(zip.toPath(), new byte[]{'P', 'K', 3, 4, 0, 0});
            assertFalse(SapieLibraryClient.isBookFile(text));
            assertTrue(SapieLibraryClient.isBookFile(zip));
            assertEquals("UNKNOWN", SapieLibraryClient.detectBookType(text));
            assertEquals("ZIP", SapieLibraryClient.detectBookType(zip));
        } finally {
            text.delete();
            zip.delete();
        }
    }

    @Test
    void testSafeUrlStripsQueryString() {
        assertEquals("https://library.sapie.or.jp/cgi-bin/CN1MN1",
                SapieLibraryClient.safeUrl(
                        "https://library.sapie.or.jp/cgi-bin/CN1MN1?S00102=secret&foo=bar"));
        assertEquals("content://media/external/downloads/123",
                SapieLibraryClient.safeUrl("content://media/external/downloads/123?token=secret"));
    }

    @Test
    void testMaskCookieNameHidesDynamicSapieAuthName() {
        assertEquals("sapie_auth.*",
                SapieLibraryClient.maskCookieName("sapie_auth.GX7!tjZ4LpS"));
        assertEquals("_member_session",
                SapieLibraryClient.maskCookieName("_member_session"));
    }

    @Test
    void testDescribeSelectedFieldsDoesNotExposeSessionTokens() {
        Map<String, String> form = new LinkedHashMap<>();
        form.put("S00101", "J31DWN21");
        form.put("S00202", "33");
        form.put("S00215", "1");
        form.put("S00222", "4373262");
        form.put("S00224", "4373262");
        form.put("S00102", "secret-token-2");
        form.put("S00103", "secret-token-3");
        form.put("S00221", "secret-session");
        form.put("RTNTME", "secret-rtnme");

        String summary = SapieLibraryClient.describeSelectedFields(form);

        assertTrue(summary.contains("S00224=4373262"));
        assertTrue(summary.contains("S00202=33"));
        assertFalse(summary.contains("secret"));
        assertFalse(summary.contains("RTNTME"));
    }

    @Test
    void testSaveDownloadedFile_reportsProgressAndWritesBytes(@TempDir Path tempDir) throws Exception {
        byte[] data = new byte[20000];
        for (int i = 0; i < data.length; i++) {
            data[i] = (byte) (i % 251);
        }
        client.resetDownloadCancellation();

        ResponseBody body = new ResponseBody() {
            @Override
            public MediaType contentType() {
                return MediaType.parse("application/zip");
            }

            @Override
            public long contentLength() {
                return data.length;
            }

            @Override
            public BufferedSource source() {
                return new Buffer().write(data);
            }
        };
        Response response = new Response.Builder()
                .request(new Request.Builder().url("https://example.test/download").build())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .header("Content-Disposition", "attachment; filename=\"book.zip\"")
                .body(body)
                .build();

        List<long[]> events = new ArrayList<>();
        DownloadProgressListener listener = (fileIndex, fileCount, downloadedBytes, totalBytes) ->
                events.add(new long[]{fileIndex, fileCount, downloadedBytes, totalBytes});
        File outDir = tempDir.resolve("output").toFile();

        File saved = client.saveDownloadedFile(body, "book1", response, outDir, listener);

        assertArrayEquals(data, Files.readAllBytes(saved.toPath()));
        assertEquals("book.zip", saved.getName());
        assertFalse(events.isEmpty());
        long[] last = events.get(events.size() - 1);
        assertEquals(1L, last[0]);
        assertEquals(1L, last[1]);
        assertEquals(data.length, last[2]);
        assertEquals(data.length, last[3]);
    }

    @Test
    void testSaveDownloadedFile_cancelledMidStreamDeletesPartialFile(@TempDir Path tempDir) throws Exception {
        Field inProgress = SapieLibraryClient.class.getDeclaredField("downloadInProgress");
        inProgress.setAccessible(true);
        inProgress.setBoolean(client, true);
        client.resetDownloadCancellation();

        byte[] data = new byte[32768];
        Source source = new Source() {
            private int offset;

            @Override
            public long read(Buffer sink, long byteCount) {
                if (offset >= data.length) {
                    return -1;
                }
                int chunk = Math.min(4096, data.length - offset);
                sink.write(data, offset, chunk);
                offset += chunk;
                // 読み込み途中でキャンセルされた状態を作る
                client.cancelDownload();
                return chunk;
            }

            @Override
            public Timeout timeout() {
                return Timeout.NONE;
            }

            @Override
            public void close() {
            }
        };
        ResponseBody body = new ResponseBody() {
            @Override
            public MediaType contentType() {
                return MediaType.parse("application/zip");
            }

            @Override
            public long contentLength() {
                return data.length;
            }

            @Override
            public BufferedSource source() {
                return okio.Okio.buffer(source);
            }
        };
        Response response = new Response.Builder()
                .request(new Request.Builder().url("https://example.test/download").build())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body)
                .build();
        File outDir = tempDir.resolve("cancel").toFile();

        assertThrows(SapieLibraryException.class,
                () -> client.saveDownloadedFile(body, "cancelbook", response, outDir, null));

        File expected = new File(outDir, "cancelbook.zip");
        assertFalse(expected.exists(), "キャンセル時に途中ファイルが残らないこと");
    }

    @Test
    void testParseSearchResult_lastPage_noNext() {
        String html = "<html><body>"
                + "<strong>該当件数：50件<br>1ページに50件まで表示します</strong>"
                + "<table class=\"FULL\"><tbody>"
                + row("1111111", "図書", "著者", "図書", "1時間", "2020年", "図書館")
                + "</tbody></table>"
                + "<input type=\"hidden\" name=\"S00221\" value=\"123\">"
                + "<input type=\"hidden\" name=\"RTNTME\" value=\"456\">"
                + "</body></html>";

        SearchResult result = client.parseSearchResult(html, 1);

        assertEquals(50, result.getTotalCount());
        assertFalse(result.isHasNext());
    }

    @Test
    void testParseSearchResult_noResults() {
        String html = "<html><body>"
                + "<strong>該当件数：0件</strong>"
                + "<table class=\"FULL\"><tbody></tbody></table>"
                + "</body></html>";

        SearchResult result = client.parseSearchResult(html, 1);

        assertEquals(0, result.getTotalCount());
        assertFalse(result.isHasNext());
        assertTrue(result.getBooks().isEmpty());
    }

    private String row(String bookId, String title, String author, String type,
                       String time, String publisher, String library) {
        return "<tr>"
                + "<td class=\"RIGHT\">1</td>"
                + "<td><a href=\"CN1MN1?S00101=J00DTL14&amp;S00102=ASaTW4QRir2&amp;S00103=7op3EJ!0MN"
                + "&amp;S00221=139348240&amp;S00222=" + bookId + "&amp;RTNTME=121048300\">"
                + title + "</a></td>"
                + "<td>" + author + "</td>"
                + "<td>図書<span class=\"BR2\">" + type + "</span></td>"
                + "<td>" + time + "</td>"
                + "<td>" + publisher + "</td>"
                + "<td>" + library + "</td>"
                + "<td><form method=\"post\" action=\"https://cntdwn.sapie.or.jp/download/download.aspx\">"
                + "<input type=\"hidden\" name=\"S00101\" value=\"J31DWN21\">"
                + "<input type=\"hidden\" name=\"S00102\" value=\"ASaTW4QRir2\">"
                + "<input type=\"hidden\" name=\"S00103\" value=\"7op3EJ!0MN\">"
                + "<input type=\"hidden\" name=\"RTNTME\" value=\"061249381\">"
                + "<input type=\"hidden\" name=\"S00202\" value=\"22\">"
                + "<input type=\"hidden\" name=\"S00215\" value=\"1\">"
                + "<input type=\"hidden\" name=\"S00224\" value=\"" + bookId + "\">"
                + "<input type=\"hidden\" name=\"S00263\" value=\"J01LST11\">"
                + "<input type=\"submit\" value=\"ダウン\">"
                + "</form></td>"
                + "</tr>";
    }

    /**
     * 送信ボタンが {@code <button type="submit">} の行（例:「国会からダウン」）を表すHTML。
     */
    private String buttonRow(String bookId, String title, String author, String type,
                             String time, String publisher, String library) {
        return "<tr>"
                + "<td class=\"RIGHT\">3</td>"
                + "<td><a href=\"CN1MN1?S00101=J00DTL14&amp;S00102=ASaTW4QRir2&amp;S00103=7op3EJ!0MN"
                + "&amp;S00221=139348240&amp;S00222=" + bookId + "&amp;RTNTME=121048300\">"
                + title + "</a></td>"
                + "<td>" + author + "</td>"
                + "<td>図書<span class=\"BR2\">" + type + "</span></td>"
                + "<td>" + time + "</td>"
                + "<td>" + publisher + "</td>"
                + "<td>" + library + "</td>"
                + "<td><form method=\"post\" action=\"https://cntdwn.sapie.or.jp/download/download.aspx\">"
                + "<input type=\"hidden\" name=\"S00101\" value=\"J31DWN21\">"
                + "<input type=\"hidden\" name=\"S00102\" value=\"ASaTW4QRir2\">"
                + "<input type=\"hidden\" name=\"S00103\" value=\"7op3EJ!0MN\">"
                + "<input type=\"hidden\" name=\"RTNTME\" value=\"061249381\">"
                + "<input type=\"hidden\" name=\"S00202\" value=\"22\">"
                + "<input type=\"hidden\" name=\"S00215\" value=\"5\">"
                + "<input type=\"hidden\" name=\"S00224\" value=\"" + bookId + "\">"
                + "<input type=\"hidden\" name=\"S00263\" value=\"J01LST11\">"
                + "<button type=\"submit\" class=\"DBTN\">国会からダウン</button>"
                + "</form></td>"
                + "</tr>";
    }
}
