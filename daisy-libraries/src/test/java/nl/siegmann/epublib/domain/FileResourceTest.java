package nl.siegmann.epublib.domain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import nl.siegmann.epublib.service.MediatypeService;

class FileResourceTest {

    @TempDir
    Path tempDir;

    @Test
    void streamsFromFileWithoutLoadingIntoMemory() throws Exception {
        File file = tempDir.resolve("sound00001.mp3").toFile();
        byte[] content = "streamed-audio-content".getBytes(StandardCharsets.UTF_8);
        Files.write(file.toPath(), content);

        FileResource resource = new FileResource("sound00001", file,
                "sounds/sound00001.mp3", MediatypeService.MP3);

        assertFalse(resource.isDataLoaded());
        assertEquals(content.length, resource.getSize());
        assertFalse(resource.isDataLoaded());

        byte[] read;
        try (InputStream in = resource.getInputStream()) {
            read = in.readAllBytes();
        }
        assertArrayEquals(content, read);
        assertFalse(resource.isDataLoaded());

        assertArrayEquals(content, resource.getData());
        assertTrue(resource.isDataLoaded());
    }
}
