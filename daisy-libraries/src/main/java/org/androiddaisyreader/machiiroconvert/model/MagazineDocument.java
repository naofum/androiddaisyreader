package org.androiddaisyreader.machiiroconvert.model;

/**
 * 広報誌の1つのテキストブロックを表すデータクラス。
 * テキストデータAPIのJSONにある documents 配列の1要素に対応する。
 */
public class MagazineDocument {

    private final int pageNo;
    private final double positionYfrom;
    private final double positionXfrom;
    private final double positionYto;
    private final double positionXto;
    private final int id;
    private final String documentText;

    /**
     * @param pageNo        ページ番号
     * @param positionYfrom ブロックの縦位置（上端）
     * @param positionXfrom ブロックの横位置（左端）
     * @param positionYto   ブロックの縦位置（下端）
     * @param positionXto   ブロックの横位置（右端）
     * @param id            id
     * @param documentText  テキスト内容
     */
    public MagazineDocument(int pageNo, double positionYfrom, double positionXfrom,
                            double positionYto, double positionXto,
                            int id, String documentText) {
        this.pageNo = pageNo;
        this.positionYfrom = positionYfrom;
        this.positionXfrom = positionXfrom;
        // 終端が欠落・不正な場合は始点と同じ（点）として扱う
        this.positionYto = Math.max(positionYto, positionYfrom);
        this.positionXto = Math.max(positionXto, positionXfrom);
        this.id = id;
        this.documentText = documentText;
    }

    public int getPageNo() {
        return pageNo;
    }

    public double getPositionYfrom() {
        return positionYfrom;
    }

    public double getPositionXfrom() {
        return positionXfrom;
    }

    public double getPositionYto() {
        return positionYto;
    }

    public double getPositionXto() {
        return positionXto;
    }

    public int getId() {
        return id;
    }
    public String getDocumentText() {
        return documentText;
    }

    @Override
    public String toString() {
        return "MagazineDocument{pageNo=" + pageNo
                + ", positionYfrom=" + positionYfrom
                + ", positionXfrom=" + positionXfrom
                + ", positionYto=" + positionYto
                + ", positionXto=" + positionXto
                + ", id=" + String.valueOf(id)
                + ", documentText='" + documentText + "'}";
    }
}
