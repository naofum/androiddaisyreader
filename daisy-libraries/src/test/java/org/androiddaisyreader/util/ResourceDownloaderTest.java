package org.androiddaisyreader.util;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourceDownloaderTest {

    private MockWebServer server;
    private OkHttpClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        client = new OkHttpClient();
    }

    @AfterEach
    void tearDown() throws IOException {
        client.dispatcher().executorService().shutdown();
        server.shutdown();
    }

    @Test
    void downloadLinkedResources_retriesTransientFailure(@TempDir Path tempDir) throws Exception {
        server.enqueue(new MockResponse().setResponseCode(503));
        server.enqueue(new MockResponse().setBody("body { color: red; }"));

        String baseUrl = server.url("/book/").toString();
        String html = "<html><head><link rel=\"stylesheet\" href=\"css/style.css\"></head></html>";
        File outDir = tempDir.toFile();

        ResourceDownloader.downloadLinkedResources(client, html, baseUrl, outDir, null);

        File downloaded = new File(outDir, "css/style.css");
        assertTrue(downloaded.isFile());
        assertEquals("body { color: red; }",
                new String(Files.readAllBytes(downloaded.toPath()), StandardCharsets.UTF_8));
        assertEquals(2, server.getRequestCount());
        RecordedRequest first = server.takeRequest();
        RecordedRequest second = server.takeRequest();
        assertEquals("/book/css/style.css", first.getPath());
        assertEquals("/book/css/style.css", second.getPath());
    }

    @Test
    void downloadLinkedResources_failsOnNotFoundWithoutRetry(@TempDir Path tempDir) throws Exception {
        server.enqueue(new MockResponse().setResponseCode(404));

        String baseUrl = server.url("/book/").toString();
        String html = "<html><head><link rel=\"stylesheet\" href=\"css/missing.css\"></head></html>";
        File outDir = tempDir.toFile();

        assertThrows(IOException.class,
                () -> ResourceDownloader.downloadLinkedResources(client, html, baseUrl, outDir, null));

        assertEquals(1, server.getRequestCount());
        assertFalse(new File(outDir, "css/missing.css").exists());
    }

    @Test
    void downloadLinkedResources_failsAfterThreeAttempts(@TempDir Path tempDir) throws Exception {
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));
        server.enqueue(new MockResponse().setResponseCode(500));

        String baseUrl = server.url("/book/").toString();
        String html = "<html><body><img src=\"images/page.png\"></body></html>";
        File outDir = tempDir.toFile();

        assertThrows(IOException.class,
                () -> ResourceDownloader.downloadLinkedResources(client, html, baseUrl, outDir, null));

        assertEquals(3, server.getRequestCount());
        assertFalse(new File(outDir, "images/page.png").exists());
    }
}
