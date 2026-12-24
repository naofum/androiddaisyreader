package org.androiddaisyreader.chattyconvert;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.androiddaisyreader.chattyconvert.exception.ChattyLibraryException;
import org.androiddaisyreader.chattyconvert.model.Book;
import org.androiddaisyreader.chattyconvert.model.BookDetail;
import org.androiddaisyreader.chattyconvert.model.MyBoxBook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.Charset;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * ChattyLibraryClientのユニットテスト。
 * MockWebServerを使用してHTTP通信をモックする。
 */
class ChattyLibraryClientTest {

    private MockWebServer server;
    private ChattyLibraryClient client;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockWebServer();
        server.start();

        client = new ChattyLibraryClient("testuser", "testpass");

        // リフレクションでBASE_URLを差し替え
        Field baseUrlField = ChattyLibraryClient.class.getDeclaredField("BASE_URL");
        // static finalの場合はリフレクションでは変更できないため、テスト用にURLを組み立てる
        // 代わりにテスト内でサーバーURLを使ってパスを構成する
    }

    @AfterEach
    void tearDown() throws IOException {
        client.close();
        server.shutdown();
    }

    // ========== CSVパースのテスト ==========

    @Test
    void testParseCsv_normalData() throws ChattyLibraryException {
        String csv = "図書ID,図書名,著者名,レイアウト,登録日時\n"
                + "123,テスト図書,テスト著者,DAISY,2024-01-01\n"
                + "456,\"半角 スペース入り\",著者2,PDF,2024-02-01\n";

        List<Book> books = client.parseCsv(csv);

        assertEquals(2, books.size());

        assertEquals(123, books.get(0).getId());
        assertEquals("テスト図書", books.get(0).getTitle());
        assertEquals("テスト著者", books.get(0).getAuthor());
        assertEquals("DAISY", books.get(0).getLayout());
        assertEquals("2024-01-01", books.get(0).getRegisteredDate());

        assertEquals(456, books.get(1).getId());
        assertEquals("半角 スペース入り", books.get(1).getTitle());
        assertEquals("著者2", books.get(1).getAuthor());
    }

    @Test
    void testParseCsv_emptyContent() throws ChattyLibraryException {
        String csv = "";
        List<Book> books = client.parseCsv(csv);
        assertTrue(books.isEmpty());
    }

    @Test
    void testParseCsv_headerOnly() throws ChattyLibraryException {
        String csv = "図書ID,図書名,著者名,レイアウト,登録日時\n";
        List<Book> books = client.parseCsv(csv);
        assertTrue(books.isEmpty());
    }

    @Test
    void testParseCsv_quotedFieldWithComma() throws ChattyLibraryException {
        String csv = "図書ID,図書名,著者名,レイアウト,登録日時\n"
                + "789,\"タイトル,カンマ入り\",著者名,DAISY,2024-03-01\n";

        List<Book> books = client.parseCsv(csv);

        assertEquals(1, books.size());
        assertEquals("タイトル,カンマ入り", books.get(0).getTitle());
    }

    @Test
    void testParseCsv_escapedQuote() throws ChattyLibraryException {
        String csv = "図書ID,図書名,著者名,レイアウト,登録日時\n"
                + "101,\"タイトル\"\"引用\"\"\",著者,DAISY,2024-04-01\n";

        List<Book> books = client.parseCsv(csv);

        assertEquals(1, books.size());
        assertEquals("タイトル\"引用\"", books.get(0).getTitle());
    }

    // ========== 図書詳細パースのテスト ==========

    @Test
    void testParseBookDetail_normalHtml() {
        String html = "<html><body>"
                + "<ul class=\"bookInfoList\">"
                + "  <li class=\"bookInfoListItem bookAuther\">"
                + "    <p class=\"heading\">著者名</p>"
                + "    <p class=\"contents\">山田太郎</p>"
                + "  </li>"
                + "  <li class=\"bookInfoListItem bookPublisher\">"
                + "    <p class=\"heading\">出版社名</p>"
                + "    <p class=\"contents\">テスト出版</p>"
                + "  </li>"
                + "  <li class=\"bookInfoListItem bookDescription\">"
                + "    <p class=\"heading\">説明文</p>"
                + "    <p class=\"contents\">テスト説明文</p>"
                + "  </li>"
                + "  <li class=\"bookInfoListItem bookPage\">"
                + "    <p class=\"heading\">ページ数</p>"
                + "    <p class=\"contents\">100</p>"
                + "  </li>"
                + "  <li class=\"bookInfoListItem bookCopyrigh\">"
                + "    <p class=\"heading\">著作権</p>"
                + "    <p class=\"contents\">CC BY</p>"
                + "  </li>"
                + "  <li class=\"bookInfoListItem bookISBN\">"
                + "    <p class=\"heading\">ISBN</p>"
                + "    <p class=\"contents\">978-4-123456-78-9</p>"
                + "  </li>"
                + "  <li class=\"bookInfoListItem bookIssueDate\">"
                + "    <p class=\"heading\">図書発行日</p>"
                + "    <p class=\"contents\">2024-01-15</p>"
                + "  </li>"
                + "  <li class=\"bookInfoListItem\">"
                + "    <p class=\"heading\">製作者名</p>"
                + "    <p class=\"contents\">製作者A</p>"
                + "  </li>"
                + "</ul>"
                + "<form action=\"https://chattylib.com/library/books/123/read\" method=\"POST\">"
                + "  <input type=\"hidden\" name=\"_method\" value=\"POST\">"
                + "  <input type=\"hidden\" name=\"_token\" value=\"test-csrf-token\">"
                + "  <button type=\"submit\" class=\"ChattyBoxBtn\">MY本箱に<br>入れる</button>"
                + "</form>"
                + "</body></html>";

        BookDetail detail = client.parseBookDetail(123, html);

        assertEquals(123, detail.getBookId());
        assertEquals("山田太郎", detail.getAuthor());
        assertEquals("テスト出版", detail.getPublisher());
        assertEquals("テスト説明文", detail.getDescription());
        assertEquals("100", detail.getPages());
        assertEquals("CC BY", detail.getCopyright());
        assertEquals("978-4-123456-78-9", detail.getIsbn());
        assertEquals("2024-01-15", detail.getIssueDate());
        assertEquals("製作者A", detail.getProducer());
        assertFalse(detail.isInMyBox());
        assertEquals("test-csrf-token", detail.getToken());
    }

    @Test
    void testParseBookDetail_alreadyInMyBox() {
        String html = "<html><body>"
                + "<ul class=\"bookInfoList\">"
                + "  <li class=\"bookInfoListItem bookAuther\">"
                + "    <p class=\"heading\">著者名</p>"
                + "    <p class=\"contents\">著者X</p>"
                + "  </li>"
                + "</ul>"
                + "<div class=\"\">"
                + "  <button type=\"submit\" class=\"ChattyBoxBtn\" disabled>MY本箱に<br>登録済み</button>"
                + "</div>"
                + "</body></html>";

        BookDetail detail = client.parseBookDetail(456, html);

        assertEquals(456, detail.getBookId());
        assertEquals("著者X", detail.getAuthor());
        assertTrue(detail.isInMyBox());
        assertNull(detail.getToken());
    }

    // ========== MY本箱エントリ検索のテスト ==========

    @Test
    void testFindMyBoxEntry_found() {
        String html = "<html><body>"
                + "<section class=\"mainArea\" id=\"mainArea\">"
                + "<div class=\"eachBook\">"
                + "  <div class=\"bookImg\">"
                + "    <img src=\"/library/storage/cover/123/cover.png\" id=\"top_image_24529\">"
                + "  </div>"
                + "  <button class=\"app_img\" data-book-id=\"24529\" "
                + "    data-book-read-url=\"https://chattylib.com/chattybox/books/read/24529\">"
                + "  </button>"
                + "  <form action=\"https://chattylib.com/chattybox/books/delete/24529\" method=\"POST\">"
                + "    <input type=\"hidden\" name=\"_token\" value=\"delete-token-abc\">"
                + "  </form>"
                + "</div>"
                + "</section>"
                + "</body></html>";

        ChattyLibraryClient.MyBoxEntry entry = client.findMyBoxEntry(html, 123);

        assertNotNull(entry);
        assertEquals(24529, entry.myBoxBookId);
        assertEquals("https://chattylib.com/chattybox/books/read/24529", entry.readUrl);
        assertEquals("delete-token-abc", entry.deleteToken);
    }

    @Test
    void testFindMyBoxEntry_notFound() {
        String html = "<html><body>"
                + "<section class=\"mainArea\" id=\"mainArea\">"
                + "<div class=\"eachBook\">"
                + "  <div class=\"bookImg\">"
                + "    <img src=\"/library/storage/cover/999/cover.png\" id=\"top_image_11111\">"
                + "  </div>"
                + "  <button class=\"app_img\" data-book-id=\"11111\" "
                + "    data-book-read-url=\"https://chattylib.com/chattybox/books/read/11111\">"
                + "  </button>"
                + "</div>"
                + "</section>"
                + "</body></html>";

        ChattyLibraryClient.MyBoxEntry entry = client.findMyBoxEntry(html, 123);

        assertNull(entry);
    }

    // ========== MY本箱一覧パースのテスト ==========

    @Test
    void testParseMyBoxBooks_libraryBookAndCreatedBook() {
        String html = "<html><body>"
                // 新規作成系（共有書庫IDなし・UUIDあり）
                + "<div class=\"eachBook\" data-labels=\"[]\">"
                + "  <div class=\"bookImg\"><img src=\"/chattybox/images/red_pdf.jpg\" id=\"top_image_28022\"></div>"
                + "  <div class=\"bookTitleAndAuthor\">"
                + "    <p class=\"bookTitle\" id=\"book_title_28022\">1_PDFsam_ソフトウェアの...</p>"
                + "    <p class=\"bookAuthor\" id=\"translating_28022\">山田太郎</p>"
                + "  </div>"
                + "  <div class=\"bookDate\"><p class=\"bookVersion\">作成:<span>2026/12/13</span></p></div>"
                + "  <button class=\"app_img\" data-book-id=\"28022\""
                + "    data-book-title=\"1_PDFsam_ソフトウェアの法則\""
                + "    data-book-author=\"山田太郎\""
                + "    data-book-uuid=\"25bb4871-a30f-49d2-80c7-6aa1f4d0eb21\""
                + "    data-book-cover=\"/chattybox/images/red_pdf.jpg\""
                + "    data-book-read-url=\"https://chattylib.com/chattybox/books/read/28022\"></button>"
                + "  <form action=\"https://chattylib.com/chattybox/books/delete/28022\" method=\"POST\">"
                + "    <input type=\"hidden\" name=\"_token\" value=\"token-28022\">"
                + "  </form>"
                // モーダル内にも同じ app_img がある（重複しないこと）
                + "  <div class=\"modal eachBookModal\" id=\"28022\">"
                + "    <button class=\"app_img\" data-book-id=\"28022\""
                + "      data-book-title=\"1_PDFsam_ソフトウェアの法則\""
                + "      data-book-author=\"山田太郎\""
                + "      data-book-read-url=\"https://chattylib.com/chattybox/books/read/28022\"></button>"
                + "  </div>"
                + "</div>"
                // 共有書庫由来（表紙URLに共有書庫ID）
                + "<div class=\"eachBook\" data-labels=\"[]\">"
                + "  <div class=\"bookImg\"><img src=\"/library/storage/cover/680/cover.jpg\" id=\"top_image_27964\"></div>"
                + "  <p class=\"bookTitle\" id=\"book_title_27964\">令和8年版情報通信白書</p>"
                + "  <p class=\"bookAuthor\" id=\"translating_27964\">総務省</p>"
                + "  <div class=\"bookDate\"><p class=\"bookVersion\">作成:<span>2026/12/10</span></p></div>"
                + "  <button class=\"app_img\" data-book-id=\"27964\""
                + "    data-book-title=\"令和8年版情報通信白書\""
                + "    data-book-author=\"総務省\""
                + "    data-book-uuid=\"\""
                + "    data-book-cover=\"/library/storage/cover/680/cover.jpg\""
                + "    data-book-read-url=\"https://chattylib.com/chattybox/books/read/27964\"></button>"
                + "  <form action=\"https://chattylib.com/chattybox/books/delete/27964\" method=\"POST\">"
                + "    <input type=\"hidden\" name=\"_token\" value=\"token-27964\">"
                + "  </form>"
                + "</div>"
                + "</body></html>";

        List<MyBoxBook> books = client.parseMyBoxBooks(html);

        assertEquals(2, books.size());

        MyBoxBook created = books.get(0);
        assertEquals(28022, created.getMyBoxBookId());
        assertFalse(created.hasLibraryBookId());
        assertEquals(0, created.getLibraryBookId());
        assertEquals("1_PDFsam_ソフトウェアの法則", created.getTitle());
        assertEquals("山田太郎", created.getAuthor());
        assertEquals("25bb4871-a30f-49d2-80c7-6aa1f4d0eb21", created.getUuid());
        assertEquals("https://chattylib.com/chattybox/books/read/28022", created.getReadUrl());
        assertEquals("token-28022", created.getDeleteToken());
        assertEquals("2026/12/13", created.getDate());

        MyBoxBook library = books.get(1);
        assertEquals(27964, library.getMyBoxBookId());
        assertTrue(library.hasLibraryBookId());
        assertEquals(680, library.getLibraryBookId());
        assertEquals("令和8年版情報通信白書", library.getTitle());
        assertEquals("総務省", library.getAuthor());
        assertEquals("token-27964", library.getDeleteToken());
    }

    @Test
    void testParseMyBoxBooks_skipsDuplicateModalEntries() {
        String html = "<html><body><div class=\"eachBook\">"
                + "<button class=\"app_img\" data-book-id=\"100\" data-book-title=\"本1\""
                + " data-book-read-url=\"https://chattylib.com/chattybox/books/read/100\"></button>"
                + "<div class=\"modal eachBookModal\">"
                + "<button class=\"app_img\" data-book-id=\"100\" data-book-title=\"本1\""
                + " data-book-read-url=\"https://chattylib.com/chattybox/books/read/100\"></button>"
                + "</div></div></body></html>";

        List<MyBoxBook> books = client.parseMyBoxBooks(html);

        assertEquals(1, books.size());
        assertEquals(100, books.get(0).getMyBoxBookId());
    }

    // ========== smil.js音声パス抽出のテスト ==========

    @Test
    void testCancelAndResetDownload() {
        client.cancelDownload();
        assertThrows(ChattyLibraryException.class, client::login);
        client.resetDownloadCancellation();
        try {
            // reset後はキャンセル状態が残っていないこと（ここではネットワークに行かず確認）
            Field field = ChattyLibraryClient.class.getDeclaredField("downloadCancelled");
            field.setAccessible(true);
            assertFalse(field.getBoolean(client));
        } catch (Exception e) {
            fail(e);
        }
    }

    @Test
    void testDownloadFileWithRetry_retries503AndSucceeds(@TempDir java.nio.file.Path tempDir) throws Exception {
        server.enqueue(new MockResponse().setResponseCode(503));
        server.enqueue(new MockResponse().setBody("mp3-data"));
        java.lang.reflect.Method method = ChattyLibraryClient.class.getDeclaredMethod(
                "downloadFileWithRetry", String.class, String.class, File.class, String.class,
                int.class, int.class, org.androiddaisyreader.download.DownloadProgressListener.class);
        method.setAccessible(true);
        String baseUrl = server.url("/book/").toString();
        String fileUrl = server.url("/book/sounds/a.mp3").toString();

        method.invoke(client, fileUrl, baseUrl, tempDir.toFile(), null, 1, 1, null);

        File downloaded = new File(tempDir.toFile(), "sounds/a.mp3");
        assertTrue(downloaded.isFile());
        assertEquals("mp3-data", new String(java.nio.file.Files.readAllBytes(downloaded.toPath()),
                java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(2, server.getRequestCount());
    }

    @Test
    void testDownloadFileWithRetry_failsOn404(@TempDir java.nio.file.Path tempDir) throws Exception {
        server.enqueue(new MockResponse().setResponseCode(404));
        java.lang.reflect.Method method = ChattyLibraryClient.class.getDeclaredMethod(
                "downloadFileWithRetry", String.class, String.class, File.class, String.class,
                int.class, int.class, org.androiddaisyreader.download.DownloadProgressListener.class);
        method.setAccessible(true);
        String baseUrl = server.url("/book/").toString();
        String fileUrl = server.url("/book/sounds/missing.mp3").toString();

        Exception error = assertThrows(Exception.class,
                () -> method.invoke(client, fileUrl, baseUrl, tempDir.toFile(), null, 1, 1, null));

        assertTrue(error.getCause() instanceof IOException);
        assertEquals(1, server.getRequestCount());
        assertFalse(new File(tempDir.toFile(), "sounds/missing.mp3").exists());
    }

    @Test
    void testExtractAudioSrcs_srcAndRefMixed() {
        String smil = "var cAudioItems = {\n"
                + "\ts001_00001:{src:'./sounds/sound00001.mp3',begin:0.030,end:2.820},\n"
                + "\ts001_00002:{ref:'s001_00001',begin:2.820,end:6.092},\n"
                + "\ts002_00001:{src:'./sounds/sound00002.mp3',begin:0.030,end:0.880},\n"
                + "\ts002_00002:{ref:'s002_00001',begin:0.880,end:1.540}\n"
                + "} ;";

        Set<String> srcs = client.extractAudioSrcs(smil);

        assertEquals(2, srcs.size());
        assertTrue(srcs.contains("./sounds/sound00001.mp3"));
        assertTrue(srcs.contains("./sounds/sound00002.mp3"));
    }

    @Test
    void testExtractAudioSrcs_duplicatesAreRemoved() {
        String smil = "var cAudioItems = {\n"
                + "\ts001_00001:{src:'./sounds/sound00001.mp3',begin:0.030,end:2.820},\n"
                + "\ts001_00002:{ref:'s001_00001',begin:2.820,end:6.092}\n"
                + "} ;";

        Set<String> srcs = client.extractAudioSrcs(smil);

        assertEquals(1, srcs.size());
        assertTrue(srcs.contains("./sounds/sound00001.mp3"));
    }

    @Test
    void testExtractAudioSrcs_noSrcEntries() {
        String smil = "var cAudioItems = {\n"
                + "\ts001_00002:{ref:'s001_00001',begin:2.820,end:6.092}\n"
                + "} ;";

        assertTrue(client.extractAudioSrcs(smil).isEmpty());
    }

    @Test
    void testExtractAudioSrcs_nullOrEmpty() {
        assertTrue(client.extractAudioSrcs(null).isEmpty());
        assertTrue(client.extractAudioSrcs("").isEmpty());
        assertTrue(client.extractAudioSrcs("var cAudioItems = {} ;").isEmpty());
    }
}
