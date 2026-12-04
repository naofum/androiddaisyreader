package com.github.library.dodp.download;

import com.github.library.dodp.model.Resource;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertThrows;

class ContentDownloaderTest {

    @TempDir
    Path tempDir;

    @Test
    void cancelBeforeDownloadFailsImmediately() {
        ContentDownloader downloader = new ContentDownloader();
        downloader.cancel();

        Resource resource = new Resource(
                "https://example.invalid/book", "application/octet-stream", 0, "book", null);

        assertThrows(IOException.class, () -> downloader.download(
                resource, tempDir.resolve("book.bin"), false, null));
    }

    @Test
    void cancelDuringDownloadInterruptsInFlightCall() throws Exception {
        MockWebServer server = new MockWebServer();
        server.enqueue(new MockResponse().setBody("x".repeat(1024 * 1024)));
        server.start();

        try {
            ContentDownloader downloader = new ContentDownloader();
            Resource resource = new Resource(
                    server.url("/book").toString(), "application/octet-stream", 0, "book", null);

            assertThrows(IOException.class, () -> downloader.download(
                    resource, tempDir.resolve("book.bin"), false,
                    new DownloadProgressListener() {
                        @Override
                        public void onProgress(long downloadedBytes, long totalBytes) {
                            downloader.cancel();
                        }
                    }));
        } finally {
            try {
                server.shutdown();
            } catch (IOException ignored) {
                // キャンセルで接続を閉じたため、MockWebServerの終了時に例外が出ることがある
            }
        }
    }
}
