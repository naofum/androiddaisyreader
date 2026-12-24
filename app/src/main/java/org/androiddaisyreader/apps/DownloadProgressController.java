package org.androiddaisyreader.apps;

import android.app.Activity;
import android.os.SystemClock;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.github.naofum.androiddaisyreader.R;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * ダウンロード進捗表示（メッセージ・プログレスバー・キャンセルボタン）を管理する。
 *
 * <p>進捗通知はワーカースレッドから呼ばれ、UI 更新は UI スレッドへ投稿する。
 * キャンセル状態もここで管理し、画面終了時は {@link #cancelForDestroy()} で
 * 以降の進捗反映を止める。</p>
 */
final class DownloadProgressController {

    private static final long PROGRESS_POST_INTERVAL_MS = 200;

    private final Activity activity;
    private final View container;
    private final TextView progressText;
    private final ProgressBar progressBar;
    private final View cancelButton;

    private final AtomicBoolean active = new AtomicBoolean(false);
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final java.util.concurrent.atomic.AtomicLong generation =
            new java.util.concurrent.atomic.AtomicLong();

    private long lastProgressPostMillis;
    private int lastFileIndex = -1;
    private int lastFileCount = -1;
    private int lastPercent = -1;

    DownloadProgressController(Activity activity) {
        this.activity = activity;
        this.container = activity.findViewById(R.id.download_progress_container);
        this.progressText = activity.findViewById(R.id.download_progress_text);
        this.progressBar = activity.findViewById(R.id.download_progress_bar);
        this.cancelButton = activity.findViewById(R.id.download_cancel_button);
    }

    /** 進捗表示を開始する。UI スレッドから呼ぶ。 */
    void show() {
        generation.incrementAndGet();
        active.set(true);
        cancelled.set(false);
        lastProgressPostMillis = 0;
        lastFileIndex = -1;
        lastFileCount = -1;
        lastPercent = -1;
        progressText.setText(R.string.message_downloading_file);
        progressBar.setIndeterminate(true);
        progressBar.setProgress(0);
        cancelButton.setEnabled(true);
        cancelButton.setVisibility(View.VISIBLE);
        container.setVisibility(View.VISIBLE);
    }

    /** 進捗表示を隠す。任意のスレッドから呼べる。 */
    void hide() {
        active.set(false);
        final long hideGeneration = generation.get();
        runOnUiThread(() -> {
            if (generation.get() != hideGeneration) {
                return;
            }
            container.setVisibility(View.GONE);
            cancelButton.setEnabled(true);
            cancelButton.setVisibility(View.GONE);
        });
    }

    /** キャンセルを受け付けるか。受け付けた場合は true。UI スレッドから呼ぶ。 */
    boolean beginCancel() {
        if (!active.get() || cancelled.get()) {
            return false;
        }
        cancelled.set(true);
        final long cancelGeneration = generation.get();
        runOnUiThread(() -> {
            if (generation.get() != cancelGeneration) {
                return;
            }
            cancelButton.setEnabled(false);
            progressBar.setIndeterminate(true);
            progressText.setText(R.string.sapie_download_cancelling);
        });
        return true;
    }

    /** 画面終了によりキャンセル状態にする。表示更新は行わない。 */
    void cancelForDestroy() {
        cancelled.set(true);
    }

    boolean isCancelled() {
        return cancelled.get();
    }

    /** 進捗が分からない段階で不確定表示にする。任意のスレッドから呼べる。 */
    void setIndeterminate() {
        if (!active.get() || cancelled.get()) {
            return;
        }
        runOnUiThread(() -> {
            if (cancelled.get()) {
                return;
            }
            progressBar.setIndeterminate(true);
            progressText.setText(R.string.message_downloading_file);
        });
    }

    /**
     * 通信完了後の保存・変換など、進捗が分からずキャンセルも受け付けない段階にする。
     * 任意のスレッドから呼べる。
     */
    void setFinalizing() {
        if (!active.get() || cancelled.get()) {
            return;
        }
        runOnUiThread(() -> {
            if (cancelled.get()) {
                return;
            }
            cancelButton.setVisibility(View.GONE);
            progressBar.setIndeterminate(true);
            progressText.setText(R.string.message_downloading_file);
        });
    }

    /**
     * 進捗通知を受け取る。ダウンロードスレッドから呼ぶ。
     *
     * <p>ファイル単位の進捗と、現在ファイルの受信バイト数から全体の%を計算する。
     * UI への投稿は、%またはファイル番号が変わったときに200ms以上間隔を空けて行う。</p>
     */
    void onProgress(int fileIndex, int fileCount, long downloadedBytes, long totalBytes) {
        if (!active.get() || cancelled.get()) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (fileCount <= 0) {
            setIndeterminate();
            return;
        }
        if (totalBytes <= 0 && fileCount <= 1) {
            if (now - lastProgressPostMillis < PROGRESS_POST_INTERVAL_MS) {
                return;
            }
            lastProgressPostMillis = now;
            setIndeterminate();
            return;
        }
        int index = Math.max(1, Math.min(fileIndex, fileCount));

        double fileFraction = totalBytes > 0
                ? Math.min(1.0, Math.max(0.0, (double) downloadedBytes / totalBytes))
                : 0.0;
        int percent = (int) Math.floor(((index - 1 + fileFraction) / fileCount) * 100.0);
        final int progressPercent = Math.max(0, Math.min(99, percent));

        boolean changed = progressPercent != lastPercent
                || index != lastFileIndex
                || fileCount != lastFileCount;
        if (!changed || now - lastProgressPostMillis < PROGRESS_POST_INTERVAL_MS) {
            return;
        }
        lastProgressPostMillis = now;
        lastPercent = progressPercent;
        lastFileIndex = index;
        lastFileCount = fileCount;

        final String text = activity.getString(
                R.string.sapie_download_progress, index, fileCount, progressPercent);
        final long progressGeneration = generation.get();
        runOnUiThread(() -> {
            if (cancelled.get() || generation.get() != progressGeneration) {
                return;
            }
            progressBar.setIndeterminate(false);
            progressBar.setProgress(progressPercent);
            progressText.setText(text);
        });
    }

    private void runOnUiThread(Runnable action) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        activity.runOnUiThread(() -> {
            if (activity.isFinishing() || activity.isDestroyed()) {
                return;
            }
            action.run();
        });
    }
}
