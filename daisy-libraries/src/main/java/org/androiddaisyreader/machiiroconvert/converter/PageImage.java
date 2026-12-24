package org.androiddaisyreader.machiiroconvert.converter;

import java.io.File;
import java.util.Locale;

/**
 * 広報誌の1ページ分の画像データ。
 * htmlUrlで取得したHTMLに埋め込まれた data:image をデコードして保存したファイルを保持する。
 */
public class PageImage {

    private final int pageNo;
    private final File file;
    private final String extension;

    /**
     * @param pageNo    ページ番号
     * @param file      画像を保存した一時ファイル
     * @param extension 拡張子（例: "png", "jpg"）
     */
    public PageImage(int pageNo, File file, String extension) {
        this.pageNo = pageNo;
        this.file = file;
        this.extension = extension;
    }

    public int getPageNo() {
        return pageNo;
    }

    public File getFile() {
        return file;
    }

    public String getExtension() {
        return extension;
    }

    /**
     * EPUB内での画像リソースのhref（例: images/page_0001.png）。
     */
    public String getHref() {
        return String.format(Locale.ROOT, "images/page_%04d.%s", pageNo, extension);
    }

    @Override
    public String toString() {
        return "PageImage{pageNo=" + pageNo + ", extension='" + extension + "'}";
    }
}
