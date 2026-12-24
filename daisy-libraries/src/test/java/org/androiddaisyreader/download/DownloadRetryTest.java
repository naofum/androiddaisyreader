package org.androiddaisyreader.download;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DownloadRetryTest {

    @Test
    void execute_retriesTransientFailureAndSucceeds() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        String result = DownloadRetry.execute("test-file", () -> {
            if (attempts.incrementAndGet() < 3) {
                throw new IOException("connection reset");
            }
            return "ok";
        }, DownloadRetry.NEVER_CANCELLED, 3, 1);

        assertEquals("ok", result);
        assertEquals(3, attempts.get());
    }

    @Test
    void execute_stopsAfterMaxAttempts() {
        AtomicInteger attempts = new AtomicInteger();
        IOException error = assertThrows(IOException.class, () ->
                DownloadRetry.execute("test-file", () -> {
                    attempts.incrementAndGet();
                    throw new IOException("timeout");
                }, DownloadRetry.NEVER_CANCELLED, 3, 1));

        assertEquals("timeout", error.getMessage());
        assertEquals(3, attempts.get());
    }

    @Test
    void execute_doesNotRetryHttp404() {
        AtomicInteger attempts = new AtomicInteger();
        DownloadRetry.HttpStatusException error = assertThrows(
                DownloadRetry.HttpStatusException.class, () ->
                        DownloadRetry.execute("test-file", () -> {
                            attempts.incrementAndGet();
                            throw new DownloadRetry.HttpStatusException(404, "Not Found");
                        }, DownloadRetry.NEVER_CANCELLED, 3, 1));

        assertEquals(404, error.getStatusCode());
        assertEquals(1, attempts.get());
    }

    @Test
    void execute_retriesHttp503() throws Exception {
        AtomicInteger attempts = new AtomicInteger();
        String result = DownloadRetry.execute("test-file", () -> {
            if (attempts.incrementAndGet() == 1) {
                throw new DownloadRetry.HttpStatusException(503, "Service Unavailable");
            }
            return "ok";
        }, DownloadRetry.NEVER_CANCELLED, 3, 1);

        assertEquals("ok", result);
        assertEquals(2, attempts.get());
    }

    @Test
    void execute_stopsImmediatelyWhenCancelled() {
        AtomicInteger attempts = new AtomicInteger();
        IOException error = assertThrows(IOException.class, () ->
                DownloadRetry.execute("test-file", () -> {
                    attempts.incrementAndGet();
                    throw new IOException("timeout");
                }, () -> true, 3, 1));

        assertTrue(error.getMessage().contains("cancelled"));
        assertEquals(0, attempts.get());
    }
}
