package org.androiddaisyreader.download;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * ファイルダウンロードの一時的な失敗に対して、回数制限付きで再試行する。
 *
 * <p>HTTP 408/429/5xx と、ネットワーク系の {@link IOException} を再試行対象とする。
 * キャンセル済みの場合は待機・再試行を行わず即座に中断する。</p>
 */
public final class DownloadRetry {

    private static final Logger logger = LoggerFactory.getLogger(DownloadRetry.class);

    /** 初回を含む最大試行回数（初回＋2回リトライ）。 */
    public static final int DEFAULT_MAX_ATTEMPTS = 3;

    /** 1回目のリトライ前の待機時間（ミリ秒）。以降は倍増する。 */
    public static final long DEFAULT_INITIAL_BACKOFF_MS = 500;

    private static final long CANCEL_POLL_INTERVAL_MS = 100;

    private DownloadRetry() {
    }

    /** 1回分のダウンロード処理。 */
    @FunctionalInterface
    public interface Attempt<T> {
        T run() throws IOException;
    }

    /** キャンセル状態の確認。 */
    @FunctionalInterface
    public interface CancellationCheck {
        boolean isCancelled();
    }

    /** キャンセルしない場合の確認。 */
    public static final CancellationCheck NEVER_CANCELLED = () -> false;

    /**
     * 既定の設定（最大3回・初回待機500ms）で再試行付き実行を行う。
     */
    public static <T> T execute(String label, Attempt<T> attempt,
                                CancellationCheck cancellation) throws IOException {
        return execute(label, attempt, cancellation,
                DEFAULT_MAX_ATTEMPTS, DEFAULT_INITIAL_BACKOFF_MS);
    }

    /**
     * 再試行付きで実行する。
     *
     * @param label           ログ用の対象名（トークンを含むURLは渡さないこと）
     * @param attempt         ダウンロード処理
     * @param cancellation    キャンセル確認（null の場合はキャンセルなし）
     * @param maxAttempts     初回を含む最大試行回数
     * @param initialBackoffMs 1回目のリトライ前の待機時間
     */
    public static <T> T execute(String label, Attempt<T> attempt,
                                CancellationCheck cancellation,
                                int maxAttempts, long initialBackoffMs) throws IOException {
        if (maxAttempts < 1) {
            throw new IllegalArgumentException("maxAttempts must be >= 1");
        }
        CancellationCheck check = cancellation != null ? cancellation : NEVER_CANCELLED;

        IOException lastError = null;
        for (int attemptNumber = 1; attemptNumber <= maxAttempts; attemptNumber++) {
            if (check.isCancelled()) {
                throw new IOException("Download cancelled");
            }
            try {
                return attempt.run();
            } catch (IOException e) {
                if (check.isCancelled()) {
                    throw new IOException("Download cancelled", e);
                }
                lastError = e;
                if (!isRetryable(e) || attemptNumber == maxAttempts) {
                    throw e;
                }
                logger.warn("ダウンロード失敗、リトライします ({}/{}): {} - {}",
                        attemptNumber, maxAttempts, label, e.getMessage());
                sleepBeforeRetry(attemptNumber, initialBackoffMs, check);
            }
        }
        if (lastError != null) {
            throw lastError;
        }
        throw new IOException("Download failed: " + label);
    }

    /** 再試行対象の例外かを判定する。 */
    public static boolean isRetryable(IOException e) {
        if (e instanceof HttpStatusException) {
            return ((HttpStatusException) e).isRetryable();
        }
        if (e instanceof FileNotFoundException) {
            return false;
        }
        return true;
    }

    private static void sleepBeforeRetry(int attemptNumber, long initialBackoffMs,
                                         CancellationCheck cancellation) throws IOException {
        long remaining = Math.max(0L, initialBackoffMs) * (1L << Math.min(attemptNumber - 1, 10));
        while (remaining > 0) {
            if (cancellation.isCancelled()) {
                throw new IOException("Download cancelled");
            }
            long step = Math.min(CANCEL_POLL_INTERVAL_MS, remaining);
            try {
                Thread.sleep(step);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Download cancelled", e);
            }
            remaining -= step;
        }
        if (cancellation.isCancelled()) {
            throw new IOException("Download cancelled");
        }
    }

    /**
     * HTTP ステータスが成功でなかったことを表す例外。
     * 408/429/5xx のみ再試行対象にする。
     */
    public static final class HttpStatusException extends IOException {
        private final int statusCode;

        public HttpStatusException(int statusCode, String message) {
            super(message);
            this.statusCode = statusCode;
        }

        public int getStatusCode() {
            return statusCode;
        }

        public boolean isRetryable() {
            return statusCode == 408 || statusCode == 429 || statusCode >= 500;
        }
    }
}
