package org.androiddaisyreader.sapieconvert;

import okhttp3.Call;
import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.androiddaisyreader.download.DownloadProgressListener;
import org.androiddaisyreader.download.DownloadRetry;
import org.androiddaisyreader.sapieconvert.exception.SapieLibraryException;
import org.androiddaisyreader.sapieconvert.model.Book;
import org.androiddaisyreader.sapieconvert.model.SearchResult;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * サピエ図書館（https://library.sapie.or.jp）にアクセスするためのファサードクラス。
 * ログイン、デイジーデータ検索、ダウンロードの機能を提供する。
 *
 * <p>サピエ図書館の検索・一覧・ダウンロードは {@code /cgi-bin/CN1MN1} 一本のCGIで処理される。
 * レスポンスのHTMLは Shift_JIS で返されるため MS932 でデコードする。</p>
 */
public class SapieLibraryClient implements Closeable {

    private static final Logger logger = LoggerFactory.getLogger(SapieLibraryClient.class);

    private static final String LIBRARY_BASE_URL = "https://library.sapie.or.jp";
    private static final String MEMBER_BASE_URL = "https://member.sapie.or.jp";
    private static final String CN1MN1_URL = LIBRARY_BASE_URL + "/cgi-bin/CN1MN1";
    private static final String LOGIN_URL = MEMBER_BASE_URL + "/login";
    // ダウンロードフォームの送信先URLをMapに格納する際の予約キー。
    static final String FORM_ACTION_KEY = "__action__";

    // ゲストアクセス用の固定パラメータ（付けないと会員ログイン画面に遷移する）
    private static final String GUEST_S00102 = "dy3v$J$XP17";
    private static final String GUEST_S00103 = "UZQHCU46kd";

    // CN1MN1 のアクションコード
    private static final String ACT_LIST = "J01LST11"; // 検索結果一覧
    // 簡易検索（タイトル・著者）の検索種別コード
    private static final String SIMPLE_SEARCH_TYPE = "5";

    private static final int PAGE_SIZE = 50;

    private final String loginId;
    private final String password;
    private final OkHttpClient httpClient;
    private boolean loggedIn;

    /** 実行中の検索 Call（{@link #cancelSearch()} によるキャンセル用）。 */
    private volatile Call currentSearchCall;

    /** 実行中のダウンロード Call（{@link #cancelDownload()} によるキャンセル用）。 */
    private volatile Call currentDownloadCall;
    private volatile boolean downloadInProgress;
    private volatile boolean downloadCancelled;

    public SapieLibraryClient(String loginId, String password) {
        this.loginId = loginId;
        this.password = password;
        this.loggedIn = false;
        this.httpClient = buildHttpClient();
    }

    private OkHttpClient buildHttpClient() {
        CookieJar cookieJar = new CookieJar() {
            private final List<Cookie> cookieStore =
                    Collections.synchronizedList(new ArrayList<>());

            @Override
            public void saveFromResponse(HttpUrl url, List<Cookie> cookies) {
                synchronized (cookieStore) {
                    long now = System.currentTimeMillis();
                    for (Cookie c : cookies) {
                        boolean replaced = cookieStore.removeIf(existing ->
                                existing.name().equals(c.name())
                                        && existing.domain().equals(c.domain())
                                        && existing.path().equals(c.path()));
                        boolean expired = c.expiresAt() < now;
                        if (!expired) {
                            cookieStore.add(c);
                        }
                        logger.debug("Cookie受信: host={}, name={}, domain={}, path={}, hostOnly={}, secure={}, expired={}, replaced={}",
                                url.host(), maskCookieName(c.name()), c.domain(), c.path(),
                                c.hostOnly(), c.secure(), expired, replaced);
                    }
                }
            }

            @Override
            public List<Cookie> loadForRequest(HttpUrl url) {
                List<Cookie> result = new ArrayList<>();
                synchronized (cookieStore) {
                    cookieStore.removeIf(c -> c.expiresAt() < System.currentTimeMillis());
                    for (Cookie c : cookieStore) {
                        if (c.matches(url)) {
                            result.add(c);
                        }
                    }
                }
                if (!result.isEmpty()) {
                    StringBuilder names = new StringBuilder();
                    for (Cookie c : result) {
                        if (names.length() > 0) {
                            names.append(',');
                        }
                        names.append(maskCookieName(c.name()));
                    }
                    logger.debug("Cookie送信: host={}, count={}, names=[{}]",
                            url.host(), result.size(), names);
                }
                return result;
            }
        };

        return new OkHttpClient.Builder()
                .cookieJar(cookieJar)
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(120, TimeUnit.SECONDS)
                // 1回の呼び出し全体の上限。サーバー側のスタール時に長時間待たない。
                .callTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build();
    }

    @Override
    public void close() {
        httpClient.dispatcher().executorService().shutdown();
        httpClient.connectionPool().evictAll();
    }

    /**
     * ダウンロードのキャンセル状態をリセットする。
     * 新しいダウンロード開始前に呼ぶ。
     */
    public void resetDownloadCancellation() {
        downloadCancelled = false;
    }

    /**
     * 実行中のダウンロードをキャンセルする。
     * {@link #download(Map, File, DownloadProgressListener)} は synchronized のため、
     * このメソッドは意図的に synchronized にせず UI スレッドから呼べるようにする。
     */
    public void cancelDownload() {
        downloadCancelled = true;
        Call call = currentDownloadCall;
        if (call != null) {
            call.cancel();
        }
    }

    private boolean isDownloadCancelled() {
        return downloadInProgress && downloadCancelled;
    }

    private void checkDownloadCancelled() throws SapieLibraryException {
        if (isDownloadCancelled()) {
            throw new SapieLibraryException("ダウンロードがキャンセルされました")
                    .withDiagnostic("stage", "download")
                    .withDiagnostic("reason", "cancelled");
        }
    }

    // ========== ログイン処理 ==========

    /**
     * サピエにログインする。
     * {@code POST https://member.sapie.or.jp/login} に uid / password を送信する。
     * ログイン失敗時は SapieLibraryException をスローする。
     *
     * @throws SapieLibraryException ログイン失敗時
     */
    public synchronized void login() throws SapieLibraryException {
        login(LOGIN_URL, newTraceId());
    }

    /**
     * ログインフォームの action URL に ID / パスワードを送信してログインする。
     * ダウンロード中に OpenID の中間ページから遷移してきた場合は
     * {@code /login/endpoint} が action になるため、その URL をそのまま使う。
     *
     * @return ログイン後に最終的に表示されたページの Document
     */
    private synchronized Document login(String loginActionUrl, String traceId)
            throws SapieLibraryException {
        checkDownloadCancelled();
        String safeLoginUrl = safeUrl(loginActionUrl);
        logger.info("サピエ図書館へのログインを開始します: traceId={}, loginId={}, action={}",
                traceId, org.androiddaisyreader.util.LogMask.mask(loginId), safeLoginUrl);

        FormBody formBody = new FormBody.Builder()
                .add("uid", loginId)
                .add("password", password)
                .add("sapie_token", "0")
                .add("commit", "ログイン")
                .build();

        Request request = new Request.Builder()
                .url(loginActionUrl)
                .post(formBody)
                .build();

        Document doc;
        Call call = httpClient.newCall(request);
        if (downloadInProgress) {
            currentDownloadCall = call;
        }
        try (Response response = call.execute()) {
            logger.debug("ログイン応答: traceId={}, HTTP {}, chain={}",
                    traceId, response.code(), describeResponseChain(response));
            if (!response.isSuccessful()) {
                throw new SapieLibraryException("ログインに失敗しました: HTTP " + response.code())
                        .withDiagnostic("stage", "login")
                        .withDiagnostic("traceId", traceId)
                        .withDiagnostic("url", safeLoginUrl)
                        .withDiagnostic("httpStatus", String.valueOf(response.code()));
            }
            ResponseBody body = response.body();
            String html = body != null ? body.string() : "";

            // ログイン失敗時はログインフォーム（uid入力欄）が再表示される
            doc = Jsoup.parse(html);
            logger.debug("ログインページ: traceId={}, page={}, forms={}",
                    traceId, describePage(doc), describeForms(doc));
            Element uidInput = doc.selectFirst("input[name=uid], input#uid");
            if (uidInput != null) {
                throw new SapieLibraryException("ログインに失敗しました: IDまたはパスワードが正しくありません")
                        .withDiagnostic("stage", "login")
                        .withDiagnostic("traceId", traceId)
                        .withDiagnostic("url", safeLoginUrl)
                        .withDiagnostic("pageKind", describePage(doc));
            }
        } catch (IOException e) {
            if (isDownloadCancelled()) {
                throw new SapieLibraryException("ダウンロードがキャンセルされました", e)
                        .withDiagnostic("stage", "login")
                        .withDiagnostic("traceId", traceId)
                        .withDiagnostic("reason", "cancelled");
            }
            throw new SapieLibraryException("ログイン中にネットワークエラーが発生しました", e)
                    .withDiagnostic("stage", "login")
                    .withDiagnostic("traceId", traceId)
                    .withDiagnostic("url", safeLoginUrl)
                    .withDiagnostic("error", e.getClass().getSimpleName());
        } finally {
            if (currentDownloadCall == call) {
                currentDownloadCall = null;
            }
        }

        checkDownloadCancelled();
        loggedIn = true;
        logger.info("ログイン成功: traceId={}, 遷移先={}", traceId, safeText(doc.title(), 80));
        return doc;
    }

    private synchronized void ensureLoggedIn() throws SapieLibraryException {
        if (!loggedIn) {
            login();
        }
    }

    // ========== 検索処理 ==========

    /**
     * デイジーデータを簡易検索（タイトル・著者を1語で検索）する。
     *
     * @param query        検索語（タイトル・著者。空可）
     * @param page         取得ページ（1始まり）
     * @param sessionToken 検索セッショントークン（S00221）。初回は null / 空でよい
     * @param rtnme        RTNTME トークン。初回は null / 空でよい
     * @return 検索結果
     * @throws SapieLibraryException 検索失敗時
     */
    public synchronized SearchResult search(String query, int page,
                                            String sessionToken, String rtnme)
            throws SapieLibraryException {
        logger.info("サピエ図書館を検索します: query={}, page={}", query, page);

        String queryString = buildSearchQuery(query, page, sessionToken, rtnme);
        String url = CN1MN1_URL + "?" + queryString;

        Request request = new Request.Builder().url(url).get().build();
        String html;
        Call call = httpClient.newCall(request);
        currentSearchCall = call;
        try (Response response = call.execute()) {
            if (!response.isSuccessful()) {
                throw new SapieLibraryException("検索に失敗しました: HTTP " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new SapieLibraryException("検索レスポンスが空です");
            }
            html = decodeResponseBody(body);
        } catch (IOException e) {
            if (call.isCanceled()) {
                throw new SapieLibraryException("検索がキャンセルされました", e);
            }
            throw new SapieLibraryException("検索中にネットワークエラーが発生しました", e);
        } finally {
            if (currentSearchCall == call) {
                currentSearchCall = null;
            }
        }

        return parseSearchResult(html, page);
    }

    /**
     * 実行中の検索をキャンセルする。
     *
     * <p>ユーザーが続けて入力した場合など、新しい検索条件を優先するために呼ぶ。
     * {@link #search} は {@code synchronized} だが、キャンセルは別スレッド（UI）から
     * 実行中の呼び出しを中断できる必要があるため、このメソッドは意図的に
     * {@code synchronized} にしていない。</p>
     */
    public void cancelSearch() {
        Call call = currentSearchCall;
        if (call != null) {
            call.cancel();
        }
    }

    private String buildSearchQuery(String query, int page,
                                    String sessionToken, String rtnme) {
        StringBuilder sb = new StringBuilder();
        sb.append("S00101=").append(ACT_LIST);
        sb.append("&S00102=").append(GUEST_S00102);
        sb.append("&S00103=").append(GUEST_S00103);
        sb.append("&S00262=").append(SIMPLE_SEARCH_TYPE);
        if (query != null && !query.trim().isEmpty()) {
            sb.append("&S00261=").append(encodeMs932(query));
        }
        if (page > 1) {
            sb.append("&S00222=").append(page);
        }
        if (sessionToken != null && !sessionToken.isEmpty()) {
            sb.append("&S00221=").append(sessionToken);
        }
        if (rtnme != null && !rtnme.isEmpty()) {
            sb.append("&RTNTME=").append(rtnme);
        }
        return sb.toString();
    }

    /**
     * 検索結果HTMLをパースしてSearchResultに変換する。
     * 一覧テーブル（table.FULL）の各行と、ページング情報を抽出する。
     */
    SearchResult parseSearchResult(String html, int requestedPage) {
        Document doc = Jsoup.parse(html);

        // 該当件数（例: 該当件数：104件）
        int totalCount = 0;
        java.util.regex.Pattern countPattern = java.util.regex.Pattern.compile("(\\d+)\\s*件");
        Elements strongs = doc.select("strong");
        for (Element strong : strongs) {
            java.util.regex.Matcher countMatcher = countPattern.matcher(strong.text());
            if (countMatcher.find()) {
                try {
                    totalCount = Integer.parseInt(countMatcher.group(1));
                } catch (NumberFormatException ignored) {
                }
                break;
            }
        }

        // 図書一覧
        List<Book> books = new ArrayList<>();
        // 新形式の検索結果は行内に form を持たず、ページ共通の FDOWN フォームと
        // onclick="setJ31(no,cd,bibty)" の引数からダウンロード項目を組み立てる。
        Map<String, String> baseDownloadForm = extractBaseDownloadForm(doc);
        Element table = doc.selectFirst("table.FULL");
        if (table != null) {
            for (Element row : table.select("tbody tr")) {
                Elements cells = row.select("td");
                if (cells.size() < 7) {
                    continue;
                }
                String title = "";
                Element titleLink = cells.get(1).selectFirst("a[href]");
                if (titleLink != null) {
                    title = titleLink.text().trim();
                }

                // 各行のダウンロードボタンのフォーム(hidden input 一式)を抽出する。
                // 旧形式の行内フォームに加え、新形式の setJ31(...) にも対応する。
                // フォームの action も含めて保持し、ダウンロード時にそのまま送信する。
                Map<String, String> downloadForm = extractDownloadForm(row, baseDownloadForm);

                // 図書IDはダウンロードフォームの S00224（サーバがダウンロードに使うID）を
                // 正規IDとする。フォームが無い、または S00224 が無い場合は詳細リンク
                // (例: J00DTL14)の S00222 にフォールバックする。
                String titleLinkId = null;
                if (titleLink != null) {
                    titleLinkId = extractQueryParam(titleLink.attr("href"), "S00222");
                }
                String formId = downloadForm.get("S00224");
                String bookId = (formId != null && !formId.isEmpty()) ? formId : titleLinkId;
                if (bookId == null || bookId.isEmpty()) {
                    continue;
                }
                // 取り違え切り分け用: 行ごとの ID マッピングを記録する。
                logger.info("検索行: S00222={}, S00224={}, 採用ID={}, title={}",
                        titleLinkId, formId, bookId, title);
                if (titleLinkId != null && !titleLinkId.equals(bookId)) {
                    logger.warn("図書ID不一致: 詳細リンク S00222={}, フォーム S00224={} → フォームを採用 (title={})",
                            titleLinkId, formId, title);
                }
                String author = cells.get(2).text().trim();
                String type = extractType(cells.get(3));
                String time = cells.get(4).text().trim();
                String publisher = cells.get(5).text().trim();
                String library = cells.get(6).text().trim();
                books.add(new Book(bookId, title, author, type, time, publisher,
                        library, downloadForm));
            }
        }

        // ページングトークン（次ページ取得用）
        String sessionToken = extractInputValue(doc, "S00221");
        String rtnme = extractInputValue(doc, "RTNTME");

        // 次ページ有無: 50件/ページ
        boolean hasNext = requestedPage * PAGE_SIZE < totalCount;

        logger.info("検索結果: {}件（該当 {}件 / {}ページ目）", books.size(), totalCount, requestedPage);
        return new SearchResult(books, totalCount, requestedPage, hasNext, sessionToken, rtnme);
    }

    private String extractType(Element cell) {
        Element br2 = cell.selectFirst("span.BR2");
        if (br2 != null) {
            String text = br2.text().trim();
            if (!text.isEmpty()) {
                return text;
            }
        }
        return cell.text().trim();
    }

    private String extractInputValue(Document doc, String name) {
        Element input = doc.selectFirst("input[name=" + name + "]");
        return input != null ? input.attr("value") : "";
    }

    /**
     * 検索結果の1行から、ダウンロードボタン(「ダウン」submit)を持つフォームの
     * input を全て抽出する。会員セッションでは action=download.aspx(S00101=J31DWN21)、
     * ゲストセッションでは action=CN1MN1(S00101=J01LST31) など、
     * セッション状態によってフォームの内容が変わるため、行のフォームをそのまま保持する。
     *
     * <p>フォームの送信先URLは予約キー {@value #FORM_ACTION_KEY} に解決済み絶対URLとして格納する。</p>
     *
     * @param row テーブルの1行(tr)要素
     * @return input name -> value のマップ（順序保持）。フォームが無ければ空。
     */
    /** 新形式のダウンロードボタン onclick="setJ31(bookId,cd,bibty)"。 */
    private static final Pattern SET_J31_PATTERN = Pattern.compile(
            "setJ31\\s*\\(\\s*([^,)]+?)\\s*,\\s*([^,)]+?)\\s*,\\s*([^,)]+?)\\s*\\)");

    private Map<String, String> extractDownloadForm(Element row,
                                                    Map<String, String> baseDownloadForm) {
        // 旧形式: 行内に「ダウン」submit を含むフォームがある場合。
        // 送信ボタンは input[type=submit] だけでなく button[type=submit] の場合もある
        // （例:「国会からダウン」ボタン）。
        for (Element f : row.select("form")) {
            if (findSubmitElement(f) != null) {
                return extractFormParams(f);
            }
        }

        // 新形式: 行内ボタンの onclick="setJ31(no,cd,bibty)" とページ共通 FDOWN を合成する。
        // サイト側JSの setJ31 と同じく S00202/S00222/S00224/S00215 を設定する。
        for (Element element : row.select("[onclick]")) {
            Matcher matcher = SET_J31_PATTERN.matcher(element.attr("onclick"));
            if (!matcher.find()) {
                continue;
            }
            Map<String, String> params = new LinkedHashMap<>(baseDownloadForm);
            if (!params.containsKey(FORM_ACTION_KEY)) {
                params.put(FORM_ACTION_KEY, CN1MN1_URL);
            }
            String no = unquoteJsArgument(matcher.group(1));
            String cd = unquoteJsArgument(matcher.group(2));
            String bibty = unquoteJsArgument(matcher.group(3));
            params.put("S00202", cd);
            params.put("S00222", no);
            params.put("S00224", no);
            params.put("S00215", bibty);
            return params;
        }
        return new LinkedHashMap<>();
    }

    /**
     * ページ共通のダウンロードフォーム（name=FDOWN）から action と hidden input を取得する。
     */
    private Map<String, String> extractBaseDownloadForm(Document doc) {
        Element base = doc.selectFirst("form[name=FDOWN]");
        if (base == null) {
            return new LinkedHashMap<>();
        }
        return extractFormParams(base);
    }

    private Map<String, String> extractFormParams(Element form) {
        Map<String, String> params = new LinkedHashMap<>();
        if (form == null) {
            return params;
        }
        // action を絶対URLに解決して保持する
        String action = form.attr("action");
        HttpUrl base = HttpUrl.parse(CN1MN1_URL);
        HttpUrl resolved = (base != null && action != null && !action.isEmpty())
                ? base.resolve(action) : base;
        params.put(FORM_ACTION_KEY, resolved != null ? resolved.toString() : CN1MN1_URL);

        for (Element input : form.select("input")) {
            String type = input.attr("type");
            if ("submit".equalsIgnoreCase(type) || "button".equalsIgnoreCase(type)
                    || "image".equalsIgnoreCase(type)) {
                continue;
            }
            String name = input.attr("name");
            if (name == null || name.isEmpty()) {
                continue;
            }
            params.put(name, input.attr("value"));
        }
        return params;
    }

    private String unquoteJsArgument(String value) {
        String result = value == null ? "" : value.trim();
        if (result.length() >= 2) {
            char first = result.charAt(0);
            char last = result.charAt(result.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                result = result.substring(1, result.length() - 1);
            }
        }
        return result;
    }

    /**
     * フォームの送信ボタンを返す。{@code input[type=submit]} だけでなく
     * {@code button[type=submit]}（例:「国会からダウン」ボタン）にも対応する。
     *
     * @param form 対象フォーム
     * @return 送信ボタン要素。無ければ null。
     */
    private Element findSubmitElement(Element form) {
        if (form == null) {
            return null;
        }
        Element submit = form.selectFirst("input[type=submit]");
        if (submit != null) {
            return submit;
        }
        return form.selectFirst("button[type=submit]");
    }

    /**
     * 送信ボタンの表示ラベルを返す（{@code input} は value 属性、{@code button} はテキスト）。
     */
    private String submitLabel(Element submit) {
        if (submit == null) {
            return "";
        }
        if ("button".equalsIgnoreCase(submit.tagName())) {
            return submit.text();
        }
        return submit.attr("value");
    }

    private String extractQueryParam(String url, String name) {
        if (url == null) {
            return null;
        }
        HttpUrl httpUrl = HttpUrl.parse(CN1MN1_URL);
        HttpUrl resolved = httpUrl != null ? httpUrl.resolve(url) : null;
        if (resolved == null) {
            return null;
        }
        return resolved.queryParameter(name);
    }

    // ========== ダウンロード処理 ==========

    /**
     * 検索結果の図書のダウンロードフォーム(download.aspx 用)をPOSTして
     * ファイルをダウンロード・保存する。
     *
     * <p>サピエのダウンロードは、検索結果の各行に埋め込まれた選択情報
     * (onclick=setJ31(no,cd,bibty)) を、ページの FDOWN フォームへ反映して
     * download.aspx にPOSTする。未ログイン時は OpenID ログイン完了後の
     * 認証済み FDOWN フォームへ選択情報を引き継いで再送する。</p>
     *
     * @param downloadForm 検索結果から抽出したダウンロードフォームの hidden input 一式
     * @param outputDir    出力先ディレクトリ
     * @return 保存されたファイル
     * @throws SapieLibraryException ダウンロード失敗時
     */
    public synchronized File download(Map<String, String> downloadForm, File outputDir)
            throws SapieLibraryException {
        resetDownloadCancellation();
        return download(downloadForm, outputDir, null);
    }

    /**
     * 進捗通知付きでダウンロードする。
     *
     * @param downloadForm 検索結果から抽出したダウンロードフォームの hidden input 一式
     * @param outputDir    出力先ディレクトリ
     * @param listener     進捗リスナー（不要な場合は null）
     * @return 保存されたファイル
     * @throws SapieLibraryException ダウンロード失敗時
     */
    public synchronized File download(Map<String, String> downloadForm, File outputDir,
                                      DownloadProgressListener listener)
            throws SapieLibraryException {
        String traceId = newTraceId();
        if (downloadForm == null || downloadForm.isEmpty()) {
            throw failure("ダウンロードフォームが取得できていません。再検索してください。",
                    traceId, 0, null, null);
        }
        downloadInProgress = true;
        try {
            logger.info("ダウンロード開始: traceId={}, bookId={}, form={}",
                    traceId, downloadForm.get("S00224"), describeSelectedFields(downloadForm));
            String bookId = downloadForm.get("S00224");
            SapieLibraryException lastError = null;
            for (int attempt = 1; attempt <= DownloadRetry.DEFAULT_MAX_ATTEMPTS; attempt++) {
                checkDownloadCancelled();
                try {
                    return submitDownloadForm(downloadForm, outputDir, 0, traceId, listener);
                } catch (SapieLibraryException e) {
                    if (isDownloadCancelled()) {
                        throw cancelledDownloadException(e);
                    }
                    lastError = e;
                    if (!isRetryableDownloadFailure(e)
                            || attempt == DownloadRetry.DEFAULT_MAX_ATTEMPTS) {
                        throw e;
                    }
                    logger.warn("ダウンロード失敗、リトライします ({}/{}): bookId={}, status={}",
                            attempt, DownloadRetry.DEFAULT_MAX_ATTEMPTS, bookId,
                            e.getDiagnostics().get("httpStatus"));
                    sleepBeforeDownloadRetry(attempt);
                }
            }
            if (lastError != null) {
                throw lastError;
            }
            throw failure("ダウンロードに失敗しました", traceId, 0, null, null);
        } finally {
            downloadInProgress = false;
            downloadCancelled = false;
            currentDownloadCall = null;
        }
    }

    private SapieLibraryException cancelledDownloadException(Throwable cause) {
        SapieLibraryException exception = new SapieLibraryException("ダウンロードがキャンセルされました", cause)
                .withDiagnostic("stage", "download")
                .withDiagnostic("reason", "cancelled");
        return exception;
    }

    private static boolean isRetryableDownloadFailure(SapieLibraryException e) {
        if (e == null) {
            return false;
        }
        if (e.getCause() instanceof IOException) {
            return true;
        }
        String status = e.getDiagnostics().get("httpStatus");
        if (status != null) {
            try {
                return DownloadRetry.isRetryable(new DownloadRetry.HttpStatusException(
                        Integer.parseInt(status), "HTTP " + status));
            } catch (NumberFormatException ignored) {
                // 数値でなければ再試行対象外
            }
        }
        return false;
    }

    private void sleepBeforeDownloadRetry(int attemptNumber) throws SapieLibraryException {
        long remaining = DownloadRetry.DEFAULT_INITIAL_BACKOFF_MS
                * (1L << Math.min(attemptNumber - 1, 10));
        while (remaining > 0) {
            if (isDownloadCancelled()) {
                throw cancelledDownloadException(null);
            }
            long step = Math.min(100L, remaining);
            try {
                Thread.sleep(step);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw cancelledDownloadException(e);
            }
            remaining -= step;
        }
        if (isDownloadCancelled()) {
            throw cancelledDownloadException(null);
        }
    }

    private static final int MAX_DOWNLOAD_HOPS = 4;

    /**
     * ダウンロードフォームをPOSTする。レスポンスがファイルならそれを保存し、
     * HTML（次のダウンロードフォームを含む中間ページ、またはログイン要求）なら
     * 次のフォームを辿る/ログインして再試行する。
     */
    private File submitDownloadForm(Map<String, String> form, File outputDir, int hop,
                                    String traceId, DownloadProgressListener listener)
            throws SapieLibraryException {
        if (hop > MAX_DOWNLOAD_HOPS) {
            throw failure("ダウンロードの遷移が多すぎます（中断）",
                    traceId, hop, form.get(FORM_ACTION_KEY), null);
        }
        checkDownloadCancelled();

        String actionUrl = form.get(FORM_ACTION_KEY);
        if (actionUrl == null || actionUrl.isEmpty()) {
            actionUrl = CN1MN1_URL;
        }
        String safeActionUrl = safeUrl(actionUrl);
        String bookId = form.containsKey("S00224") ? form.get("S00224") : "download";

        FormBody.Builder builder = new FormBody.Builder();
        for (Map.Entry<String, String> e : form.entrySet()) {
            if (FORM_ACTION_KEY.equals(e.getKey())) {
                continue;
            }
            builder.add(e.getKey(), e.getValue() != null ? e.getValue() : "");
        }

        logger.info("ダウンロードフォーム送信(hop={}): traceId={}, url={}, {}, fields={}",
                hop, traceId, safeActionUrl, describeSelectedFields(form), form.keySet());

        Request request = new Request.Builder()
                .url(actionUrl)
                .header("Referer", CN1MN1_URL)
                .post(builder.build())
                .build();

        Call call = httpClient.newCall(request);
        currentDownloadCall = call;
        checkDownloadCancelled();
        try (Response response = call.execute()) {
            logger.debug("ダウンロード応答詳細: traceId={}, hop={}, HTTP {}, chain={}",
                    traceId, hop, response.code(), describeResponseChain(response));
            if (!response.isSuccessful()) {
                throw failure("ダウンロードに失敗しました: HTTP " + response.code(),
                        traceId, hop, actionUrl,
                        responseDiagnostics(response, null, null));
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw failure("ダウンロードレスポンスが空です", traceId, hop, actionUrl,
                        responseDiagnostics(response, null, null));
            }

            String contentType = response.header("Content-Type", "").toLowerCase(Locale.ROOT);
            String disposition = response.header("Content-Disposition");
            boolean attachment = disposition != null
                    && disposition.toLowerCase(Locale.ROOT).contains("attachment");
            boolean textResponse = contentType.startsWith("text/")
                    || contentType.contains("html")
                    || contentType.contains("json")
                    || contentType.contains("xml");
            boolean downloadable = contentType.contains("zip")
                    || contentType.contains("octet-stream")
                    || contentType.contains("pdf")
                    || contentType.contains("daisy")
                    || (attachment && !textResponse);

            logger.info("ダウンロードレスポンス(hop={}): traceId={}, HTTP {}, Content-Type={}, Content-Disposition={}",
                    hop, traceId, response.code(), contentType, disposition);

            if (downloadable || (contentType.isEmpty() && attachment)) {
                File saved = saveDownloadedFile(body, bookId, response, outputDir, listener);
                try {
                    checkDownloadCancelled();
                } catch (SapieLibraryException e) {
                    saved.delete();
                    throw e;
                }
                String fileType = detectBookType(saved);
                long size = saved.length();
                String name = saved.getName();
                logger.debug("保存ファイル検証: traceId={}, hop={}, name={}, size={}, type={}",
                        traceId, hop, name, size, fileType);
                if (!"UNKNOWN".equals(fileType)) {
                    return saved;
                }
                saved.delete();
                Map<String, String> diag = responseDiagnostics(response, contentType, disposition);
                diag.put("fileName", name);
                diag.put("fileSize", String.valueOf(size));
                diag.put("fileType", fileType);
                throw failure(
                        "ダウンロードされたファイルが図書データではありません: " + name
                                + " (" + size + " bytes)",
                        traceId, hop, actionUrl, diag);
            }

            // HTMLが返った場合: ログイン要求 or 次のダウンロードフォームを含む中間ページ
            String html = decodeResponseBody(body);
            Document doc = Jsoup.parse(html);
            String pageKind = describePage(doc);
            String pageTitle = safeText(doc.title(), 80);
            logger.debug("HTMLレスポンス: traceId={}, hop={}, page={}, title={}, forms={}",
                    traceId, hop, pageKind, pageTitle, describeForms(doc));

            // ログインフォームが返ったらログインして同じフォームを再送信する
            Element loginForm = findLoginForm(doc);
            if (loginForm != null) {
                Map<String, String> diag = responseDiagnostics(response, contentType, disposition);
                diag.put("pageKind", pageKind);
                diag.put("pageTitle", pageTitle);
                if (loggedIn) {
                    throw failure("ログイン済みですがダウンロードにログインが要求されました",
                            traceId, hop, actionUrl, diag);
                }
                logger.info("ダウンロードにログインが必要: traceId={}, hop={}", traceId, hop);
                String loginAction = resolveAction(loginForm, response.request().url());
                logger.debug("ログインフォーム: traceId={}, {}",
                        traceId, describeForm(loginForm));
                try {
                    Document loginPage = login(loginAction, traceId);
                    logger.debug("ログイン後ページ: traceId={}, page={}, forms={}",
                            traceId, describePage(loginPage), describeForms(loginPage));
                    Map<String, String> authenticatedForm =
                            buildAuthenticatedDownloadForm(loginPage, form);
                    if (authenticatedForm != null) {
                        logger.info("ログイン後の認証済みフォームでダウンロードを再開します: traceId={}, action={}, {}",
                                traceId, safeUrl(authenticatedForm.get(FORM_ACTION_KEY)),
                                describeSelectedFields(authenticatedForm));
                        return submitDownloadForm(authenticatedForm, outputDir, hop + 1, traceId, listener);
                    }
                    logger.debug("認証済みFDOWNを取得できず元フォームを再送: traceId={}, hop={}",
                            traceId, hop);
                    return submitDownloadForm(form, outputDir, hop + 1, traceId, listener);
                } catch (SapieLibraryException e) {
                    e.withDiagnostic("stage", "login")
                            .withDiagnostic("traceId", traceId)
                            .withDiagnostic("loginAction", safeUrl(loginAction));
                    throw e;
                }
            }

            // 次のダウンロードフォーム（「ダウン」submit を持つフォーム）を探して辿る
            // ログイン済みセッションでは CN1MN1 への再送後に認証済み FDOWN
            // (action=download.aspx) が返るが、図書の選択項目(S00224等)は空になる。
            // 元のフォームから選択項目を引き継いで送信する。
            Map<String, String> nextForm = buildAuthenticatedDownloadForm(doc, form);
            if (nextForm == null) {
                nextForm = extractFormFromDoc(doc);
            }
            if (!nextForm.isEmpty()) {
                logger.info("中間ページから次のダウンロードフォームを取得(hop={}): traceId={}, action={}, {}, fields={}",
                        hop, traceId, safeUrl(nextForm.get(FORM_ACTION_KEY)),
                        describeSelectedFields(nextForm), nextForm.keySet());
                return submitDownloadForm(nextForm, outputDir, hop + 1, traceId, listener);
            }

            // それ以外はエラー
            String serverMessage = extractErrorMessage(doc);
            String htmlSummary = summarizeHtml(doc);
            Map<String, String> diag = responseDiagnostics(response, contentType, disposition);
            diag.put("pageKind", pageKind);
            diag.put("pageTitle", pageTitle);
            if (serverMessage != null && !serverMessage.isEmpty()) {
                diag.put("serverMessage", safeText(serverMessage, 160));
            }
            logger.error("ダウンロード失敗(hop={}): traceId={}, HTTP {}, CT={}, CD={}, page={}, 本文抜粋: {}",
                    hop, traceId, response.code(), contentType, disposition, pageKind, htmlSummary);
            String summary = "[hop=" + hop + ", HTTP " + response.code() + ", CT=" + contentType
                    + ", CD=" + disposition + "] 本文抜粋: " + htmlSummary;
            if (serverMessage != null && !serverMessage.isEmpty()) {
                throw failure("ダウンロードに失敗しました: " + serverMessage + " / " + summary,
                        traceId, hop, actionUrl, diag);
            }
            throw failure(
                    "ダウンロードに失敗しました（ファイルを取得できません） / " + summary,
                    traceId, hop, actionUrl, diag);
        } catch (IOException e) {
            if (isDownloadCancelled()) {
                throw new SapieLibraryException("ダウンロードがキャンセルされました", e)
                        .withDiagnostic("stage", "download")
                        .withDiagnostic("traceId", traceId)
                        .withDiagnostic("hop", String.valueOf(hop))
                        .withDiagnostic("reason", "cancelled");
            }
            Map<String, String> diag = new LinkedHashMap<>();
            diag.put("error", e.getClass().getSimpleName());
            throw failure("ダウンロード中にネットワークエラーが発生しました", e,
                    traceId, hop, actionUrl, diag);
        } finally {
            if (currentDownloadCall == call) {
                currentDownloadCall = null;
            }
        }
    }

    /**
     * ログイン後または認証済み中間ページに含まれる FDOWN フォームへ、
     * 元のフォームで選択した図書の選択項目を引き継いで返す。
     * 適切なフォームが無ければ null。
     */
    Map<String, String> buildAuthenticatedDownloadForm(Document page,
                                                       Map<String, String> originalForm) {
        if (page == null || originalForm == null) {
            return null;
        }
        Element fdown = page.selectFirst("form[name=FDOWN]");
        if (fdown == null) {
            return null;
        }
        String action = fdown.attr("action");
        if (action == null
                || !action.toLowerCase(Locale.ROOT).contains("download")) {
            return null;
        }
        Map<String, String> params = extractFormParams(fdown);
        if (!params.containsKey("S00102") || !params.containsKey("RTNTME")) {
            return null;
        }
        for (String key : new String[]{"S00202", "S00215", "S00222", "S00224"}) {
            String value = originalForm.get(key);
            if (value != null) {
                params.put(key, value);
            }
        }
        if (params.get("S00224") == null || params.get("S00224").isEmpty()) {
            return null;
        }
        return params;
    }

    /**
     * ログインID入力欄を含むログインフォームを返す。無ければ null。
     */
    private Element findLoginForm(Document doc) {
        if (doc == null) {
            return null;
        }
        for (Element form : doc.select("form")) {
            if (form.selectFirst("input[name=uid], input#uid") != null) {
                return form;
            }
        }
        return null;
    }

    /**
     * フォームの action 属性をレスポンスURL基準で絶対URLに解決する。
     * action が無ければ基準URLを返す。
     */
    private String resolveAction(Element form, HttpUrl baseUrl) {
        HttpUrl fallback = baseUrl != null ? baseUrl : HttpUrl.parse(LOGIN_URL);
        if (form == null) {
            return fallback != null ? fallback.toString() : LOGIN_URL;
        }
        String action = form.attr("action");
        if (action == null || action.isEmpty()) {
            return fallback != null ? fallback.toString() : LOGIN_URL;
        }
        HttpUrl resolved = fallback != null ? fallback.resolve(action) : HttpUrl.parse(action);
        return resolved != null ? resolved.toString() : action;
    }

    /**
     * 任意のDocumentから「ダウン」submit を持つフォームを1つ抽出する。
     * 中間ページ上のダウンロードフォーム追跡に使う。
     */
    Map<String, String> extractFormFromDoc(Document doc) {
        Map<String, String> params = new LinkedHashMap<>();
        Element form = null;
        // 認証後の中間ページには、submit要素を持たない自動送信フォーム
        // (action=https://cntdwn.sapie.or.jp/download/download.aspx) が含まれる。
        // 「検索結果ダウンロード」等の別フォームより先に、action が download の
        // フォームを必ず優先する。
        for (Element f : doc.select("form")) {
            String action = f.attr("action");
            if (action != null && action.toLowerCase(Locale.ROOT).contains("download")) {
                form = f;
                break;
            }
        }
        if (form == null) {
            for (Element f : doc.select("form")) {
                Element submit = findSubmitElement(f);
                if (submit != null) {
                    // submit値が「ダウン」のフォームを優先する
                    String submitVal = submitLabel(submit);
                    if (submitVal != null && submitVal.contains("ダウン")) {
                        form = f;
                        break;
                    }
                    if (form == null) {
                        form = f; // フォールバック
                    }
                }
            }
        }
        if (form == null) {
            return params;
        }
        String action = form.attr("action");
        HttpUrl base = HttpUrl.parse(CN1MN1_URL);
        HttpUrl resolved = (base != null && action != null && !action.isEmpty())
                ? base.resolve(action) : base;
        params.put(FORM_ACTION_KEY, resolved != null ? resolved.toString() : CN1MN1_URL);
        for (Element input : form.select("input")) {
            String type = input.attr("type");
            if ("submit".equalsIgnoreCase(type) || "button".equalsIgnoreCase(type)
                    || "image".equalsIgnoreCase(type)) {
                continue;
            }
            String name = input.attr("name");
            if (name == null || name.isEmpty()) {
                continue;
            }
            params.put(name, input.attr("value"));
        }
        return params;
    }

    /**
     * ダウンロード結果が実際に図書アーカイブ(ZIP/EPUB)またはPDFかを先頭マジックで確認する。
     * ログイン画面HTMLや検索結果テキストを図書として保存・成功表示しないための防御。
     */
    static boolean isBookFile(File file) {
        return !"UNKNOWN".equals(detectBookType(file));
    }

    /**
     * 先頭マジックから図書ファイル種別を判定する。ログ用に種別名を返す。
     */
    static String detectBookType(File file) {
        if (file == null || !file.exists() || file.length() < 4) {
            return "UNKNOWN";
        }
        try (InputStream in = new FileInputStream(file)) {
            byte[] header = new byte[4];
            int read = in.read(header);
            if (read < 4) {
                return "UNKNOWN";
            }
            // ZIP / EPUB
            if (header[0] == 'P' && header[1] == 'K'
                    && ((header[2] == 3 && header[3] == 4)
                    || (header[2] == 5 && header[3] == 6)
                    || (header[2] == 7 && header[3] == 8))) {
                return "ZIP";
            }
            // PDF
            if (header[0] == '%' && header[1] == 'P'
                    && header[2] == 'D' && header[3] == 'F') {
                return "PDF";
            }
            return "UNKNOWN";
        } catch (IOException e) {
            return "UNKNOWN";
        }
    }

    File saveDownloadedFile(ResponseBody body, String bookId, Response response,
                            File outputDir, DownloadProgressListener listener)
            throws IOException, SapieLibraryException {
        checkDownloadCancelled();
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            throw new SapieLibraryException("出力ディレクトリを作成できません: " + outputDir);
        }

        String fileName = extractFileName(response, bookId);
        File outFile = new File(outputDir, fileName);

        long totalBytes = body.contentLength();
        long downloadedBytes = 0;
        if (listener != null) {
            listener.onProgress(1, 1, 0, totalBytes);
        }
        try (InputStream in = body.byteStream();
             FileOutputStream out = new FileOutputStream(outFile)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                checkDownloadCancelled();
                out.write(buffer, 0, read);
                downloadedBytes += read;
                if (listener != null) {
                    listener.onProgress(1, 1, downloadedBytes, totalBytes);
                }
            }
        } catch (IOException | SapieLibraryException e) {
            outFile.delete();
            throw e;
        }
        try {
            checkDownloadCancelled();
        } catch (SapieLibraryException e) {
            outFile.delete();
            throw e;
        }
        logger.info("ダウンロード完了: {}", outFile.getAbsolutePath());
        return outFile;
    }

    private String extractFileName(Response response, String bookId) {
        String disposition = response.header("Content-Disposition");
        if (disposition != null) {
            // filename="xxx.zip" または filename*=UTF-8''xxx に対応
            String lower = disposition.toLowerCase();
            int idx = lower.indexOf("filename=");
            if (idx >= 0) {
                String value = disposition.substring(idx + "filename=".length()).trim();
                if (value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length() - 1);
                }
                if (value.contains("''")) {
                    value = value.substring(value.indexOf("''") + 2);
                }
                if (!value.isEmpty()) {
                    return value;
                }
            }
        }
        return bookId + ".zip";
    }

    // ========== 内部ヘルパー ==========

    private static String newTraceId() {
        return UUID.randomUUID().toString().substring(0, 8);
    }

    /**
     * クエリ文字列を除いたURLを返す（トークン・検索語をログへ出さない）。
     */
    static String safeUrl(String url) {
        if (url == null) {
            return "";
        }
        HttpUrl parsed = HttpUrl.parse(url);
        if (parsed != null) {
            return safeUrl(parsed);
        }
        int query = url.indexOf('?');
        return query >= 0 ? url.substring(0, query) : url;
    }

    private static String safeUrl(HttpUrl url) {
        if (url == null) {
            return "";
        }
        return url.scheme() + "://" + url.host() + url.encodedPath();
    }

    /**
     * セッショントークンを含む可能性がある動的Cookie名をマスクする。
     */
    static String maskCookieName(String name) {
        if (name == null) {
            return "";
        }
        if (name.startsWith("sapie_auth.")) {
            return "sapie_auth.*";
        }
        return name;
    }

    private static String safeText(String text, int maxLength) {
        if (text == null) {
            return "";
        }
        String normalized = text.replaceAll("\\s+", " ").trim();
        if (normalized.length() <= maxLength) {
            return normalized;
        }
        return normalized.substring(0, maxLength) + "...";
    }

    /**
     * ダウンロードフォームの非機微な選択項目だけをログ用に要約する。
     * セッショントークン(S00102/S00103/S00221/RTNTME等)は含めない。
     */
    static String describeSelectedFields(Map<String, String> form) {
        if (form == null || form.isEmpty()) {
            return "selection=none";
        }
        String[] keys = {"S00101", "S00202", "S00212", "S00215", "S00222", "S00224", "S00263"};
        StringBuilder sb = new StringBuilder();
        for (String key : keys) {
            if (form.containsKey(key)) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(key).append('=').append(safeText(form.get(key), 80));
            }
        }
        return sb.length() > 0 ? sb.toString() : "selection=none";
    }

    private static String describeResponseChain(Response response) {
        List<String> chain = new ArrayList<>();
        for (Response r = response; r != null; r = r.priorResponse()) {
            chain.add(0, r.code() + " " + safeUrl(r.request().url()));
        }
        return String.join(" -> ", chain);
    }

    private String describePage(Document doc) {
        if (doc == null) {
            return "null";
        }
        if (findLoginForm(doc) != null) {
            return "login";
        }
        boolean search = doc.selectFirst("table.FULL") != null;
        Element fdown = doc.selectFirst("form[name=FDOWN]");
        boolean download = fdown != null
                && fdown.attr("action").toLowerCase(Locale.ROOT).contains("download");
        if (search && download) {
            return "search-results+download-form";
        }
        if (search) {
            return "search-results";
        }
        if (download) {
            return "download-form";
        }
        if (extractErrorMessage(doc) != null) {
            return "error-page";
        }
        return "html";
    }

    /**
     * フォームの action / name / 入力欄の名前だけを出力する（値は出さない）。
     */
    private String describeForm(Element form) {
        if (form == null) {
            return "form=null";
        }
        StringBuilder names = new StringBuilder();
        for (Element field : form.select("input,button,select,textarea")) {
            String name = field.attr("name");
            if (name.isEmpty()) {
                continue;
            }
            if (names.length() > 0) {
                names.append(',');
            }
            names.append(name);
        }
        return "action=" + safeUrl(form.attr("action"))
                + ", name=" + form.attr("name")
                + ", fields=[" + names + "]";
    }

    private String describeForms(Document doc) {
        if (doc == null) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[");
        int count = 0;
        for (Element form : doc.select("form")) {
            if (count >= 6) {
                sb.append(", ...");
                break;
            }
            if (count > 0) {
                sb.append("; ");
            }
            sb.append(describeForm(form));
            count++;
        }
        return sb.append(']').toString();
    }

    private static Map<String, String> responseDiagnostics(Response response,
                                                           String contentType,
                                                           String disposition) {
        Map<String, String> diag = new LinkedHashMap<>();
        if (response != null) {
            diag.put("httpStatus", String.valueOf(response.code()));
            diag.put("finalUrl", safeUrl(response.request().url()));
        }
        if (contentType != null) {
            diag.put("contentType", contentType);
        }
        if (disposition != null) {
            diag.put("contentDisposition", safeText(disposition, 160));
        }
        return diag;
    }

    private static SapieLibraryException failure(String message, String traceId, int hop,
                                                 String actionUrl,
                                                 Map<String, String> extras) {
        SapieLibraryException ex = new SapieLibraryException(message);
        populateFailureDiagnostics(ex, traceId, hop, actionUrl, extras);
        return ex;
    }

    private static SapieLibraryException failure(String message, Throwable cause,
                                                 String traceId, int hop,
                                                 String actionUrl,
                                                 Map<String, String> extras) {
        SapieLibraryException ex = new SapieLibraryException(message, cause);
        populateFailureDiagnostics(ex, traceId, hop, actionUrl, extras);
        return ex;
    }

    private static void populateFailureDiagnostics(SapieLibraryException ex,
                                                   String traceId, int hop,
                                                   String actionUrl,
                                                   Map<String, String> extras) {
        ex.withDiagnostic("stage", "download")
                .withDiagnostic("traceId", traceId)
                .withDiagnostic("hop", String.valueOf(hop))
                .withDiagnostic("url", safeUrl(actionUrl));
        if (extras != null) {
            for (Map.Entry<String, String> entry : extras.entrySet()) {
                ex.withDiagnostic(entry.getKey(), entry.getValue());
            }
        }
    }

    /**
     * サピエのエラーHTMLからメッセージらしきテキストを抽出する。
     * よくあるパターン（font color=red、class=error、em、strong 等）を順に探す。
     */
    private String extractErrorMessage(Document doc) {
        String[] selectors = {
                "font[color=red]", "font[color=#ff0000]",
                ".error", ".err", ".message", ".msg",
                "em", "p.caution"
        };
        for (String sel : selectors) {
            Element el = doc.selectFirst(sel);
            if (el != null) {
                String text = el.text().trim();
                if (!text.isEmpty()) {
                    return text;
                }
            }
        }
        // 「ダウンロード」「エラー」「できません」等を含む行を探す
        for (Element el : doc.select("td, p, div, span")) {
            String text = el.ownText().trim();
            if (!text.isEmpty() && text.length() <= 120
                    && (text.contains("エラー") || text.contains("できません")
                        || text.contains("ありません") || text.contains("失敗"))) {
                return text;
            }
        }
        return null;
    }

    /**
     * HTML本文を短く要約してログ出力用に整形する（最大500文字）。
     */
    private String summarizeHtml(Document doc) {
        String text = doc.body() != null ? doc.body().text() : doc.text();
        text = text.replaceAll("\\s+", " ").trim();
        return text.length() > 500 ? text.substring(0, 500) + "..." : text;
    }

    /**
     * レスポンスボディをShift_JIS(MS932)でデコードする。
     * 図書館ページはShift_JISで返される。
     */
    private String decodeResponseBody(ResponseBody body) throws IOException {
        byte[] bytes = body.bytes();
        return new String(bytes, "MS932");
    }

    /**
     * 文字列をShift_JISバイト列でURLエンコードする。
     * サピエ図書館の検索CGIはShift_JISのクエリパラメータを期待する。
     */
    private String encodeMs932(String value) {
        try {
            return URLEncoder.encode(value, "MS932");
        } catch (UnsupportedEncodingException e) {
            // MS932 は常に利用可能だが、念のためUTF-8にフォールバック
            try {
                return URLEncoder.encode(value, "UTF-8");
            } catch (UnsupportedEncodingException ex) {
                return value;
            }
        }
    }
}
