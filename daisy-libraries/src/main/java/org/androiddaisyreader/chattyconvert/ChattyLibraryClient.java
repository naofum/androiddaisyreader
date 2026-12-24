package org.androiddaisyreader.chattyconvert;

import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.androiddaisyreader.chattyconvert.exception.ChattyLibraryException;
import org.androiddaisyreader.download.DownloadProgressListener;
import org.androiddaisyreader.download.DownloadRetry;
import org.androiddaisyreader.chattyconvert.model.Book;
import org.androiddaisyreader.chattyconvert.model.BookDetail;
import org.androiddaisyreader.chattyconvert.model.MyBoxBook;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetSocketAddress;
import java.net.Proxy;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.BufferedReader;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.KeyManagementException;
import java.security.NoSuchAlgorithmException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Chatty Libraryにアクセスするためのファサードクラス。
 * ログイン、検索、図書詳細取得、MY本箱操作、ダウンロードの機能を提供する。
 *
 * <p>スレッドセーフ: このクラスのインスタンスは複数スレッドから安全に使用できる。
 * ただし、各操作はsynchronizedで直列化される。</p>
 */
public class ChattyLibraryClient implements Closeable {

    private static final Logger logger = LoggerFactory.getLogger(ChattyLibraryClient.class);

    private static final String BASE_URL = "https://chattylib.com";
    private static final String LOGIN_URL = BASE_URL + "/library/login";
    private static final String BOOKS_URL = BASE_URL + "/library/books";
    private static final String CHATTYBOX_URL = BASE_URL + "/chattybox/";
    private static final Pattern LIBRARY_COVER_PATTERN =
            Pattern.compile("/library/storage/cover/(\\d+)/");

    private final String loginId;
    private final String password;
    private final OkHttpClient httpClient;
    private volatile boolean loggedIn;
    private volatile boolean downloadCancelled;

    /**
     * ChattyLibraryClientを構築する。
     *
     * @param loginId  ログインID
     * @param password パスワード
     */
    public ChattyLibraryClient(String loginId, String password) {
        this(loginId, password, false, null, 0);
    }

    /**
     * ChattyLibraryClientを構築する。
     *
     * @param loginId          ログインID
     * @param password         パスワード
     * @param trustAllCerts    SSL証明書検証をスキップする（プロキシ環境用）
     */
    public ChattyLibraryClient(String loginId, String password, boolean trustAllCerts) {
        this(loginId, password, trustAllCerts, null, 0);
    }

    /**
     * ChattyLibraryClientを構築する。
     *
     * @param loginId          ログインID
     * @param password         パスワード
     * @param trustAllCerts    SSL証明書検証をスキップする（プロキシ環境用）
     * @param proxyHost        プロキシホスト（nullの場合はプロキシなし）
     * @param proxyPort        プロキシポート
     */
    public ChattyLibraryClient(String loginId, String password, boolean trustAllCerts,
                               String proxyHost, int proxyPort) {
        this.loginId = loginId;
        this.password = password;
        this.loggedIn = false;

        // Cookie管理を行うCookieJar
        CookieJar cookieJar = new CookieJar() {
            private final Map<String, List<Cookie>> cookieStore =
                    Collections.synchronizedMap(new HashMap<>());

            @Override
            public void saveFromResponse(HttpUrl url, List<Cookie> cookies) {
                cookieStore.put(url.host(), cookies);
            }

            @Override
            public List<Cookie> loadForRequest(HttpUrl url) {
                List<Cookie> cookies = cookieStore.get(url.host());
                return cookies != null ? cookies : Collections.emptyList();
            }
        };

        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .cookieJar(cookieJar)
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true);

        // プロキシ設定
        if (proxyHost != null && !proxyHost.isEmpty()) {
            builder.proxy(new Proxy(Proxy.Type.HTTP, new InetSocketAddress(proxyHost, proxyPort)));
        }

        if (trustAllCerts) {
            try {
                X509TrustManager trustManager = new X509TrustManager() {
                    @Override
                    public void checkClientTrusted(X509Certificate[] chain, String authType) {}
                    @Override
                    public void checkServerTrusted(X509Certificate[] chain, String authType) {}
                    @Override
                    public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                };
                SSLContext sslContext = SSLContext.getInstance("TLS");
                sslContext.init(null, new TrustManager[]{trustManager}, null);
                SSLSocketFactory sslSocketFactory = sslContext.getSocketFactory();
                builder.sslSocketFactory(sslSocketFactory, trustManager);
                builder.hostnameVerifier((hostname, session) -> true);
            } catch (NoSuchAlgorithmException | KeyManagementException e) {
                logger.warn("SSL検証スキップの設定に失敗しました", e);
            }
        }

        this.httpClient = builder.build();
    }

    @Override
    public void close() {
        httpClient.dispatcher().executorService().shutdown();
        httpClient.connectionPool().evictAll();
    }

    /**
     * 実行中のダウンロードをキャンセルする。
     * {@link #download(int, File, DownloadProgressListener)} は synchronized のため、
     * このメソッドは意図的に synchronized にせず UI スレッドから呼べるようにする。
     */
    public void cancelDownload() {
        downloadCancelled = true;
        httpClient.dispatcher().cancelAll();
    }

    private boolean isDownloadCancelled() {
        return downloadCancelled;
    }

    private void checkDownloadCancelled() throws ChattyLibraryException {
        if (downloadCancelled) {
            throw new ChattyLibraryException("ダウンロードがキャンセルされました");
        }
    }

    /** ダウンロードのキャンセル状態をリセットする。新しいダウンロード開始前に呼ぶ。 */
    public void resetDownloadCancellation() {
        downloadCancelled = false;
    }


    // ========== ログイン処理 ==========

    /**
     * Chatty Libraryにログインする。
     * CSRFトークンを取得してからログインPOSTを行う。
     *
     * @throws ChattyLibraryException ログイン失敗時
     */
    public synchronized void login() throws ChattyLibraryException {
        checkDownloadCancelled();
        logger.info("ログイン処理を開始します: loginId={}", org.androiddaisyreader.util.LogMask.mask(loginId));

        try {
            // 1. GETでログインページを取得し、CSRFトークンを抽出
            Request getRequest = new Request.Builder().url(LOGIN_URL).get().build();
            String html;
            try (Response response = httpClient.newCall(getRequest).execute()) {
                if (!response.isSuccessful()) {
                    throw new ChattyLibraryException("ログインページの取得に失敗しました: HTTP " + response.code());
                }
                ResponseBody body = response.body();
                html = body != null ? body.string() : "";
            }

            Document doc = Jsoup.parse(html);
            Element metaCsrf = doc.selectFirst("meta[name=csrf-token]");
            if (metaCsrf == null) {
                throw new ChattyLibraryException("CSRFトークンが見つかりません");
            }
            String token = metaCsrf.attr("content");

            // 2. POSTでログイン
            FormBody formBody = new FormBody.Builder()
                    .add("_token", token)
                    .add("login_id", loginId)
                    .add("password", password)
                    .build();

            Request postRequest = new Request.Builder()
                    .url(LOGIN_URL)
                    .post(formBody)
                    .build();

            try (Response response = httpClient.newCall(postRequest).execute()) {
                if (!response.isSuccessful()) {
                    throw new ChattyLibraryException("ログインに失敗しました: HTTP " + response.code());
                }
            }

            loggedIn = true;
            logger.info("ログイン成功");
        } catch (IOException e) {
            throw new ChattyLibraryException("ログイン中にネットワークエラーが発生しました", e);
        }
    }

    private synchronized void ensureLoggedIn() throws ChattyLibraryException {
        if (!loggedIn) {
            login();
        }
    }


    // ========== 検索処理 ==========

    /**
     * 図書を検索する（全件取得）。
     * CSV形式のレスポンスをパースしてBookリストを返す。
     *
     * @return 検索結果のBookリスト
     * @throws ChattyLibraryException 検索失敗時
     */
    public synchronized List<Book> search() throws ChattyLibraryException {
        ensureLoggedIn();
        logger.info("検索処理を開始します");

        try {
            HttpUrl url = HttpUrl.parse(BOOKS_URL + "/export/csv").newBuilder()
                    .addQueryParameter("layout", "2")
                    .addQueryParameter("order", "registrants_count")
                    .addQueryParameter("dir", "desc")
                    .addQueryParameter("per", "1000")
                    .addQueryParameter("page", "1")
                    .addQueryParameter("freeWord", "")
                    .build();

            Request request = new Request.Builder().url(url).get().build();

            byte[] csvBytes;
            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    throw new ChattyLibraryException("検索に失敗しました: HTTP " + response.code());
                }
                ResponseBody body = response.body();
                csvBytes = body != null ? body.bytes() : new byte[0];
            }

            // MS932 (Shift_JIS) でデコード
            String csvContent = new String(csvBytes, Charset.forName("MS932"));
            return parseCsv(csvContent);
        } catch (IOException e) {
            throw new ChattyLibraryException("検索中にネットワークエラーが発生しました", e);
        }
    }

    /**
     * CSV文字列をパースしてBookリストに変換する。
     * 形式: カンマ区切り、ダブルクォーテーション囲みあり、ヘッダ行あり。
     */
    List<Book> parseCsv(String csvContent) throws ChattyLibraryException {
        List<Book> books = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new StringReader(csvContent))) {
            // ヘッダ行をスキップ
            String headerLine = reader.readLine();
            if (headerLine == null) {
                return books;
            }

            String line;
            while ((line = reader.readLine()) != null) {
                if (line.trim().isEmpty()) {
                    continue;
                }
                List<String> fields = parseCsvLine(line);
                if (fields.size() < 5) {
                    logger.warn("不正なCSV行をスキップします: {}", line);
                    continue;
                }
                try {
                    int id = Integer.parseInt(fields.get(0).trim());
                    Book book = new Book(id, fields.get(1).trim(), fields.get(2).trim(),
                            fields.get(3).trim(), fields.get(4).trim());
                    books.add(book);
                } catch (NumberFormatException e) {
                    logger.warn("図書IDのパースに失敗しました: {}", fields.get(0));
                }
            }
        } catch (IOException e) {
            throw new ChattyLibraryException("CSVのパースに失敗しました", e);
        }
        logger.info("検索結果: {}件", books.size());
        return books;
    }

    /**
     * CSV行をフィールドに分割する。ダブルクォーテーション囲みに対応。
     */
    private List<String> parseCsvLine(String line) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        current.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    current.append(c);
                }
            } else {
                if (c == '"') {
                    inQuotes = true;
                } else if (c == ',') {
                    fields.add(current.toString());
                    current = new StringBuilder();
                } else {
                    current.append(c);
                }
            }
        }
        fields.add(current.toString());
        return fields;
    }


    // ========== 図書詳細情報取得 ==========

    /**
     * 図書の詳細情報を取得する。
     *
     * @param bookId 図書ID
     * @return 図書詳細情報
     * @throws ChattyLibraryException 取得失敗時
     */
    public synchronized BookDetail getBookDetail(int bookId) throws ChattyLibraryException {
        ensureLoggedIn();
        logger.info("図書詳細情報を取得します: bookId={}", bookId);

        try {
            String url = BOOKS_URL + "/" + bookId + "/show";
            Request request = new Request.Builder().url(url).get().build();

            String html;
            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    throw new ChattyLibraryException("図書詳細の取得に失敗しました: HTTP " + response.code());
                }
                ResponseBody body = response.body();
                html = body != null ? body.string() : "";
            }

            return parseBookDetail(bookId, html);
        } catch (IOException e) {
            throw new ChattyLibraryException("図書詳細取得中にネットワークエラーが発生しました", e);
        }
    }

    /**
     * 図書詳細HTMLをパースしてBookDetailを構築する。
     */
    BookDetail parseBookDetail(int bookId, String html) {
        Document doc = Jsoup.parse(html);
        BookDetail.Builder builder = new BookDetail.Builder().bookId(bookId);

        // bookInfoListから各項目を抽出
        Elements items = doc.select("ul.bookInfoList li.bookInfoListItem");
        for (Element item : items) {
            Element heading = item.selectFirst("p.heading");
            Element contents = item.selectFirst("p.contents");
            if (heading == null || contents == null) {
                continue;
            }
            String headingText = heading.text().trim();
            String contentsText = contents.text().trim();

            switch (headingText) {
                case "著者名":
                    builder.author(contentsText);
                    break;
                case "出版社名":
                    builder.publisher(contentsText);
                    break;
                case "説明文":
                    builder.description(contentsText);
                    break;
                case "ページ数":
                    builder.pages(contentsText);
                    break;
                case "著作権":
                    builder.copyright(contentsText);
                    break;
                case "ISBN":
                    builder.isbn(contentsText);
                    break;
                case "図書発行日":
                    builder.issueDate(contentsText);
                    break;
                case "製作者名":
                    builder.producer(contentsText);
                    break;
                default:
                    break;
            }
        }

        // MY本箱ステータス判定
        Element disabledBtn = doc.selectFirst("button.ChattyBoxBtn[disabled]");
        if (disabledBtn != null) {
            // 既にMY本箱に入っている → 読む権限あり
            builder.inMyBox(true);
            builder.readable(true);
        } else {
            builder.inMyBox(false);
            // 「MY本箱に入れる」ボタン（<i class="bi bi-book"></i>を含むform）があるか
            Element chattyBoxForm = doc.selectFirst("form button.ChattyBoxBtn");
            if (chattyBoxForm != null) {
                // MY本箱に入れるボタンがある → 読む権限あり
                builder.readable(true);
                Element tokenInput = doc.selectFirst("form input[name=_token]");
                if (tokenInput != null) {
                    builder.token(tokenInput.attr("value"));
                }
            } else {
                // MY本箱に入れるボタンがない → 読む権限なし
                builder.readable(false);
            }
        }

        return builder.build();
    }


    // ========== MY本箱操作 ==========

    /**
     * 図書をMY本箱に入れる。
     * 事前にgetBookDetailでトークンを取得している必要がある。
     *
     * @param bookId 図書ID
     * @param token  CSRFトークン（BookDetail.getToken()で取得）
     * @throws ChattyLibraryException 操作失敗時
     */
    public synchronized void addToMyBox(int bookId, String token) throws ChattyLibraryException {
        ensureLoggedIn();
        logger.info("MY本箱に入れます: bookId={}", bookId);

        try {
            String url = BOOKS_URL + "/" + bookId + "/read";

            FormBody formBody = new FormBody.Builder()
                    .add("_method", "POST")
                    .add("_token", token)
                    .build();

            Request request = new Request.Builder()
                    .url(url)
                    .post(formBody)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    throw new ChattyLibraryException("MY本箱への追加に失敗しました: HTTP " + response.code());
                }
            }
            logger.info("MY本箱への追加が完了しました: bookId={}", bookId);
        } catch (IOException e) {
            throw new ChattyLibraryException("MY本箱追加中にネットワークエラーが発生しました", e);
        }
    }

    /**
     * MY本箱から図書を削除する。
     *
     * @param myBoxBookId MY本箱での図書ID
     * @param token       CSRFトークン
     * @throws ChattyLibraryException 操作失敗時
     */
    public synchronized void removeFromMyBox(int myBoxBookId, String token) throws ChattyLibraryException {
        ensureLoggedIn();
        logger.info("MY本箱から削除します: myBoxBookId={}", myBoxBookId);

        try {
            String url = BASE_URL + "/chattybox/books/delete/" + myBoxBookId;

            FormBody formBody = new FormBody.Builder()
                    .add("_token", token)
                    .build();

            Request request = new Request.Builder()
                    .url(url)
                    .post(formBody)
                    .build();

            try (Response response = httpClient.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    throw new ChattyLibraryException("MY本箱からの削除に失敗しました: HTTP " + response.code());
                }
            }
            logger.info("MY本箱からの削除が完了しました: myBoxBookId={}", myBoxBookId);
        } catch (IOException e) {
            throw new ChattyLibraryException("MY本箱削除中にネットワークエラーが発生しました", e);
        }
    }


    // ========== MY本箱処理 ==========

    /**
     * MY本箱にある図書の一覧を取得する。
     *
     * @return MY本箱の図書リスト（MY本箱ページの表示順）
     * @throws ChattyLibraryException 取得失敗時
     */
    public synchronized List<MyBoxBook> getMyBoxBooks() throws ChattyLibraryException {
        ensureLoggedIn();
        logger.info("MY本箱の図書一覧を取得します");
        return parseMyBoxBooks(fetchMyBoxHtml());
    }

    private String fetchMyBoxHtml() throws ChattyLibraryException {
        try {
            Request myBoxRequest = new Request.Builder().url(CHATTYBOX_URL).get().build();
            try (Response response = httpClient.newCall(myBoxRequest).execute()) {
                if (!response.isSuccessful()) {
                    throw new ChattyLibraryException(
                            "MY本箱ページの取得に失敗しました: HTTP " + response.code());
                }
                ResponseBody body = response.body();
                return body != null ? body.string() : "";
            }
        } catch (IOException e) {
            throw new ChattyLibraryException("MY本箱ページ取得中にネットワークエラーが発生しました", e);
        }
    }

    /**
     * MY本箱ページのHTMLをパースして図書一覧を返す。
     * 各 div.eachBook 内の最初の button.app_img の data-* 属性を使用する。
     * モーダル内にも同じボタンがあるため、eachBookごとに最初の1件のみ採用する。
     */
    List<MyBoxBook> parseMyBoxBooks(String html) {
        List<MyBoxBook> result = new ArrayList<>();
        Set<Integer> seenIds = new HashSet<>();
        Document doc = Jsoup.parse(html);
        Elements books = doc.select("div.eachBook");

        for (Element book : books) {
            Element button = book.selectFirst("button.app_img[data-book-id]");
            if (button == null) {
                button = book.selectFirst("button.app_img[data-book-read-url]");
            }
            String readUrl = button != null ? button.attr("data-book-read-url").trim() : "";
            int myBoxBookId = button != null
                    ? parsePositiveInt(button.attr("data-book-id")) : 0;
            if (myBoxBookId <= 0 && !readUrl.isEmpty()) {
                myBoxBookId = extractMyBoxBookIdSafe(readUrl);
            }
            if (myBoxBookId <= 0 || !seenIds.add(myBoxBookId)) {
                continue;
            }

            String title = button != null ? button.attr("data-book-title").trim() : "";
            if (title.isEmpty()) {
                Element titleEl = book.selectFirst("p.bookTitle");
                title = titleEl != null ? titleEl.text().trim() : "";
            }
            String author = button != null ? button.attr("data-book-author").trim() : "";
            if (author.isEmpty()) {
                Element authorEl = book.selectFirst("p.bookAuthor");
                author = authorEl != null ? authorEl.text().trim() : "";
            }
            String uuid = button != null ? button.attr("data-book-uuid").trim() : "";
            String coverUrl = button != null ? button.attr("data-book-cover").trim() : "";
            if (coverUrl.isEmpty()) {
                Element img = book.selectFirst("div.bookImg img[src]");
                coverUrl = img != null ? img.attr("src").trim() : "";
            }
            int libraryBookId = extractLibraryBookId(coverUrl);
            if (readUrl.isEmpty()) {
                readUrl = CHATTYBOX_URL + "books/read/" + myBoxBookId;
            }
            Element deleteTokenInput = book.selectFirst(
                    "form[action$=/chattybox/books/delete/" + myBoxBookId
                            + "] input[name=_token]");
            String deleteToken = deleteTokenInput != null ? deleteTokenInput.attr("value") : "";
            Element dateEl = book.selectFirst("p.bookVersion span");
            String date = dateEl != null ? dateEl.text().trim() : "";

            result.add(new MyBoxBook(myBoxBookId, libraryBookId, title, author, uuid,
                    coverUrl, readUrl, deleteToken, date));
        }
        return result;
    }

    private int parsePositiveInt(String value) {
        if (value == null) {
            return 0;
        }
        try {
            int parsed = Integer.parseInt(value.trim());
            return parsed > 0 ? parsed : 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private int extractLibraryBookId(String coverUrl) {
        if (coverUrl == null || coverUrl.isEmpty()) {
            return 0;
        }
        Matcher matcher = LIBRARY_COVER_PATTERN.matcher(coverUrl);
        return matcher.find() ? parsePositiveInt(matcher.group(1)) : 0;
    }

    private int extractMyBoxBookIdSafe(String readUrl) {
        if (readUrl == null || readUrl.isEmpty()) {
            return 0;
        }
        String[] parts = readUrl.split("/");
        if (parts.length == 0) {
            return 0;
        }
        String last = parts[parts.length - 1];
        int queryIndex = last.indexOf('?');
        if (queryIndex >= 0) {
            last = last.substring(0, queryIndex);
        }
        return parsePositiveInt(last);
    }

    // ========== ダウンロード処理 ==========

    /**
     * 共有DAISY書庫の図書をダウンロードしてEPUBとして保存する。
     * MY本箱に入っていない場合は一時追加 → ダウンロード → 削除を行う。
     * もともとMY本箱に入っている図書は削除・再追加しない。
     *
     * @param bookId    共有書庫側の図書ID
     * @param outputDir 出力先ディレクトリ
     * @return 生成されたEPUBファイル
     * @throws ChattyLibraryException ダウンロード失敗時
     */
    public synchronized File download(int bookId, File outputDir) throws ChattyLibraryException {
        resetDownloadCancellation();
        return download(bookId, outputDir, null);
    }

    /**
     * 進捗通知付きで共有DAISY書庫の図書をダウンロードする。
     *
     * @param bookId    共有書庫側の図書ID
     * @param outputDir 出力先ディレクトリ
     * @param listener  進捗リスナー（不要な場合は null）
     * @return 生成されたEPUBファイル
     * @throws ChattyLibraryException ダウンロード失敗時
     */
    public synchronized File download(int bookId, File outputDir, DownloadProgressListener listener)
            throws ChattyLibraryException {
        checkDownloadCancelled();
        ensureLoggedIn();
        checkDownloadCancelled();
        logger.info("ダウンロード処理を開始します: bookId={}", bookId);

        // 1. 図書詳細を取得してMY本箱に入れる
        BookDetail detail = getBookDetail(bookId);
        checkDownloadCancelled();
        if (!detail.isReadable()) {
            throw new ChattyLibraryException("この本は読むことができません: bookId=" + bookId);
        }
        boolean wasAlreadyInMyBox = detail.isInMyBox();
        if (!wasAlreadyInMyBox) {
            if (detail.getToken() == null) {
                throw new ChattyLibraryException("MY本箱に追加するためのトークンが取得できません");
            }
            addToMyBox(bookId, detail.getToken());
        }
        checkDownloadCancelled();

        // 2. MY本箱ページを取得してエントリを探す
        String myBoxHtml = fetchMyBoxHtml();
        checkDownloadCancelled();
        MyBoxEntry entry = findMyBoxEntry(myBoxHtml, bookId);
        if (entry == null) {
            throw new ChattyLibraryException("MY本箱に図書が見つかりません: bookId=" + bookId);
        }

        File epubFile = downloadEntry(entry, String.valueOf(bookId), outputDir, listener);
        checkDownloadCancelled();

        // 3. 一時的に追加した図書だけMY本箱から削除する
        if (!wasAlreadyInMyBox) {
            removeFromMyBox(entry.myBoxBookId, entry.deleteToken);
        }
        return epubFile;
    }

    /**
     * MY本箱にある図書を直接ダウンロードしてEPUBとして保存する。
     * MY本箱への追加・削除は行わず、読書中のエントリを変更しない。
     *
     * @param myBoxBookId MY本箱側の図書ID
     * @param outputDir   出力先ディレクトリ
     * @return 生成されたEPUBファイル
     * @throws ChattyLibraryException ダウンロード失敗時
     */
    public synchronized File downloadFromMyBox(int myBoxBookId, File outputDir)
            throws ChattyLibraryException {
        resetDownloadCancellation();
        return downloadFromMyBox(myBoxBookId, outputDir, null);
    }

    /**
     * 進捗通知付きでMY本箱にある図書を直接ダウンロードしてEPUBとして保存する。
     *
     * @param myBoxBookId MY本箱側の図書ID
     * @param outputDir   出力先ディレクトリ
     * @param listener    進捗リスナー（不要な場合は null）
     * @return 生成されたEPUBファイル
     * @throws ChattyLibraryException ダウンロード失敗時
     */
    public synchronized File downloadFromMyBox(int myBoxBookId, File outputDir,
                                               DownloadProgressListener listener)
            throws ChattyLibraryException {
        checkDownloadCancelled();
        ensureLoggedIn();
        checkDownloadCancelled();
        logger.info("MY本箱からダウンロードします: myBoxBookId={}", myBoxBookId);

        String myBoxHtml = fetchMyBoxHtml();
        checkDownloadCancelled();
        MyBoxEntry entry = null;
        for (MyBoxBook book : parseMyBoxBooks(myBoxHtml)) {
            if (book.getMyBoxBookId() == myBoxBookId) {
                entry = new MyBoxEntry(book.getMyBoxBookId(), book.getReadUrl(),
                        book.getDeleteToken());
                break;
            }
        }
        if (entry == null) {
            throw new ChattyLibraryException(
                    "MY本箱に図書が見つかりません: myBoxBookId=" + myBoxBookId);
        }
        return downloadEntry(entry, "mybox_" + myBoxBookId, outputDir, listener);
    }

    /**
     * MY本箱のエントリから本文・リソースを取得してEPUBに変換する。
     */
    private File downloadEntry(MyBoxEntry entry, String fileBaseName, File outputDir,
                               DownloadProgressListener listener)
            throws ChattyLibraryException {
        File tempDir = new File(outputDir, "chattylib_temp_" + fileBaseName);
        try {
            checkDownloadCancelled();
            notifyDownloadProgress(listener, 0, 0, 0, -1);
            deleteDirectory(tempDir);
            if (!tempDir.exists()) {
                tempDir.mkdirs();
            }

            // ダウンロードURLからメインHTMLを取得（UUIDをクエリパラメータに付与）
            String readUuid = java.util.UUID.randomUUID().toString();
            String readUrlWithUuid = entry.readUrl + "?read=" + readUuid;
            logger.info("図書コンテンツをダウンロードします: {}", readUrlWithUuid);
            MainHtmlResult mainHtml = DownloadRetry.execute("index.html",
                    () -> fetchMainHtml(readUrlWithUuid),
                    this::isDownloadCancelled);
            String contentHtml = mainHtml.html;
            String contentBaseUrl = mainHtml.baseUrl;
            checkDownloadCancelled();

            // メインHTMLを保存
            writeStringToFile(new File(tempDir, "index.html"), contentHtml);

            // リンクされたリソースをすべてダウンロード
            downloadLinkedResources(contentHtml, contentBaseUrl, tempDir,
                    readUrlWithUuid, listener);
            checkDownloadCancelled();

            // scripts/smil.js で参照されている音声ファイル(mp3)をダウンロード
            downloadSmilAudio(contentBaseUrl, tempDir, readUrlWithUuid, listener);
            checkDownloadCancelled();

            // EPUB に変換（smil.jsが無い等の変換失敗はダウンロードエラーとする）
            File epubFile = new File(outputDir, fileBaseName + ".epub");
            boolean converted = false;
            try {
                notifyDownloadProgress(listener, 0, 0, 0, -1);
                org.androiddaisyreader.chattyconvert.converter.ChattyEpubConverter converter =
                        new org.androiddaisyreader.chattyconvert.converter.ChattyEpubConverter();
                converter.convert(tempDir, epubFile);
                checkDownloadCancelled();
                converted = true;
                logger.info("EPUBファイルを作成しました: {}", epubFile.getAbsolutePath());
                return epubFile;
            } catch (org.androiddaisyreader.chattyconvert.exception.ChattyConvertException e) {
                logger.warn("EPUB変換に失敗しました: {}", e.getMessage());
                throw new ChattyLibraryException(
                        "EPUBへの変換に失敗しました: " + e.getMessage(), e);
            } finally {
                if (!converted) {
                    epubFile.delete();
                }
            }
        } catch (IOException e) {
            if (isDownloadCancelled()) {
                throw new ChattyLibraryException("ダウンロードがキャンセルされました", e);
            }
            throw new ChattyLibraryException("ダウンロード中にエラーが発生しました", e);
        } finally {
            deleteDirectory(tempDir);
        }
    }

    private static final class MainHtmlResult {
        final String html;
        final String baseUrl;

        MainHtmlResult(String html, String baseUrl) {
            this.html = html;
            this.baseUrl = baseUrl;
        }
    }

    private MainHtmlResult fetchMainHtml(String readUrlWithUuid) throws IOException {
        if (isDownloadCancelled()) {
            throw new IOException("Download cancelled");
        }
        Request readRequest = new Request.Builder()
                .url(readUrlWithUuid)
                .get()
                .build();
        try (Response response = httpClient.newCall(readRequest).execute()) {
            if (!response.isSuccessful()) {
                throw new DownloadRetry.HttpStatusException(response.code(),
                        "図書コンテンツの取得に失敗しました: HTTP " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new IOException("図書コンテンツのレスポンスが空です");
            }
            String html = body.string();
            // リダイレクト後の最終URLをリソース取得の基準ディレクトリにする
            HttpUrl finalUrl = response.request().url();
            HttpUrl baseUrl = finalUrl.resolve(".");
            String contentBaseUrl = baseUrl != null ? baseUrl.toString() : finalUrl.toString();
            return new MainHtmlResult(html, contentBaseUrl);
        }
    }

    private static void notifyDownloadProgress(DownloadProgressListener listener,
                                               int fileIndex, int fileCount,
                                               long downloadedBytes, long totalBytes) {
        if (listener != null) {
            listener.onProgress(fileIndex, fileCount, downloadedBytes, totalBytes);
        }
    }


    // ========== 内部ヘルパー ==========

    /**
     * MY本箱内のエントリ情報。
     */
    static class MyBoxEntry {
        final int myBoxBookId;
        final String readUrl;
        final String deleteToken;

        MyBoxEntry(int myBoxBookId, String readUrl, String deleteToken) {
            this.myBoxBookId = myBoxBookId;
            this.readUrl = readUrl;
            this.deleteToken = deleteToken;
        }
    }

    /**
     * MY本箱HTMLから指定図書IDに対応するエントリを見つける。
     * 表紙画像のURL（/library/storage/cover/{図書ID}/cover.png）で本来の図書IDと照合する。
     */
    MyBoxEntry findMyBoxEntry(String html, int bookId) {
        for (MyBoxBook book : parseMyBoxBooks(html)) {
            if (book.getLibraryBookId() == bookId) {
                return new MyBoxEntry(book.getMyBoxBookId(), book.getReadUrl(),
                        book.getDeleteToken());
            }
        }
        return null;
    }


    /**
     * HTML内のリンクされたリソースをすべてダウンロードする。
     * css, js, a href, img src, audio src を対象とする。
     * リソースのベースURLはHTMLの&lt;base&gt;タグまたはリンクの絶対パスから判定する。
     */
    private void downloadLinkedResources(String html, String baseUrl, File outputDir,
                                         String refererUrl, DownloadProgressListener listener)
            throws IOException {
        Document doc = Jsoup.parse(html, baseUrl);

        // <base href="..."> がある場合はそれを使用
        Element baseTag = doc.selectFirst("base[href]");
        if (baseTag != null) {
            String baseHref = baseTag.absUrl("href");
            if (!baseHref.isEmpty()) {
                doc.setBaseUri(baseHref);
            }
        }

        List<String> urls = new ArrayList<>();

        // <link href="..."> (CSS等)
        for (Element el : doc.select("link[href]")) {
            urls.add(el.absUrl("href"));
        }
        // <script src="...">
        for (Element el : doc.select("script[src]")) {
            urls.add(el.absUrl("src"));
        }
        // <a href="..."> のうち音声などのメディアファイルのみ対象にする
        // （外部ページへの通常リンクはEPUBに含めないためダウンロード対象外）
        for (Element el : doc.select("a[href]")) {
            String href = el.absUrl("href");
            if (isMediaFileUrl(href)) {
                urls.add(href);
            }
        }
        // <img src="...">
        for (Element el : doc.select("img[src]")) {
            urls.add(el.absUrl("src"));
        }
        // <audio src="...">
        for (Element el : doc.select("audio[src]")) {
            urls.add(el.absUrl("src"));
        }
        // <audio> <source src="...">
        for (Element el : doc.select("audio source[src]")) {
            urls.add(el.absUrl("src"));
        }

        List<String> validUrls = new ArrayList<>();
        for (String resourceUrl : urls) {
            if (resourceUrl != null && !resourceUrl.isEmpty()) {
                validUrls.add(resourceUrl);
            }
        }
        logger.info("ダウンロード対象リソース: {}件", validUrls.size());
        int fileCount = validUrls.size();
        int fileIndex = 0;
        for (String resourceUrl : validUrls) {
            if (isDownloadCancelled()) {
                throw new IOException("Download cancelled");
            }
            fileIndex++;
            downloadFileWithRetry(resourceUrl, baseUrl, outputDir, refererUrl,
                    fileIndex, fileCount, listener);
        }
    }

    private void downloadFileWithRetry(String url, String baseUrl, File outputDir,
                                       String refererUrl, int fileIndex, int fileCount,
                                       DownloadProgressListener listener) throws IOException {
        String label = extractRelativePath(url, baseUrl);
        DownloadRetry.execute(label, () -> {
            downloadFile(url, baseUrl, outputDir, refererUrl,
                    fileIndex, fileCount, listener);
            return null;
        }, this::isDownloadCancelled);
    }

    /**
     * ダウンロード済みのscripts/smil.jsを解析し、参照されている音声ファイル(mp3)をダウンロードする。
     * smil.jsが存在しない場合は何もしない。音声ファイルの取得に失敗した場合は警告をログに出力する。
     *
     * @param baseUrl リソースのベースURL（/library/storage/book/{bookId}/reflow/）
     * @param tempDir 一時ダウンロードディレクトリ
     * @throws IOException 入出力エラー時
     */
    private void downloadSmilAudio(String baseUrl, File tempDir, String refererUrl,
                                   DownloadProgressListener listener) throws IOException {
        if (isDownloadCancelled()) {
            throw new IOException("Download cancelled");
        }
        File smilFile = new File(tempDir, "scripts/smil.js");
        if (!smilFile.exists()) {
            throw new IOException("scripts/smil.js が見つかりません");
        }
        String smilContent = new String(Files.readAllBytes(smilFile.toPath()), StandardCharsets.UTF_8);
        Set<String> audioSrcs = extractAudioSrcs(smilContent);
        if (audioSrcs.isEmpty()) {
            logger.info("smil.jsに音声ファイルの参照がありません");
            return;
        }
        List<String> resolvedUrls = new ArrayList<>();
        for (String src : audioSrcs) {
            String resolved = resolveUrl(baseUrl, src);
            if (resolved != null && !resolved.isEmpty()) {
                resolvedUrls.add(resolved);
            }
        }
        logger.info("smil.jsから音声ファイルを取得します: {}件", resolvedUrls.size());
        int fileCount = resolvedUrls.size();
        int fileIndex = 0;
        for (String resolved : resolvedUrls) {
            if (isDownloadCancelled()) {
                throw new IOException("Download cancelled");
            }
            fileIndex++;
            downloadFileWithRetry(resolved, baseUrl, tempDir, refererUrl,
                    fileIndex, fileCount, listener);
        }
    }

    /**
     * smil.jsのcAudioItemsから音声ファイルのパス（src）を抽出する。
     * refエントリは音声ファイルを持たないため対象外。重複は除去する。
     *
     * @param smilJsContent scripts/smil.jsの内容
     * @return 音声ファイルのパスの集合（例: ./sounds/sound00001.mp3）
     */
    Set<String> extractAudioSrcs(String smilJsContent) {
        Set<String> result = new HashSet<>();
        if (smilJsContent == null) {
            return result;
        }
        Pattern pattern = Pattern.compile("src:\\s*'([^']+)'");
        Matcher matcher = pattern.matcher(smilJsContent);
        while (matcher.find()) {
            result.add(matcher.group(1));
        }
        return result;
    }

    /**
     * ベースURLに相対パスを解決して絶対URLを返す。
     *
     * @param baseUrl      ベースURL
     * @param relativePath 相対パス（例: ./sounds/sound00001.mp3）
     * @return 解決された絶対URL。解決できない場合はnull
     */
    private String resolveUrl(String baseUrl, String relativePath) {
        HttpUrl base = HttpUrl.parse(baseUrl);
        HttpUrl resolved = base != null ? base.resolve(relativePath) : null;
        return resolved != null ? resolved.toString() : null;
    }

    /**
     * 指定URLからファイルをダウンロードして出力先に保存する。
     * ベースURLからの相対パスを維持してディレクトリ構造を保つ。
     */
    private void downloadFile(String url, String baseUrl, File outputDir, String refererUrl,
                              int fileIndex, int fileCount, DownloadProgressListener listener)
            throws IOException {
        if (isDownloadCancelled()) {
            throw new IOException("Download cancelled");
        }
        String relativePath = extractRelativePath(url, baseUrl);
        Request.Builder requestBuilder = new Request.Builder().url(url).get();
        if (refererUrl != null && !refererUrl.isEmpty()) {
            requestBuilder.addHeader("Referer", refererUrl);
        }
        Request request = requestBuilder.build();
        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new DownloadRetry.HttpStatusException(response.code(),
                        "リソースのダウンロードに失敗しました: HTTP " + response.code()
                                + " (" + relativePath + ")");
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new IOException("リソースのレスポンスが空です: " + relativePath);
            }

            File outFile = new File(outputDir, relativePath);

            // サブディレクトリがある場合は作成
            File parent = outFile.getParentFile();
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }

            long totalBytes = body.contentLength();
            long downloadedBytes = 0;
            notifyDownloadProgress(listener, fileIndex, fileCount, 0, totalBytes);
            try (InputStream in = body.byteStream();
                 FileOutputStream fos = new FileOutputStream(outFile)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while ((bytesRead = in.read(buffer)) != -1) {
                    if (isDownloadCancelled()) {
                        throw new IOException("Download cancelled");
                    }
                    fos.write(buffer, 0, bytesRead);
                    downloadedBytes += bytesRead;
                    notifyDownloadProgress(listener, fileIndex, fileCount,
                            downloadedBytes, totalBytes);
                }
            }
            if (totalBytes >= 0 && downloadedBytes != totalBytes) {
                throw new IOException("ダウンロードが途中で終了しました: " + relativePath
                        + " (" + downloadedBytes + "/" + totalBytes + " bytes)");
            }
            logger.debug("ダウンロード完了: {}", relativePath);
        }
    }

    private static boolean isMediaFileUrl(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed == null) {
            return false;
        }
        List<String> segments = parsed.pathSegments();
        if (segments.isEmpty()) {
            return false;
        }
        String last = segments.get(segments.size() - 1).toLowerCase(Locale.ROOT);
        int dot = last.lastIndexOf('.');
        if (dot < 0 || dot == last.length() - 1) {
            return false;
        }
        String ext = last.substring(dot + 1);
        switch (ext) {
            case "mp3":
            case "m4a":
            case "m4b":
            case "wav":
            case "ogg":
            case "oga":
            case "opus":
            case "aac":
            case "flac":
            case "wma":
                return true;
            default:
                return false;
        }
    }

    /**
     * ダウンロードURLからベースURLを基準にした相対パスを抽出する。
     * 例: baseUrl=https://example.com/storage/book/381/reflow/
     *     url=https://example.com/storage/book/381/reflow/css/style.css
     *     → css/style.css
     */
    private String extractRelativePath(String url, String baseUrl) {
        // ベースURLのパス部分を取得
        if (url.startsWith(baseUrl)) {
            String relative = url.substring(baseUrl.length());
            if (!relative.isEmpty()) {
                return relative;
            }
        }

        // ベースURLと一致しない場合はURLのパスから相対パスを推定
        try {
            HttpUrl httpUrl = HttpUrl.parse(url);
            HttpUrl base = HttpUrl.parse(baseUrl);
            if (httpUrl != null && base != null) {
                List<String> urlSegments = httpUrl.pathSegments();
                List<String> baseSegments = base.pathSegments();

                // 共通部分をスキップして残りを相対パスにする
                int commonLen = 0;
                for (int i = 0; i < Math.min(urlSegments.size(), baseSegments.size()); i++) {
                    if (urlSegments.get(i).equals(baseSegments.get(i))) {
                        commonLen = i + 1;
                    } else {
                        break;
                    }
                }

                if (commonLen > 0 && commonLen < urlSegments.size()) {
                    List<String> relativeParts = urlSegments.subList(commonLen, urlSegments.size());
                    return String.join("/", relativeParts);
                }
            }
        } catch (Exception e) {
            // フォールバック
        }

        // フォールバック: ファイル名のみ
        return extractFileName(url);
    }

    /**
     * URLからファイル名のみを抽出する（フォールバック用）。
     */
    private String extractFileName(String url) {
        try {
            HttpUrl httpUrl = HttpUrl.parse(url);
            if (httpUrl == null) {
                return "unknown";
            }
            List<String> segments = httpUrl.pathSegments();
            if (segments.isEmpty()) {
                return "unknown";
            }
            String last = segments.get(segments.size() - 1);
            return last.isEmpty() ? "index.html" : last;
        } catch (Exception e) {
            return "unknown";
        }
    }

    /**
     * ディレクトリ内のファイルをzipに圧縮する。
     */
    private void createZip(File sourceDir, File zipFile) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipFile))) {
            zipDirectory(sourceDir, sourceDir, zos);
        }
    }

    private void zipDirectory(File rootDir, File currentDir, ZipOutputStream zos) throws IOException {
        File[] files = currentDir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                zipDirectory(rootDir, file, zos);
            } else {
                String entryName = rootDir.toPath().relativize(file.toPath()).toString()
                        .replace("\\", "/");
                zos.putNextEntry(new ZipEntry(entryName));
                try (FileInputStream fis = new FileInputStream(file)) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    while ((bytesRead = fis.read(buffer)) != -1) {
                        zos.write(buffer, 0, bytesRead);
                    }
                }
                zos.closeEntry();
            }
        }
    }

    private void writeStringToFile(File file, String content) throws IOException {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(content.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }

    /**
     * ディレクトリを再帰的に削除する。
     */
    private void deleteDirectory(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    deleteDirectory(file);
                } else {
                    file.delete();
                }
            }
        }
        dir.delete();
    }
}
