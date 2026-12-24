package org.androiddaisyreader.mykohoconvert.pdf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

class PdfEpubConverterTest {

    @TempDir
    Path tempDir;

    @Test
    void convert_streamsAudioAndPageImageFilesIntoEpub() throws Exception {
        byte[] audioData = "ID3-streamed-audio".getBytes(StandardCharsets.UTF_8);
        byte[] imageData = "jpeg-page-image".getBytes(StandardCharsets.UTF_8);
        File mp3 = tempDir.resolve("audio.mp3").toFile();
        File image = tempDir.resolve("page_0001.jpg").toFile();
        Files.write(mp3.toPath(), audioData);
        Files.write(image.toPath(), imageData);

        TextBlock block = new TextBlock(1);
        block.addLine("これはテスト用の本文ブロックです。");
        block.setStartTime(0.0);
        block.setEndTime(1.5);
        List<TextBlock> blocks = new ArrayList<>();
        blocks.add(block);
        Map<Integer, File> images = new LinkedHashMap<>();
        images.put(1, image);

        File output = tempDir.resolve("mykoho.epub").toFile();
        new PdfEpubConverter().convert(blocks, images, mp3, "テスト広報", output);

        assertTrue(output.isFile());
        try (ZipFile zip = new ZipFile(output)) {
            ZipEntry audioEntry = zip.getEntry("OEBPS/audio/audio.mp3");
            ZipEntry imageEntry = zip.getEntry("OEBPS/images/page_0001.jpg");
            assertNotNull(audioEntry);
            assertNotNull(imageEntry);
            try (InputStream in = zip.getInputStream(audioEntry)) {
                assertArrayEquals(audioData, in.readAllBytes());
            }
            try (InputStream in = zip.getInputStream(imageEntry)) {
                assertArrayEquals(imageData, in.readAllBytes());
            }
        }
    }
}
