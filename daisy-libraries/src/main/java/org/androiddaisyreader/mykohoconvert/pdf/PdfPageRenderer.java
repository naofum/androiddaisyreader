package org.androiddaisyreader.mykohoconvert.pdf;

import android.graphics.Bitmap;

import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.rendering.PDFRenderer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * PDFの各ページを低DPIのJPEG画像としてレンダリングする。
 */
public class PdfPageRenderer {

    private static final Logger logger = LoggerFactory.getLogger(PdfPageRenderer.class);

    /** JPEG圧縮品質（0-100）。BuildPageEpubの0.75に相当。 */
    private static final int JPEG_QUALITY = 75;

    private PdfPageRenderer() {
    }

    /**
     * PDFの各ページを低DPIのJPEG画像ファイルとして書き出す。
     * 全ページをメモリ上の byte[] として保持しない。
     *
     * @param pdfFile   PDFファイル
     * @param dpi       解像度（例: 72）
     * @param outputDir 画像ファイルの出力先ディレクトリ
     * @return ページ番号（1始まり）→ JPEGファイル のマップ
     * @throws IOException レンダリングに失敗した場合
     */
    public static Map<Integer, File> render(File pdfFile, int dpi, File outputDir) throws IOException {
        if (outputDir == null) {
            throw new IOException("ページ画像の出力先がnullです");
        }
        if (!outputDir.exists() && !outputDir.mkdirs()) {
            throw new IOException("ページ画像の出力ディレクトリを作成できません: " + outputDir);
        }
        Map<Integer, File> images = new LinkedHashMap<>();
        try (PDDocument document = PDDocument.load(pdfFile)) {
            PDFRenderer renderer = new PDFRenderer(document);
            int pages = document.getNumberOfPages();
            for (int i = 0; i < pages; i++) {
                File imageFile = new File(outputDir,
                        String.format(Locale.ROOT, "page_%04d.jpg", i + 1));
                Bitmap bitmap = null;
                try {
                    bitmap = renderer.renderImageWithDPI(i, dpi);
                    try (FileOutputStream out = new FileOutputStream(imageFile)) {
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) {
                            throw new IOException("JPEGの書き出しに失敗しました: " + imageFile);
                        }
                    }
                    images.put(i + 1, imageFile);
                } finally {
                    if (bitmap != null) {
                        bitmap.recycle();
                    }
                }
            }
        }
        logger.info("PDFページ画像のレンダリング完了: {}ページ", images.size());
        return images;
    }
}
