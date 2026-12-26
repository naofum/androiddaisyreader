package org.androiddaisyreader.mykohoconvert;

import nl.siegmann.epublib.domain.Author;
import nl.siegmann.epublib.domain.Book;
import nl.siegmann.epublib.domain.Date;
import nl.siegmann.epublib.domain.FileResource;
import nl.siegmann.epublib.domain.Identifier;
import nl.siegmann.epublib.domain.MediaType;
import nl.siegmann.epublib.domain.Metadata;
import nl.siegmann.epublib.domain.Resource;
import nl.siegmann.epublib.domain.SpineReference;
import nl.siegmann.epublib.domain.TOCReference;
import nl.siegmann.epublib.epub.EpubWriter;
import nl.siegmann.epublib.service.MediatypeService;
import org.androiddaisyreader.util.Mp3Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * マイ広報紙の記事一覧からEPUB3を生成する。
 *
 * <p>1記事を1章とし、本文HTML（サニタイズ済み）と画像をXHTMLに格納する。
 * 記事に音声がある場合はMP3リソースとSMILメディアオーバーレイを追加する。</p>
 */
public class MyKohoEpubConverter {

    private static final Logger logger = LoggerFactory.getLogger(MyKohoEpubConverter.class);

    /** WebP画像用のメディアタイプ（epublib標準には未定義）。 */
    private static final MediaType WEBP =
            new MediaType("image/webp", ".webp", new String[]{".webp"});

    /**
     * 最新号と記事一覧からEPUBを生成する。
     *
     * @param issue      最新号情報
     * @param articles   記事一覧（記事順）
     * @param inputDir   画像・音声を含む一時ディレクトリ
     * @param outputFile 出力EPUBファイル
     * @return 生成されたEPUBファイル
     * @throws IOException 入出力エラー・ファイル欠落時
     */
    public File convert(MyKohoIssue issue, List<MyKohoArticle> articles,
                        File inputDir, File outputFile) throws IOException {
        if (issue == null) {
            throw new IOException("最新号情報がありません");
        }
        if (articles == null || articles.isEmpty()) {
            throw new IOException("EPUBに含める記事がありません");
        }

        Book book = new Book();
        Metadata metadata = book.getMetadata();
        String bookTitle = !isBlank(issue.getTitle()) ? issue.getTitle()
                : (!isBlank(issue.getMunicipalityName()) ? issue.getMunicipalityName() : "マイ広報紙");
        metadata.addTitle(bookTitle);
        if (!isBlank(issue.getMunicipalityName())) {
            metadata.addAuthor(new Author(issue.getMunicipalityName()));
            metadata.addPublisher(issue.getMunicipalityName());
        }
        metadata.setLanguage("ja");
        if (!isBlank(issue.getPublishedDate())) {
            metadata.addDate(new Date(issue.getPublishedDate(), Date.Event.PUBLICATION));
        }
        metadata.addIdentifier(new Identifier(Identifier.Scheme.UUID,
                "mykoho-" + issue.getLgCode() + "-" + issue.getKohoCode()));

        int imageResourceIndex = 1;
        boolean hasAnyAudio = false;
        double totalAudioSeconds = 0.0;
        List<String> chapterTitles = new ArrayList<>();

        for (int i = 0; i < articles.size(); i++) {
            MyKohoArticle article = articles.get(i);
            int index = i + 1;
            String chapterTitle = !isBlank(article.getTitle()) ? article.getTitle() : "記事 " + index;
            chapterTitles.add(chapterTitle);

            String xhtmlId = String.format(Locale.ROOT, "chapter_%04d", index);
            String xhtmlHref = String.format(Locale.ROOT, "chapter_%04d.xhtml", index);
            String titleId = String.format(Locale.ROOT, "title_%04d", index);
            String spanId = String.format(Locale.ROOT, "s%03d_0001", index);

            // 画像リソースを登録
            for (MyKohoImage image : article.getImages()) {
                File imageFile = new File(inputDir, image.getHref());
                if (!imageFile.isFile()) {
                    throw new IOException("画像ファイルが見つかりません: " + image.getHref());
                }
                MediaType mediaType = imageMediaType(image.getHref());
                String imageId = String.format(Locale.ROOT, "image_%04d", imageResourceIndex++);
                book.getResources().add(new FileResource(imageId, imageFile,
                        image.getHref(), mediaType, null));
            }

            String xhtmlContent = buildChapterXhtml(titleId, chapterTitle, article.getPublishedDate(),
                    article.getBodyHtml(), spanId);
            Resource xhtmlResource = new Resource(xhtmlId,
                    xhtmlContent.getBytes(StandardCharsets.UTF_8), xhtmlHref,
                    MediatypeService.XHTML, StandardCharsets.UTF_8.name());
            book.getResources().add(xhtmlResource);

            SpineReference spineReference = new SpineReference(xhtmlResource);
            if (!isBlank(article.getAudioUrl())) {
                String audioId = String.format(Locale.ROOT, "audio_%04d", index);
                String audioHref = String.format(Locale.ROOT, "audio/chapter_%04d.mp3", index);
                File audioFile = new File(inputDir, audioHref);
                if (!audioFile.isFile() || audioFile.length() <= 0) {
                    throw new IOException("音声ファイルが見つかりません: " + audioHref);
                }
                double durationSeconds = Mp3Duration.readSeconds(audioFile);
                if (durationSeconds <= 0) {
                    throw new IOException("音声ファイルから再生時間を取得できません: " + audioHref);
                }
                book.getResources().add(new FileResource(audioId, audioFile,
                        audioHref, MediatypeService.MP3, null));

                String smilId = String.format(Locale.ROOT, "smil_%04d", index);
                String smilHref = String.format(Locale.ROOT, "smil/chapter_%04d.smil", index);
                String smilContent = buildChapterSmil(index, "../" + xhtmlHref, spanId,
                        "../" + audioHref, durationSeconds);
                Resource smilResource = new Resource(smilId,
                        smilContent.getBytes(StandardCharsets.UTF_8), smilHref,
                        MediatypeService.SMIL, StandardCharsets.UTF_8.name());
                book.getResources().add(smilResource);
                spineReference.setMediaOverlay(smilId);
                book.getMediaOverlayDurations().put(xhtmlId, formatDuration(durationSeconds));
                totalAudioSeconds += durationSeconds;
                hasAnyAudio = true;
            }

            book.getSpine().addSpineReference(spineReference);
            book.getTableOfContents().addTOCReference(
                    new TOCReference(chapterTitle, xhtmlResource));
        }

        if (hasAnyAudio) {
            book.setMediaTotalDuration(formatDuration(totalAudioSeconds));
        }

        String navContent = buildNav(chapterTitles);
        Resource navResource = new Resource("nav",
                navContent.getBytes(StandardCharsets.UTF_8), "nav.xhtml",
                MediatypeService.XHTML, StandardCharsets.UTF_8.name());
        navResource.setProperties("nav");
        book.getResources().add(navResource);

        File parent = outputFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("出力ディレクトリを作成できません: " + parent);
        }
        try (FileOutputStream fos = new FileOutputStream(outputFile)) {
            new EpubWriter().write(book, fos);
        } catch (IOException | RuntimeException e) {
            outputFile.delete();
            throw e;
        }
        logger.info("マイ広報紙のEPUBを作成しました: {} ({}記事)", outputFile.getAbsolutePath(), articles.size());
        return outputFile;
    }

    private static MediaType imageMediaType(String href) {
        String lower = href.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png")) {
            return MediatypeService.PNG;
        }
        if (lower.endsWith(".gif")) {
            return MediatypeService.GIF;
        }
        if (lower.endsWith(".svg")) {
            return MediatypeService.SVG;
        }
        if (lower.endsWith(".webp")) {
            return WEBP;
        }
        return MediatypeService.JPG;
    }

    private String buildChapterXhtml(String titleId, String title, String publishedDate,
                                     String bodyHtml, String spanId) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<!DOCTYPE html>\n");
        sb.append("<html xmlns=\"http://www.w3.org/1999/xhtml\" ")
                .append("xmlns:epub=\"http://www.idpf.org/2007/ops\" xml:lang=\"ja\" lang=\"ja\">\n");
        sb.append("<head><meta charset=\"UTF-8\"/><title>")
                .append(escapeXml(title)).append("</title></head>\n");
        sb.append("<body>\n");
        sb.append("<section class=\"chapter\" epub:type=\"chapter\">\n");
        // このアプリのEPUB3パーサーは h1-h6 / span / sent の id をセクションとして認識する。
        // 見出しにidを付けて章タイトルを確定させ、本文はspanで囲んでメディアオーバーレイの参照先にする。
        sb.append("<h1 id=\"").append(titleId).append("\">")
                .append(escapeXml(title)).append("</h1>\n");
        sb.append("<div class=\"article-body\">\n");
        sb.append("<span id=\"").append(spanId).append("\">\n");
        if (!isBlank(publishedDate)) {
            sb.append("<span class=\"published-date\">")
                    .append(escapeXml(publishedDate)).append("</span><br/>\n");
        }
        sb.append(bodyHtml != null ? bodyHtml : "");
        sb.append("\n</span>\n");
        sb.append("</div>\n");
        sb.append("</section>\n");
        sb.append("</body>\n</html>");
        return sb.toString();
    }

    private String buildChapterSmil(int index, String xhtmlHref, String spanId,
                                    String audioHref, double durationSeconds) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<smil xmlns=\"http://www.w3.org/ns/SMIL\" version=\"3.0\" ")
                .append("xmlns:epub=\"http://www.idpf.org/2007/ops\" ")
                .append("epub:prefix=\"z3998: http://www.daisy.org/z3998/2012/vocab/structure/\">\n");
        sb.append("<body>\n");
        sb.append("<seq id=\"seq_").append(index).append("\" ")
                .append("epub:textref=\"").append(xhtmlHref).append("\" ")
                .append("epub:type=\"bodymatter chapter\">\n");
        sb.append("<par id=\"par_1\">\n");
        sb.append("<text src=\"").append(xhtmlHref).append('#').append(spanId).append("\"/>\n");
        sb.append("<audio src=\"").append(audioHref).append("\" ")
                .append("clipBegin=\"0.000s\" clipEnd=\"")
                .append(formatClock(durationSeconds)).append("\"/>\n");
        sb.append("</par>\n");
        sb.append("</seq>\n");
        sb.append("</body>\n</smil>");
        return sb.toString();
    }

    private String buildNav(List<String> chapterTitles) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<!DOCTYPE html>\n");
        sb.append("<html xmlns=\"http://www.w3.org/1999/xhtml\" ")
                .append("xmlns:epub=\"http://www.idpf.org/2007/ops\" xml:lang=\"ja\" lang=\"ja\">\n");
        sb.append("<head><meta charset=\"UTF-8\"/><title>目次</title></head>\n<body>\n");
        sb.append("<nav epub:type=\"toc\" id=\"toc\">\n<h1>目次</h1>\n<ol>\n");
        for (int i = 0; i < chapterTitles.size(); i++) {
            String href = String.format(Locale.ROOT, "chapter_%04d.xhtml", i + 1);
            sb.append("<li><a href=\"").append(href).append("\">")
                    .append(escapeXml(chapterTitles.get(i))).append("</a></li>\n");
        }
        sb.append("</ol>\n</nav>\n</body>\n</html>");
        return sb.toString();
    }

    private static String formatClock(double seconds) {
        return String.format(Locale.ROOT, "%.3fs", seconds);
    }

    private static String formatDuration(double seconds) {
        if (seconds < 0 || Double.isNaN(seconds)) {
            seconds = 0;
        }
        long whole = (long) seconds;
        int h = (int) (whole / 3600);
        int m = (int) ((whole % 3600) / 60);
        int s = (int) (whole % 60);
        int ms = (int) Math.round((seconds - whole) * 1000);
        if (ms == 1000) {
            ms = 0;
            s++;
        }
        return String.format(Locale.ROOT, "%d:%02d:%02d.%03d", h, m, s, ms);
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static String escapeXml(String value) {
        if (value == null) {
            return "";
        }
        return sanitizeXml(value)
                .replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;");
    }

    /**
     * XML 1.0 で許容されない制御文字を除去する。
     */
    private static String sanitizeXml(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); ) {
            int cp = value.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == 0x9 || cp == 0xA || cp == 0xD
                    || (cp >= 0x20 && cp <= 0xD7FF)
                    || (cp >= 0xE000 && cp <= 0xFFFD)
                    || (cp >= 0x10000 && cp <= 0x10FFFF)) {
                sb.appendCodePoint(cp);
            }
        }
        return sb.toString();
    }
}
