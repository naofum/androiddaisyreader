package org.androiddaisyreader.machiiroconvert.converter;

import java.io.File;
import java.util.List;

/**
 * EPUBに変換する広報誌の1ページ分を表す。
 * ページ画像と、そのページに属するテキストブロックを保持する。
 */
public class Page {

    private final int pageNo;
    private final String title;
    private final List<Integer> ids;
    private final List<String> texts;
    private final String imageHref;
    private final File imageFile;

    /**
     * @param pageNo    ページ番号
     * @param title     ページの見出し（目次用）
     * @param ids       id一覧（上から下・左から右の順）
     * @param texts     テキストブロック一覧（上から下・左から右の順）
     * @param imageHref ページ画像のhref（画像が無い場合はnull）
     * @param imageFile ページ画像ファイル（画像が無い場合はnull）
     */
    public Page(int pageNo, String title, List<Integer> ids, List<String> texts, String imageHref, File imageFile) {
        this.pageNo = pageNo;
        this.title = title;
        this.ids = ids;
        this.texts = texts;
        this.imageHref = imageHref;
        this.imageFile = imageFile;
    }

    public int getPageNo() {
        return pageNo;
    }

    public String getTitle() {
        return title;
    }

    public List<Integer> getIds() {
        return ids;
    }

    public List<String> getTexts() {
        return texts;
    }

    public String getImageHref() {
        return imageHref;
    }

    public File getImageFile() {
        return imageFile;
    }
}
