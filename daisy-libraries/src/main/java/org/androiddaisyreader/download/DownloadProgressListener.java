package org.androiddaisyreader.download;

/**
 * ダウンロードの進捗通知を受け取るリスナー。
 *
 * <p>通知はダウンロード処理を行っているワーカースレッドから呼ばれる。
 * UI を更新する場合は、呼び出し側で UI スレッドへ切り替えること。</p>
 */
public interface DownloadProgressListener {

    /**
     * ダウンロード進捗を通知する。
     *
     * @param fileIndex       現在ダウンロード中のファイル番号（1始まり。不明な場合は0）
     * @param fileCount       ダウンロード対象のファイル数（不明な場合は0）
     * @param downloadedBytes 現在のファイルで受信済みのバイト数
     * @param totalBytes      現在のファイルの総バイト数（不明な場合は-1）
     */
    void onProgress(int fileIndex, int fileCount, long downloadedBytes, long totalBytes);
}
