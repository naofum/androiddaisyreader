package org.androiddaisyreader.utils;

import android.content.Context;
import android.net.Uri;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * content:// URI のファイルをアプリキャッシュディレクトリにコピーするユーティリティ。
 *
 * content:// URI は ZipFile で直接開けないため、一度ローカルにコピーしてから
 * ZippedBookContext で開く方式に統一する。
 */
public class CacheHelper {

    private static final String TAG = "CacheHelper";
    private static final String CACHE_SUBDIR = "books";
    private static final int BUFFER_SIZE = 8192;
    /** キャッシュ合計サイズ上限（200MB） */
    private static final long MAX_CACHE_SIZE = 200L * 1024 * 1024;

    /**
     * content:// URI のファイルをキャッシュにコピーし、ローカルファイルパスを返す。
     * 既にキャッシュ済みの場合は既存ファイルのパスを返す。
     *
     * @param context アプリケーションコンテキスト
     * @param contentUri content:// URI文字列
     * @return キャッシュされたローカルファイル
     * @throws IOException コピー失敗時
     */
    public static File copyToCache(Context context, String contentUri) throws IOException {
        return copyToCache(context, Uri.parse(contentUri));
    }

    /**
     * content:// URI のファイルをキャッシュにコピーし、ローカルファイルパスを返す。
     * 既にキャッシュ済みの場合は既存ファイルのパスを返す。
     *
     * @param context アプリケーションコンテキスト
     * @param contentUri content:// URI
     * @return キャッシュされたローカルファイル
     * @throws IOException コピー失敗時
     */
    public static File copyToCache(Context context, Uri contentUri) throws IOException {
        File cacheDir = getCacheDir(context);
        String cacheFileName = generateCacheFileName(context, contentUri);
        File cacheFile = new File(cacheDir, cacheFileName);

        if (cacheFile.exists() && cacheFile.length() > 0) {
            Log.d(TAG, "Cache hit: " + cacheFile.getAbsolutePath());
            return cacheFile;
        }

        // キャッシュ容量管理
        evictIfNeeded(cacheDir);

        // 一時ファイルへコピーしてから rename する。途中で画面が破棄されたり
        // 別スレッドが同じURIをコピーしたりしても、不完全なファイルを
        // キャッシュとして返さないようにする。
        File tempFile = null;
        try {
            tempFile = File.createTempFile(cacheFileName + ".", ".tmp", cacheDir);
            try (InputStream in = context.getContentResolver().openInputStream(contentUri)) {
                if (in == null) {
                    throw new IOException("Cannot open input stream for: " + contentUri);
                }
                try (FileOutputStream out = new FileOutputStream(tempFile)) {
                    byte[] buffer = new byte[BUFFER_SIZE];
                    int bytesRead;
                    while ((bytesRead = in.read(buffer)) != -1) {
                        out.write(buffer, 0, bytesRead);
                    }
                    out.flush();
                }
            }
            if (!tempFile.renameTo(cacheFile)) {
                // 別スレッドが同じキャッシュを完成させた場合はそれを使う。
                if (!(cacheFile.exists() && cacheFile.length() > 0)) {
                    throw new IOException("Failed to move cache file: " + cacheFile.getAbsolutePath());
                }
                tempFile.delete();
            }
        } catch (IOException e) {
            if (tempFile != null) {
                tempFile.delete();
            }
            throw e;
        }

        Log.d(TAG, "Cached: " + contentUri + " -> " + cacheFile.getAbsolutePath());
        return cacheFile;
    }

    /**
     * 指定された content:// URI に対応するキャッシュファイルが存在するか確認する。
     *
     * @param context アプリケーションコンテキスト
     * @param contentUri content:// URI文字列
     * @return キャッシュファイルが存在すればtrue
     */
    public static boolean isCached(Context context, String contentUri) {
        File cacheDir = getCacheDir(context);
        String cacheFileName = generateCacheFileName(context, Uri.parse(contentUri));
        File cacheFile = new File(cacheDir, cacheFileName);
        return cacheFile.exists() && cacheFile.length() > 0;
    }

    /**
     * 指定された content:// URI に対応するキャッシュファイルのパスを返す。
     * キャッシュが存在しない場合は null を返す。
     *
     * @param context アプリケーションコンテキスト
     * @param contentUri content:// URI文字列
     * @return キャッシュファイルパス、またはnull
     */
    public static String getCachedPath(Context context, String contentUri) {
        File cacheDir = getCacheDir(context);
        String cacheFileName = generateCacheFileName(context, Uri.parse(contentUri));
        File cacheFile = new File(cacheDir, cacheFileName);
        if (cacheFile.exists() && cacheFile.length() > 0) {
            return cacheFile.getAbsolutePath();
        }
        return null;
    }

    /**
     * 指定された content:// URI に対応するキャッシュファイルを削除する。
     *
     * @param context    アプリケーションコンテキスト
     * @param contentUri content:// URI文字列
     */
    public static void deleteCache(Context context, String contentUri) {
        if (contentUri == null || contentUri.isEmpty()) {
            return;
        }
        try {
            File cacheDir = getCacheDir(context);
            String cacheFileName = generateCacheFileName(context, Uri.parse(contentUri));
            File cacheFile = new File(cacheDir, cacheFileName);
            if (cacheFile.exists() && cacheFile.delete()) {
                Log.d(TAG, "Cache deleted: " + cacheFile.getName());
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to delete cache for: " + contentUri, e);
        }
    }

    /**
     * 書籍キャッシュディレクトリ内の全ファイルを削除する。
     *
     * @param context アプリケーションコンテキスト
     */
    public static void clearCache(Context context) {
        File cacheDir = getCacheDir(context);
        File[] files = cacheDir.listFiles();
        if (files != null) {
            for (File file : files) {
                file.delete();
            }
        }
        Log.d(TAG, "Cache cleared");
    }

    /**
     * キャッシュディレクトリを取得（存在しない場合は作成）。
     */
    private static File getCacheDir(Context context) {
        File cacheDir = new File(context.getCacheDir(), CACHE_SUBDIR);
        if (!cacheDir.exists()) {
            cacheDir.mkdirs();
        }
        return cacheDir;
    }

    /**
     * URI からキャッシュファイル名を生成する。
     * ContentResolver からMIMEタイプを取得し、正しい拡張子を決定する。
     * SHA-256ハッシュでファイル名を一意にする（hashCode衝突回避）。
     */
    private static String generateCacheFileName(Context context, Uri uri) {
        String uriString = uri.toString();

        // MIMEタイプから拡張子を判定
        String extension = determineExtension(context, uri, uriString);

        // SHA-256ハッシュ値でファイル名を一意にする
        String hashHex;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(uriString.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            hashHex = sb.toString();
        } catch (Exception e) {
            // フォールバック: hashCode使用
            hashHex = Integer.toHexString(uriString.hashCode());
        }
        return "book_" + hashHex + extension;
    }

    private static String determineExtension(Context context, Uri uri, String uriString) {
        String extension = ".zip"; // デフォルト
        try {
            String mimeType = context.getContentResolver().getType(uri);
            if (mimeType != null) {
                if (mimeType.contains("epub")) {
                    extension = ".epub";
                }
            } else {
                if (uriString.toLowerCase().contains("epub")) {
                    extension = ".epub";
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to get MIME type for: " + uri + ", falling back to URI inspection", e);
            if (uriString.toLowerCase().contains("epub")) {
                extension = ".epub";
            }
        }
        return extension;
    }

    /**
     * キャッシュ容量が上限を超えている場合、古いファイルから削除する。
     */
    private static void evictIfNeeded(File cacheDir) {
        File[] files = cacheDir.listFiles();
        if (files == null || files.length == 0) {
            return;
        }

        long totalSize = 0;
        for (File file : files) {
            totalSize += file.length();
        }

        if (totalSize <= MAX_CACHE_SIZE) {
            return;
        }

        // 最終更新日が古い順にソートして削除
        java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));

        for (File file : files) {
            if (totalSize <= MAX_CACHE_SIZE) {
                break;
            }
            long fileSize = file.length();
            if (file.delete()) {
                totalSize -= fileSize;
                Log.d(TAG, "Evicted: " + file.getName());
            }
        }
    }
}
