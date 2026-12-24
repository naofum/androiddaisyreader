package org.androiddaisyreader.machiiroconvert.converter;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * htmlUrlで取得したHTMLから、ページごとの画像バイナリを抽出する。
 *
 * <p>対象HTMLは次の形式を想定する。
 * <pre>
 * &lt;div class="page image-container" data-page="1"&gt;
 *   &lt;img src="data:image/png;base64,...."&gt;
 * &lt;/div&gt;
 * </pre>
 */
public class PageImageExtractor {

    /**
     * HTMLを解析して、ページごとの画像を一時ファイルへ書き出す。
     * ページ番号順にソートして返す。
     *
     * @param html      htmlUrlのレスポンス（HTML）
     * @param outputDir 画像ファイルの出力先ディレクトリ
     * @return 抽出したPageImageのリスト
     * @throws IOException 画像ファイルの書き出しに失敗した場合
     */
    public List<PageImage> extract(String html, File outputDir) throws IOException {
        List<PageImage> images = new ArrayList<>();
        if (html == null) {
            return images;
        }
        if (outputDir == null) {
            throw new IOException("ページ画像の出力先がnullです");
        }
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            throw new IOException("ページ画像の出力ディレクトリを作成できません: " + outputDir);
        }

        Document doc = Jsoup.parse(html);
        Elements pageDivs = doc.select("div.page[data-page]");
        for (Element pageDiv : pageDivs) {
            int pageNo;
            try {
                pageNo = Integer.parseInt(pageDiv.attr("data-page"));
            } catch (NumberFormatException e) {
                continue;
            }
            Element img = pageDiv.selectFirst("img[src]");
            if (img == null) {
                continue;
            }
            String src = img.attr("src");
            PageImage image = parseDataUri(pageNo, src, outputDir);
            // DOM内の巨大なdata URI参照を早めに解放する
            img.removeAttr("src");
            images.add(image);
        }

        images.sort(Comparator.comparingInt(PageImage::getPageNo));
        return images;
    }

    /**
     * data:image/... 形式のURIからPageImageを構築し、画像ファイルへ書き出す。
     */
    private PageImage parseDataUri(int pageNo, String src, File outputDir) throws IOException {
        if (src == null || !src.startsWith("data:")) {
            throw new IOException("ページ画像がdata URIではありません: page=" + pageNo);
        }
        int comma = src.indexOf(',');
        if (comma < 0) {
            throw new IOException("ページ画像のdata URIが不正です: page=" + pageNo);
        }
        String header = src.substring("data:".length(), comma);
        String payload = src.substring(comma + 1);

        boolean isBase64 = header.endsWith(";base64");
        String mimeType = header;
        if (isBase64) {
            mimeType = header.substring(0, header.length() - ";base64".length());
        } else {
            int semi = header.indexOf(';');
            if (semi >= 0) {
                mimeType = header.substring(0, semi);
            }
        }
        mimeType = mimeType.toLowerCase(Locale.ROOT);

        String extension = extensionFromMime(mimeType);
        if (extension == null) {
            throw new IOException("ページ画像の形式に対応していません: page=" + pageNo
                    + ", mimeType=" + mimeType);
        }

        File outFile = new File(outputDir,
                String.format(Locale.ROOT, "page_%04d.%s", pageNo, extension));
        try (InputStream in = isBase64
                ? Base64.getDecoder().wrap(new ByteArrayInputStream(
                        payload.getBytes(java.nio.charset.StandardCharsets.US_ASCII)))
                : new ByteArrayInputStream(
                        payload.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
             FileOutputStream out = new FileOutputStream(outFile)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) >= 0) {
                out.write(buffer, 0, read);
            }
        } catch (IllegalArgumentException e) {
            outFile.delete();
            throw new IOException("ページ画像のデコードに失敗しました: page=" + pageNo, e);
        } catch (IOException e) {
            outFile.delete();
            throw e;
        }
        return new PageImage(pageNo, outFile, extension);
    }

    private String extensionFromMime(String mimeType) {
        switch (mimeType) {
            case "image/png":
                return "png";
            case "image/jpeg":
            case "image/jpg":
                return "jpg";
            case "image/gif":
                return "gif";
            case "image/webp":
                return "webp";
            case "image/svg+xml":
                return "svg";
            default:
                return null;
        }
    }
}
