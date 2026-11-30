package org.androiddaisyreader.machiiroconvert.converter;

import org.androiddaisyreader.machiiroconvert.model.MagazineDocument;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;

/**
 * テキストブロックを読み上げ順に並べ替える。
 *
 * <p>ページ番号順に分け、ページ内は再帰的XYカット法で並べる。
 * <ol>
 *   <li>ブロック群をY方向に投影し、どのブロックとも重ならない水平の隙間があれば上下に分割する。</li>
 *   <li>水平に分割できなければX方向に投影し、垂直の隙間があれば左右に分割する（段組み）。</li>
 *   <li>どちらも分割できなければ Y → X → id 順に並べる。</li>
 * </ol>
 * 単純な Y→X ソートでは、段組みの紙面で左右の段のテキストが行ごとに交互に並んでしまう。
 */
public final class MagazineDocumentSorter {

    private static final Comparator<MagazineDocument> FALLBACK =
            Comparator.comparingDouble(MagazineDocument::getPositionYfrom)
                    .thenComparingDouble(MagazineDocument::getPositionXfrom)
                    .thenComparingInt(MagazineDocument::getId);

    private MagazineDocumentSorter() {
    }

    public static List<MagazineDocument> sort(List<MagazineDocument> documents) {
        TreeMap<Integer, List<MagazineDocument>> byPage = new TreeMap<>();
        for (MagazineDocument d : documents) {
            byPage.computeIfAbsent(d.getPageNo(), k -> new ArrayList<>()).add(d);
        }
        List<MagazineDocument> result = new ArrayList<>(documents.size());
        for (List<MagazineDocument> page : byPage.values()) {
            xyCut(page, true, result);
        }
        return result;
    }

    private static void xyCut(List<MagazineDocument> blocks, boolean horizontalFirst,
                              List<MagazineDocument> out) {
        if (blocks.size() <= 1) {
            out.addAll(blocks);
            return;
        }
        List<List<MagazineDocument>> groups = split(blocks, horizontalFirst);
        if (groups.size() < 2) {
            groups = split(blocks, !horizontalFirst);
            if (groups.size() >= 2) {
                horizontalFirst = !horizontalFirst;
            }
        }
        if (groups.size() < 2) {
            List<MagazineDocument> sorted = new ArrayList<>(blocks);
            Collections.sort(sorted, FALLBACK);
            out.addAll(sorted);
            return;
        }
        // 分割後は、次は直前と逆方向を先に試す
        for (List<MagazineDocument> g : groups) {
            xyCut(g, !horizontalFirst, out);
        }
    }

    /**
     * 指定方向に投影して、隙間で区切った群を順序付きで返す。
     * horizontal=true: 上から下へ（Y投影）、false: 左から右へ（X投影）。
     */
    private static List<List<MagazineDocument>> split(List<MagazineDocument> blocks,
                                                      boolean horizontal) {
        List<MagazineDocument> sorted = new ArrayList<>(blocks);
        final boolean h = horizontal;
        Collections.sort(sorted, new Comparator<MagazineDocument>() {
            @Override
            public int compare(MagazineDocument a, MagazineDocument b) {
                int c = Double.compare(from(a, h), from(b, h));
                return c != 0 ? c : FALLBACK.compare(a, b);
            }
        });
        List<List<MagazineDocument>> groups = new ArrayList<>();
        List<MagazineDocument> current = new ArrayList<>();
        double end = Double.NEGATIVE_INFINITY;
        for (MagazineDocument d : sorted) {
            if (!current.isEmpty() && from(d, h) >= end) {
                groups.add(current);
                current = new ArrayList<>();
            }
            current.add(d);
            end = Math.max(end, to(d, h));
        }
        groups.add(current);
        return groups;
    }

    private static double from(MagazineDocument d, boolean horizontal) {
        return horizontal ? d.getPositionYfrom() : d.getPositionXfrom();
    }

    private static double to(MagazineDocument d, boolean horizontal) {
        return horizontal ? d.getPositionYto() : d.getPositionXto();
    }
}
