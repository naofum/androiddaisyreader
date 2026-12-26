package org.androiddaisyreader.mykohoconvert;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.androiddaisyreader.download.DownloadProgressListener;
import org.androiddaisyreader.download.DownloadRetry;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Cleaner;
import org.jsoup.safety.Safelist;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.NodeList;

import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * マイ広報紙（https://mykoho.jp）にアクセスして自治体一覧と各自治体の広報情報を収集するクライアント。
 *
 * <p>自治体一覧・最新号・記事本文・本文画像・任意の音声を取得し、
 * テキスト（必要に応じて音声メディアオーバーレイ付き）のEPUB3を生成する。</p>
 */
public class MyKohoClient implements Closeable {

    private static final String BASE_URL = "https://mykoho.jp";
    private static final String LIST_URL = BASE_URL + "/lg";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                    + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36";

    private static final Pattern LG_PATH_PATTERN = Pattern.compile("/lg/(\\d+)/(\\d+)");
    private static final Pattern KOHO_PATH_PATTERN = Pattern.compile("/koho/(\\d+)/(\\d+)");
    private static final Pattern ARTICLE_PATH_PATTERN = Pattern.compile("/article/(\\d{6})/(\\d+)/(\\d+)");

    private static final int MAX_ISSUE_PAGES = 100;
    private static final int MAX_ARTICLES = 500;

    private final OkHttpClient httpClient;
    private final long delayMillis;
    private final String baseUrl;
    private final String listUrl;
    private final Pattern lgUrlPattern;
    private final Pattern kohoUrlPattern;
    private final Pattern kohoPageUrlPattern;
    private final Pattern articleUrlPattern;

    /**
     * デフォルトのHTTPクライアントでクライアントを構築する。
     * リクエスト間隔は500msに設定される。
     */
    public MyKohoClient() {
        this(new OkHttpClient.Builder()
                .connectTimeout(30, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .followRedirects(true)
                .build(), 500);
    }

    /**
     * クライアントを構築する。
     *
     * @param httpClient  使用するHTTPクライアント
     * @param delayMillis 各リクエスト間の待機時間（ミリ秒）。0以下の場合は待機しない
     */
    public MyKohoClient(OkHttpClient httpClient, long delayMillis) {
        this(httpClient, delayMillis, BASE_URL);
    }

    /**
     * 接続先ベースURLを指定するテスト用コンストラクタ。
     */
    public MyKohoClient(OkHttpClient httpClient, long delayMillis, String baseUrl) {
        this.httpClient = httpClient;
        this.delayMillis = delayMillis;
        String normalizedBase = baseUrl != null && baseUrl.endsWith("/")
                ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.baseUrl = normalizedBase != null ? normalizedBase : BASE_URL;
        this.listUrl = this.baseUrl + "/lg";
        String quoted = Pattern.quote(this.baseUrl);
        this.lgUrlPattern = Pattern.compile("^" + quoted + "/lg/(\\d{6})/(\\d+)/?$");
        this.kohoUrlPattern = Pattern.compile("^" + quoted + "/koho/(\\d{6})/(\\d+)/?$");
        this.kohoPageUrlPattern =
                Pattern.compile("^" + quoted + "/koho/(\\d{6})/(\\d+)/page/(\\d+)/?$");
        this.articleUrlPattern =
                Pattern.compile("^" + quoted + "/article/(\\d{6})/(\\d+)/(\\d+)/?$");
    }

    // ========== HTML取得 ==========

    /**
     * 指定URLのHTMLを取得して文字列で返す。
     */
    public String fetchHtml(String url) throws IOException {
        return fetchHtml(url, DownloadRetry.NEVER_CANCELLED);
    }

    /**
     * 指定URLのHTMLを再試行付きで取得する。
     */
    public String fetchHtml(String url, DownloadRetry.CancellationCheck cancellation) throws IOException {
        DownloadRetry.CancellationCheck check =
                cancellation != null ? cancellation : DownloadRetry.NEVER_CANCELLED;
        return DownloadRetry.execute(safeLabel(url), () -> fetchHtmlOnce(url), check);
    }

    private String fetchHtmlOnce(String url) throws IOException {
        Request request = new Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build();
        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new DownloadRetry.HttpStatusException(response.code(),
                        "Failed to fetch " + safeLabel(url) + ": HTTP " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new IOException("Empty response body: " + safeLabel(url));
            }
            return body.string();
        }
    }

    // ========== 自治体一覧 ==========

    /**
     * 自治体一覧ページを取得して、市区町村の一覧を返す。
     */
    public List<MyKohoInfo> fetchMunicipalities() throws IOException {
        String html = fetchHtml(listUrl);
        List<MyKohoInfo> result = parseMunicipalities(html);
        if (result.isEmpty()) {
            throw new IOException("マイ広報紙の自治体一覧を取得できませんでした");
        }
        return result;
    }

    /**
     * 自治体一覧ページのHTMLをパースして、市区町村の一覧を返す。
     *
     * <p>「全国その他」セクション（総務省など）は自治体一覧から除外する。
     * リンクは https://mykoho.jp/lg/{6桁}/{マイ広報紙コード} のみ採用する。</p>
     */
    List<MyKohoInfo> parseMunicipalities(String html) {
        Document doc = Jsoup.parse(html, listUrl);
        List<MyKohoInfo> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (Element details : doc.select("details.areaBox-Item")) {
            if (details.closest("section#others") != null) {
                continue;
            }
            String prefecture = "";
            Element summary = details.selectFirst("summary.areaBox-Item_Title");
            if (summary != null) {
                prefecture = summary.text().trim();
            }

            for (Element a : details.select("a.areaList-Item_Link[href]")) {
                String url = a.absUrl("href");
                Matcher matcher = lgUrlPattern.matcher(url);
                if (!matcher.matches()) {
                    continue;
                }
                String lgCode = matcher.group(1);
                String myKohoCode = matcher.group(2);
                String name = a.text().trim();
                if (name.isEmpty()) {
                    continue;
                }
                if (!seen.add(lgCode + "/" + myKohoCode)) {
                    continue;
                }
                result.add(new MyKohoInfo(prefecture, name, lgCode, myKohoCode, url));
            }
        }
        return result;
    }

    /**
     * municipalities.xml形式のInputStreamをパースして、市区町村の一覧を返す。
     */
    public static List<MyKohoInfo> parseMunicipalitiesXml(InputStream inputStream) throws IOException {
        List<MyKohoInfo> result = new ArrayList<>();
        try {
            DocumentBuilderFactory dbFactory = DocumentBuilderFactory.newInstance();
            try {
                dbFactory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            } catch (Exception ignored) {}
            try {
                dbFactory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            } catch (Exception ignored) {}
            try {
                dbFactory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            } catch (Exception ignored) {}
            try {
                dbFactory.setXIncludeAware(false);
            } catch (Exception ignored) {}
            dbFactory.setExpandEntityReferences(false);

            DocumentBuilder dBuilder = dbFactory.newDocumentBuilder();
            org.w3c.dom.Document doc = dBuilder.parse(inputStream);
            doc.getDocumentElement().normalize();

            NodeList municipalityNodes = doc.getElementsByTagName("municipality");
            for (int i = 0; i < municipalityNodes.getLength(); i++) {
                org.w3c.dom.Element elem = (org.w3c.dom.Element) municipalityNodes.item(i);
                String name = getElementText(elem, "name");
                String code = getElementText(elem, "code");
                String issueId = getElementText(elem, "issueId");
                String uri = getElementText(elem, "uri");
                if (name.isEmpty() || code.isEmpty()) {
                    continue;
                }
                String lgUrl = uri.isEmpty()
                        ? "mykoho://" + code + "/" + issueId
                        : uri;
                result.add(new MyKohoInfo(
                        "",
                        name,
                        code,
                        issueId,
                        lgUrl
                ));
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("municipalities.xml のパースに失敗しました", e);
        }
        return result;
    }

    private static String getElementText(org.w3c.dom.Element parent, String tagName) {
        NodeList nodes = parent.getElementsByTagName(tagName);
        if (nodes.getLength() == 0) {
            return "";
        }
        org.w3c.dom.Element elem = (org.w3c.dom.Element) nodes.item(0);
        return elem.getTextContent() != null ? elem.getTextContent().trim() : "";
    }

    // ========== 既存の検査用メソッド（MyKohoScraper等向け） ==========

    public MyKohoInfo inspectMunicipality(MyKohoInfo info) throws IOException {
        String html = fetchHtml(info.getLgUrl());
        sleep();
        String kohoUrl = findKohoUrl(html);
        if (kohoUrl == null || kohoUrl.isEmpty()) {
            return info;
        }
        String kohoCode = extractKohoCode(kohoUrl);
        return info.withKoho(kohoCode, kohoUrl);
    }

    public MyKohoInfo inspectLatestIssue(MyKohoInfo info) throws IOException {
        if (info.getKohoUrl() == null || info.getKohoUrl().isEmpty()) {
            return info;
        }
        String html = fetchHtml(info.getKohoUrl());
        sleep();
        return info.withMedia(findPdfUrl(html), findAudioUrl(html));
    }

    String findKohoUrl(String html) {
        Document doc = Jsoup.parse(html);
        Element more = doc.selectFirst("article.content div.jichitaiPosts-More");
        if (more == null) {
            more = doc.selectFirst("div.jichitaiPosts-More");
        }
        if (more == null) {
            return null;
        }
        Element a = more.selectFirst("a.btn-primary.btn-arrow-white, a[href]");
        return a == null ? null : a.absUrl("href");
    }

    public String findPdfUrl(String html) {
        Document doc = Jsoup.parse(html);
        Element btn = doc.selectFirst("div.kohoHeader-Btn");
        if (btn == null) {
            return null;
        }
        Element a = btn.selectFirst("a.btn-thin-primary.btn-arrow-white");
        return a == null ? null : a.absUrl("href");
    }

    String findAudioUrl(String html) {
        Document doc = Jsoup.parse(html);
        Element audio = doc.selectFirst("audio#audio_player");
        if (audio == null) {
            return null;
        }
        String src = audio.attr("src");
        return src == null || src.isEmpty() ? null : src;
    }

    String extractKohoCode(String kohoUrl) {
        Matcher matcher = KOHO_PATH_PATTERN.matcher(kohoUrl);
        return matcher.find() ? matcher.group(2) : null;
    }

    // ========== 最新号・記事一覧取得 ==========

    /**
     * 自治体ページから最新号を取得し、全記事URLを収集する。
     */
    public MyKohoIssue fetchLatestIssue(String lgCode, String myKohoCode) throws IOException {
        return fetchLatestIssue(lgCode, myKohoCode, DownloadRetry.NEVER_CANCELLED);
    }

    public MyKohoIssue fetchLatestIssue(String lgCode, String myKohoCode,
                                        DownloadRetry.CancellationCheck cancellation)
            throws IOException {
        DownloadRetry.CancellationCheck cancel =
                cancellation != null ? cancellation : DownloadRetry.NEVER_CANCELLED;
        if (lgCode == null || !lgCode.matches("\\d{6}") || myKohoCode == null
                || !myKohoCode.matches("\\d+")) {
            throw new IOException("マイ広報紙のコードが不正です: " + lgCode + "/" + myKohoCode);
        }

        String lgUrl = baseUrl + "/lg/" + lgCode + "/" + myKohoCode;
        String lgHtml = fetchHtml(lgUrl, cancel);
        delay(cancel);

        String kohoUrl = findKohoUrl(lgHtml);
        if (kohoUrl == null || kohoUrl.isEmpty()) {
            throw new IOException("最新号記事一覧URLが見つかりません: " + safeLabel(lgUrl));
        }
        Matcher kohoMatcher = kohoUrlPattern.matcher(kohoUrl);
        if (!kohoMatcher.matches() || !lgCode.equals(kohoMatcher.group(1))) {
            throw new IOException("最新号URLが不正です: " + safeLabel(kohoUrl));
        }
        String kohoCode = kohoMatcher.group(2);

        IssuePage firstPage = parseIssuePage(kohoUrl, cancellation);
        String title = firstPage.title;
        String date = firstPage.publishedDate;
        String municipalityName = firstPage.municipalityName;

        List<String> articleUrls = new ArrayList<>(firstPage.articleUrls);
        Set<String> seenArticles = new LinkedHashSet<>(articleUrls);

        TreeMap<Integer, String> pendingPages = new TreeMap<>(firstPage.paginationUrls);
        Set<Integer> visitedPages = new HashSet<>();
        visitedPages.add(1);

        while (!pendingPages.isEmpty() && visitedPages.size() < MAX_ISSUE_PAGES) {
            Map.Entry<Integer, String> entry = pendingPages.pollFirstEntry();
            int pageNumber = entry.getKey();
            if (!visitedPages.add(pageNumber)) {
                continue;
            }
            String pageUrl = entry.getValue();
            IssuePage page = parseIssuePage(pageUrl, cancellation);
            for (String articleUrl : page.articleUrls) {
                if (seenArticles.add(articleUrl)) {
                    articleUrls.add(articleUrl);
                }
            }
            for (Map.Entry<Integer, String> next : page.paginationUrls.entrySet()) {
                if (!visitedPages.contains(next.getKey())) {
                    pendingPages.put(next.getKey(), next.getValue());
                }
            }
        }

        if (articleUrls.isEmpty()) {
            // 一覧ページの構造が変わった場合のフォールバック:
            // 自治体ページの新着記事1件目から「次の記事」リンクを同一号内で辿る。
            String fallbackFirst = findFirstArticleUrl(lgHtml, lgCode, kohoCode);
            if (fallbackFirst != null) {
                articleUrls = collectArticlesByPostNav(fallbackFirst, lgCode, kohoCode, cancel);
            }
        }
        if (articleUrls.isEmpty()) {
            throw new IOException("記事一覧を取得できませんでした: " + safeLabel(kohoUrl));
        }

        return new MyKohoIssue(lgCode, myKohoCode, kohoCode, kohoUrl,
                title, date, municipalityName, articleUrls);
    }

    private IssuePage parseIssuePage(String pageUrl, DownloadRetry.CancellationCheck cancellation)
            throws IOException {
        String html = fetchHtml(pageUrl, cancellation);
        delay(cancellation);

        Document doc = Jsoup.parse(html, pageUrl);
        Element content = doc.selectFirst("article.content");
        Element root = content != null ? content : doc;

        IssuePage page = new IssuePage();
        page.title = extractIssueTitle(root);
        page.publishedDate = extractIssueDate(root);
        page.municipalityName = extractMunicipalityName(root);

        Matcher pageMatcher = kohoPageUrlPattern.matcher(pageUrl);
        String lgCode = "";
        String kohoCode = "";
        if (pageMatcher.matches()) {
            lgCode = pageMatcher.group(1);
            kohoCode = pageMatcher.group(2);
        } else {
            Matcher issueMatcher = kohoUrlPattern.matcher(pageUrl);
            if (issueMatcher.matches()) {
                lgCode = issueMatcher.group(1);
                kohoCode = issueMatcher.group(2);
            }
        }

        for (Element a : root.select("ul.kohoPost-Items > li.kohoPost-Item > a.kohoPost-Item_Link[href]")) {
            if (a.closest("aside.relatedPosts") != null) {
                continue;
            }
            String url = a.absUrl("href");
            Matcher m = articleUrlPattern.matcher(url);
            if (!m.matches()) {
                continue;
            }
            if (!lgCode.isEmpty() && !lgCode.equals(m.group(1))) {
                continue;
            }
            if (!kohoCode.isEmpty() && !kohoCode.equals(m.group(2))) {
                continue;
            }
            page.articleUrls.add(url);
        }

        for (Element a : doc.select("ul.pagination-Items a[href]")) {
            String url = a.absUrl("href");
            Matcher m = kohoPageUrlPattern.matcher(url);
            if (!m.matches() || !lgCode.equals(m.group(1)) || !kohoCode.equals(m.group(2))) {
                continue;
            }
            try {
                int pageNumber = Integer.parseInt(m.group(3));
                if (pageNumber > 0 && pageNumber <= MAX_ISSUE_PAGES) {
                    page.paginationUrls.put(pageNumber, url);
                }
            } catch (NumberFormatException ignored) {
                // 数値でないページ番号は無視
            }
        }
        return page;
    }

    private String extractIssueTitle(Element root) {
        Element h1 = root.selectFirst("h1.kohoHeader-Title");
        if (h1 != null && !h1.text().trim().isEmpty()) {
            return h1.text().trim();
        }
        Element heading = root.selectFirst("h1");
        if (heading != null && !heading.text().trim().isEmpty()) {
            return heading.text().trim();
        }
        return root.ownerDocument() != null ? root.ownerDocument().title() : "";
    }

    private String extractIssueDate(Element root) {
        for (Element item : root.select("dl.kohoHeader-Info > div, dl.kohoHeader-Info .kohoHeader-Info_Item")) {
            Element dt = item.selectFirst("dt");
            Element dd = item.selectFirst("dd");
            if (dt != null && dd != null && dt.text().contains("発行日")) {
                return normalizeDate(dd.text());
            }
        }
        Element time = root.selectFirst("time[datetime]");
        if (time != null) {
            return normalizeDate(time.attr("datetime"));
        }
        return "";
    }

    private String extractMunicipalityName(Element root) {
        Element link = root.selectFirst("dl.kohoHeader-Info a[href*=/lg/]");
        if (link != null && !link.text().trim().isEmpty()) {
            return link.text().trim();
        }
        Element title = root.selectFirst("h1.pageHeader-Title");
        if (title != null && !title.text().trim().isEmpty()) {
            return title.text().trim();
        }
        return "";
    }

    private static String normalizeDate(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        Matcher jp = Pattern.compile("(\\d{4})年\\s*(\\d{1,2})月\\s*(\\d{1,2})日").matcher(value);
        if (jp.find()) {
            return String.format(Locale.ROOT, "%04d-%02d-%02d",
                    Integer.parseInt(jp.group(1)),
                    Integer.parseInt(jp.group(2)),
                    Integer.parseInt(jp.group(3)));
        }
        Matcher iso = Pattern.compile("^(\\d{4})-(\\d{2})-(\\d{2})").matcher(value);
        if (iso.find()) {
            return iso.group(1) + "-" + iso.group(2) + "-" + iso.group(3);
        }
        return value;
    }

    private String findFirstArticleUrl(String lgHtml, String lgCode, String kohoCode) {
        Document doc = Jsoup.parse(lgHtml, listUrl);
        for (Element a : doc.select("ul.kohoPost-Items > li.kohoPost-Item > a.kohoPost-Item_Link[href]")) {
            String url = a.absUrl("href");
            Matcher m = articleUrlPattern.matcher(url);
            if (m.matches() && lgCode.equals(m.group(1)) && kohoCode.equals(m.group(2))) {
                return url;
            }
        }
        return null;
    }

    private List<String> collectArticlesByPostNav(String firstUrl, String lgCode, String kohoCode,
                                                   DownloadRetry.CancellationCheck cancellation)
            throws IOException {
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        String current = firstUrl;
        while (current != null && urls.size() < MAX_ARTICLES) {
            Matcher currentMatcher = articleUrlPattern.matcher(current);
            if (!currentMatcher.matches() || !lgCode.equals(currentMatcher.group(1))
                    || !kohoCode.equals(currentMatcher.group(2))) {
                break;
            }
            if (!urls.add(current)) {
                break;
            }
            String html = fetchHtml(current, cancellation);
            delay(cancellation);
            Document doc = Jsoup.parse(html, current);
            Element nextLink = doc.selectFirst(
                    "ul.postNav-Items li.postNav-Next a.postNav-PageLink[rel=next]");
            if (nextLink == null) {
                break;
            }
            String nextUrl = nextLink.absUrl("href");
            Matcher nextMatcher = articleUrlPattern.matcher(nextUrl);
            if (!nextMatcher.matches() || !lgCode.equals(nextMatcher.group(1))
                    || !kohoCode.equals(nextMatcher.group(2))) {
                break;
            }
            current = nextUrl;
        }
        return new ArrayList<>(urls);
    }

    // ========== 記事本文取得 ==========

    /**
     * 記事ページのHTMLを解析する。
     */
    MyKohoArticle parseArticle(String html, String articleUrl, int articleIndex) throws IOException {
        Matcher urlMatcher = ARTICLE_PATH_PATTERN.matcher(articleUrl);
        String articleId = urlMatcher.find() ? urlMatcher.group(3) : "";

        Document doc = Jsoup.parse(html, articleUrl);
        Element article = doc.selectFirst("article.content");
        if (article == null) {
            throw new IOException("記事ページの本文コンテナが見つかりません: " + safeLabel(articleUrl));
        }

        String title = "";
        Element titleElement = article.selectFirst("h1.postTitle");
        if (titleElement != null) {
            Element titleClone = titleElement.clone();
            titleClone.select(".kohoPostCategory").remove();
            title = titleClone.text().trim();
        }
        if (title.isEmpty()) {
            title = "記事 " + articleIndex;
        }

        String publishedDate = "";
        Element time = article.selectFirst("time[datetime]");
        if (time != null) {
            publishedDate = normalizeDate(time.attr("datetime"));
        }

        String audioUrl = null;
        Element audio = article.selectFirst("audio#audio_player[src]");
        if (audio == null) {
            audio = article.selectFirst("audio#audio_player source[src]");
        }
        if (audio != null) {
            String src = audio.attr("src");
            audioUrl = resolveHttpUrl(articleUrl, src);
        }

        Element body = article.selectFirst("div.postBody");
        if (body == null) {
            Element fallback = article.clone();
            fallback.select("header, div.postShare, div.postNav, aside, nav").remove();
            body = fallback;
        }
        SanitizedBody sanitized = sanitizeArticleBody(body, articleUrl, articleIndex);
        if (sanitized.text.trim().isEmpty() && sanitized.images.isEmpty()) {
            throw new IOException("記事本文が空です: " + safeLabel(articleUrl));
        }
        return new MyKohoArticle(articleUrl, articleId, title, publishedDate,
                sanitized.html, audioUrl, sanitized.images);
    }

    private SanitizedBody sanitizeArticleBody(Element bodyElement, String articleUrl, int articleIndex) {
        Document dirty = Jsoup.parseBodyFragment(bodyElement.html(), articleUrl);
        Element dirtyBody = dirty.body();

        dirtyBody.select("script, style, iframe, form, button, input, select, textarea, nav, aside, "
                + "noscript, svg, canvas, video, audio, object, embed, link, meta, base, source").remove();
        while (!dirtyBody.select("picture").isEmpty()) {
            dirtyBody.selectFirst("picture").unwrap();
        }

        // 画像の遅延読み込み属性を src に寄せ、Cleaner で落ちないよう絶対URLにする
        for (Element img : new ArrayList<>(dirtyBody.select("img"))) {
            String[] candidates = new String[]{
                    img.attr("src"), img.attr("data-src"),
                    img.attr("data-lazy-src"), img.attr("data-original")
            };
            String absolute = null;
            for (String candidate : candidates) {
                absolute = resolveHttpUrl(articleUrl, candidate);
                if (absolute != null) {
                    break;
                }
            }
            if (absolute == null) {
                img.remove();
                continue;
            }
            img.attr("src", absolute);
        }

        Safelist safelist = Safelist.relaxed()
                .addTags("figure", "figcaption", "ruby", "rb", "rt", "rp", "mark", "del", "ins",
                        "details", "summary", "section", "time")
                .addAttributes("img", "src", "alt", "title", "width", "height")
                .addAttributes("a", "href", "title")
                .addAttributes("time", "datetime")
                .addAttributes("table", "summary")
                .addAttributes("th", "scope", "colspan", "rowspan")
                .addAttributes("td", "colspan", "rowspan")
                .addAttributes("ol", "start", "reversed", "type")
                .addAttributes("li", "value")
                .addAttributes(":all", "lang", "dir")
                .addProtocols("img", "src", "http", "https")
                .addProtocols("a", "href", "http", "https");

        Document cleaned = new Cleaner(safelist).clean(dirty);
        Element cleanedBody = cleaned.body();
        cleanedBody.select("[id]").removeAttr("id");

        for (Element a : new ArrayList<>(cleanedBody.select("a[href]"))) {
            String absolute = resolveHttpUrl(articleUrl, a.attr("href"));
            if (absolute == null) {
                a.unwrap();
            } else {
                String title = a.attr("title");
                a.clearAttributes();
                a.attr("href", absolute);
                if (!title.isEmpty()) {
                    a.attr("title", title);
                }
            }
        }

        List<MyKohoImage> images = new ArrayList<>();
        Map<String, String> imageHrefByUrl = new LinkedHashMap<>();
        for (Element img : new ArrayList<>(cleanedBody.select("img"))) {
            String src = img.attr("src");
            String absolute = resolveHttpUrl(articleUrl, src);
            if (absolute == null) {
                img.remove();
                continue;
            }
            String href = imageHrefByUrl.get(absolute);
            if (href == null) {
                String extension = imageExtension(absolute);
                href = String.format(Locale.ROOT, "images/article_%04d_img_%04d.%s",
                        articleIndex, images.size() + 1, extension);
                imageHrefByUrl.put(absolute, href);
                images.add(new MyKohoImage(absolute, href));
            }
            String alt = img.attr("alt");
            String title = img.attr("title");
            String width = img.attr("width");
            String height = img.attr("height");
            img.clearAttributes();
            img.attr("src", href);
            if (!alt.isEmpty()) {
                img.attr("alt", alt);
            }
            if (!title.isEmpty()) {
                img.attr("title", title);
            }
            if (width.matches("\\d+")) {
                img.attr("width", width);
            }
            if (height.matches("\\d+")) {
                img.attr("height", height);
            }
        }

        cleaned.outputSettings(new Document.OutputSettings()
                .prettyPrint(false)
                .syntax(Document.OutputSettings.Syntax.xml)
                .charset(StandardCharsets.UTF_8));
        return new SanitizedBody(cleanedBody.html(), cleanedBody.text().trim(), images);
    }

    private static String imageExtension(String imageUrl) {
        try {
            URL url = new URL(imageUrl);
            String path = url.getPath();
            int slash = path.lastIndexOf('/');
            String filename = slash >= 0 ? path.substring(slash + 1) : path;
            int dot = filename.lastIndexOf('.');
            if (dot >= 0 && dot < filename.length() - 1) {
                String ext = filename.substring(dot + 1).toLowerCase(Locale.ROOT);
                if (ext.matches("jpe?g|png|gif|svg|webp")) {
                    return ext;
                }
            }
        } catch (MalformedURLException ignored) {
            // fall through
        }
        return "jpg";
    }

    private static String resolveHttpUrl(String baseUrl, String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if (value.isEmpty() || value.startsWith("data:")) {
            return null;
        }
        value = value.replace(" ", "%20");
        try {
            URL base = new URL(baseUrl);
            URL resolved = new URL(base, value);
            String protocol = resolved.getProtocol().toLowerCase(Locale.ROOT);
            if ("http".equals(protocol) || "https".equals(protocol)) {
                return resolved.toExternalForm();
            }
        } catch (MalformedURLException ignored) {
            return null;
        }
        return null;
    }

    // ========== ダウンロード処理 ==========

    /**
     * 指定された自治体の最新号をHTML記事から取得し、EPUB3を生成する。
     * 記事本文の画像もEPUBに含め、記事に音声がある場合はメディアオーバーレイを追加する。
     */
    public File downloadEpub(String lgCode, String myKohoCode, File outputDir) throws IOException {
        return downloadEpub(lgCode, myKohoCode, outputDir, null, DownloadRetry.NEVER_CANCELLED);
    }

    /**
     * 進捗通知・キャンセル対応版のEPUBダウンロード。
     */
    public File downloadEpub(String lgCode, String myKohoCode, File outputDir,
                             DownloadProgressListener progressListener,
                             DownloadRetry.CancellationCheck cancellation) throws IOException {
        DownloadRetry.CancellationCheck cancel =
                cancellation != null ? cancellation : DownloadRetry.NEVER_CANCELLED;
        if (lgCode == null || !lgCode.matches("\\d{6}") || myKohoCode == null
                || !myKohoCode.matches("\\d+")) {
            throw new IOException("マイ広報紙のコードが不正です: " + lgCode + "/" + myKohoCode);
        }
        if (outputDir == null) {
            throw new IOException("出力ディレクトリがnullです");
        }
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            throw new IOException("出力ディレクトリの作成に失敗しました: " + outputDir);
        }

        MyKohoIssue issue = fetchLatestIssue(lgCode, myKohoCode, cancel);
        List<String> articleUrls = issue.getArticleUrls();
        List<MyKohoArticle> articles = new ArrayList<>();
        int total = articleUrls.size();

        for (int i = 0; i < total; i++) {
            if (cancel.isCancelled()) {
                throw new IOException("Download cancelled");
            }
            if (progressListener != null) {
                progressListener.onProgress(i + 1, total, 0, -1);
            }
            String articleUrl = articleUrls.get(i);
            String html = fetchHtml(articleUrl, cancel);
            delay(cancel);
            MyKohoArticle article = parseArticle(html, articleUrl, i + 1);

            for (MyKohoImage image : article.getImages()) {
                if (cancel.isCancelled()) {
                    throw new IOException("Download cancelled");
                }
                File imageFile = new File(outputDir, image.getHref());
                ensureParentDirectory(imageFile);
                downloadFileWithRetry(image.getSourceUrl(), imageFile, cancel);
                if (imageFile.length() <= 0) {
                    throw new IOException("画像ファイルが空です: " + image.getHref());
                }
                delay(cancel);
            }

            if (article.getAudioUrl() != null && !article.getAudioUrl().isEmpty()) {
                if (cancel.isCancelled()) {
                    throw new IOException("Download cancelled");
                }
                File audioFile = new File(outputDir,
                        String.format(Locale.ROOT, "audio/chapter_%04d.mp3", i + 1));
                ensureParentDirectory(audioFile);
                downloadFileWithRetry(article.getAudioUrl(), audioFile, cancel);
                if (audioFile.length() <= 0) {
                    throw new IOException("音声ファイルが空です: " + audioFile.getName());
                }
                delay(cancel);
            }
            articles.add(article);
        }

        if (articles.isEmpty()) {
            throw new IOException("記事がありません: " + lgCode + "/" + myKohoCode);
        }

        File epubFile = new File(outputDir, myKohoCode + ".epub");
        return new MyKohoEpubConverter().convert(issue, articles, outputDir, epubFile);
    }

    /**
     * 指定された自治体の最新号広報紙PDFをダウンロードする（旧機能）。
     */
    public File downloadPdf(String lgCode, String myKohoCode, File outputDir, String fileName)
            throws IOException {
        String lgUrl = baseUrl + "/lg/" + lgCode + "/" + myKohoCode;
        String lgHtml = fetchHtml(lgUrl);
        sleep();
        String kohoUrl = findKohoUrl(lgHtml);
        if (kohoUrl == null || kohoUrl.isEmpty()) {
            throw new IOException("最新号記事一覧URLが見つかりません: " + lgUrl);
        }
        String kohoHtml = fetchHtml(kohoUrl);
        sleep();
        String pdfUrl = findPdfUrl(kohoHtml);
        if (pdfUrl == null || pdfUrl.isEmpty()) {
            throw new IOException("PDF URL が見つかりません: " + kohoUrl);
        }
        if (!outputDir.exists()) {
            outputDir.mkdirs();
        }
        File pdfFile = new File(outputDir, fileName);
        downloadFileWithRetry(pdfUrl, pdfFile);
        return pdfFile;
    }

    public static String findPdfUrlFromHtml(String html) {
        Document doc = Jsoup.parse(html);
        Element btn = doc.selectFirst("div.kohoHeader-Btn");
        if (btn == null) {
            return null;
        }
        Element a = btn.selectFirst("a.btn-thin-primary.btn-arrow-white");
        return a == null ? null : a.absUrl("href");
    }

    private void ensureParentDirectory(File file) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("出力ディレクトリの作成に失敗しました: " + parent);
        }
    }

    private void downloadFileWithRetry(String url, File destFile) throws IOException {
        downloadFileWithRetry(url, destFile, DownloadRetry.NEVER_CANCELLED);
    }

    private void downloadFileWithRetry(String url, File destFile,
                                       DownloadRetry.CancellationCheck cancellation)
            throws IOException {
        DownloadRetry.CancellationCheck cancel =
                cancellation != null ? cancellation : DownloadRetry.NEVER_CANCELLED;
        ensureParentDirectory(destFile);
        DownloadRetry.execute(destFile.getName(), () -> {
            downloadFile(url, destFile, cancel);
            return null;
        }, cancel);
    }

    /**
     * 指定URLのファイルをダウンロードして保存する。
     */
    private void downloadFile(String url, File destFile,
                              DownloadRetry.CancellationCheck cancellation)
            throws IOException {
        Request request = new Request.Builder()
                .url(url)
                .get()
                .header("User-Agent", USER_AGENT)
                .build();
        try (Response response = httpClient.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                throw new DownloadRetry.HttpStatusException(response.code(),
                        "Download failed: HTTP " + response.code() + " (" + destFile.getName() + ")");
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new IOException("Empty response body: " + destFile.getName());
            }
            long contentLength = body.contentLength();
            long downloadedBytes = 0;
            try (InputStream in = body.byteStream();
                 FileOutputStream out = new FileOutputStream(destFile)) {
                byte[] buffer = new byte[8192];
                int bytesRead;
                while ((bytesRead = in.read(buffer)) != -1) {
                    if (cancellation.isCancelled()) {
                        throw new IOException("Download cancelled");
                    }
                    out.write(buffer, 0, bytesRead);
                    downloadedBytes += bytesRead;
                }
            }
            if (contentLength >= 0 && downloadedBytes != contentLength) {
                throw new IOException("Incomplete download: " + destFile.getName()
                        + " (" + downloadedBytes + "/" + contentLength + " bytes)");
            }
        } catch (IOException e) {
            destFile.delete();
            throw e;
        } catch (RuntimeException e) {
            destFile.delete();
            throw e;
        }
    }

    private static String safeLabel(String url) {
        if (url == null) {
            return "";
        }
        int cut = url.length();
        int query = url.indexOf('?');
        if (query >= 0) {
            cut = Math.min(cut, query);
        }
        int fragment = url.indexOf('#');
        if (fragment >= 0) {
            cut = Math.min(cut, fragment);
        }
        return url.substring(0, cut);
    }

    // ========== 待機・クローズ ==========

    private void sleep() {
        try {
            delay(DownloadRetry.NEVER_CANCELLED);
        } catch (IOException ignored) {
            // 旧API用の待機
        }
    }

    private void delay(DownloadRetry.CancellationCheck cancellation) throws IOException {
        if (delayMillis <= 0) {
            return;
        }
        DownloadRetry.CancellationCheck cancel =
                cancellation != null ? cancellation : DownloadRetry.NEVER_CANCELLED;
        long remaining = delayMillis;
        while (remaining > 0) {
            if (cancel.isCancelled()) {
                throw new IOException("Download cancelled");
            }
            long step = Math.min(100L, remaining);
            try {
                Thread.sleep(step);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Download cancelled", e);
            }
            remaining -= step;
        }
        if (cancel.isCancelled()) {
            throw new IOException("Download cancelled");
        }
    }

    @Override
    public void close() {
        httpClient.dispatcher().executorService().shutdown();
        httpClient.connectionPool().evictAll();
    }

    private static class IssuePage {
        String title = "";
        String publishedDate = "";
        String municipalityName = "";
        final List<String> articleUrls = new ArrayList<>();
        final Map<Integer, String> paginationUrls = new HashMap<>();
    }

    private static class SanitizedBody {
        final String html;
        final String text;
        final List<MyKohoImage> images;

        SanitizedBody(String html, String text, List<MyKohoImage> images) {
            this.html = html;
            this.text = text;
            this.images = images;
        }
    }
}
