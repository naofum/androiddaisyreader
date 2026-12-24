package org.androiddaisyreader.machiiroconvert.converter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.androiddaisyreader.machiiroconvert.model.Magazine;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

class PageImageExtractorTest {

    @TempDir
    Path tempDir;

    @Test
    void extract_writesDecodedImagesToTempFiles() throws Exception {
        byte[] page1 = "page-one-png".getBytes(StandardCharsets.UTF_8);
        byte[] page2 = "page-two-png".getBytes(StandardCharsets.UTF_8);
        String html = "<html><body>"
                + "<div class=\"page\" data-page=\"2\"><img src=\"data:image/png;base64,"
                + Base64.getEncoder().encodeToString(page2) + "\"></div>"
                + "<div class=\"page\" data-page=\"1\"><img src=\"data:image/png;base64,"
                + Base64.getEncoder().encodeToString(page1) + "\"></div>"
                + "</body></html>";

        File imageDir = tempDir.resolve("images").toFile();
        List<PageImage> images = new PageImageExtractor().extract(html, imageDir);

        assertEquals(2, images.size());
        assertEquals(1, images.get(0).getPageNo());
        assertEquals(2, images.get(1).getPageNo());
        assertTrue(images.get(0).getFile().isFile());
        assertTrue(images.get(1).getFile().isFile());
        assertArrayEquals(page1, Files.readAllBytes(images.get(0).getFile().toPath()));
        assertArrayEquals(page2, Files.readAllBytes(images.get(1).getFile().toPath()));
    }

    @Test
    void converter_streamsImageFilesIntoEpub() throws Exception {
        byte[] pageData = "streamed-page-image".getBytes(StandardCharsets.UTF_8);
        String html = "<html><body><div class=\"page\" data-page=\"1\">"
                + "<img src=\"data:image/png;base64,"
                + Base64.getEncoder().encodeToString(pageData)
                + "\"></div></body></html>";
        File imageDir = tempDir.resolve("machiiro-images").toFile();
        List<PageImage> images = new PageImageExtractor().extract(html, imageDir);
        Magazine magazine = new Magazine("issue1", "号タイトル", "誌名",
                Collections.emptyList(), null, null, 1);
        File output = tempDir.resolve("machiiro.epub").toFile();

        new MachiiroEpubConverter().convert(magazine, images, output);

        assertTrue(output.isFile());
        try (ZipFile zip = new ZipFile(output)) {
            ZipEntry entry = zip.getEntry("OEBPS/images/page_0001.png");
            assertNotNull(entry);
            try (InputStream in = zip.getInputStream(entry)) {
                assertArrayEquals(pageData, in.readAllBytes());
            }
        }
    }

    @Test
    void extract_failsOnInvalidPageImageData() throws Exception {
        String html = "<html><body><div class=\"page\" data-page=\"1\">"
                + "<img src=\"data:image/png;base64,%%%invalid%%%\"></div></body></html>";
        File imageDir = tempDir.resolve("invalid-images").toFile();

        assertThrows(IOException.class,
                () -> new PageImageExtractor().extract(html, imageDir));
    }
}
