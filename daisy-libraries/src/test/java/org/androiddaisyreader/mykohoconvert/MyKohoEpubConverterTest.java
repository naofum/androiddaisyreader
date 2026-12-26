package org.androiddaisyreader.mykohoconvert;

import org.androiddaisyreader.util.Mp3Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MyKohoEpubConverterTest {

    @TempDir
    Path tempDir;

    @Test
    void convert_splitsSentencesAndLinesWithProportionalAudioTiming() throws Exception {
        File inputDir = tempDir.toFile();
        File audioDir = new File(inputDir, "audio");
        assertTrue(audioDir.mkdirs());
        File audioFile = new File(audioDir, "chapter_0001.mp3");
        try (InputStream in = getClass().getResourceAsStream("/sample.mp3");
             FileOutputStream out = new FileOutputStream(audioFile)) {
            assertNotNull(in);
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }

        String body = "<p>一文目です。二文目です。<br/>三文目です。</p><p>四文目です。</p>";
        MyKohoIssue issue = new MyKohoIssue("013455", "269040", "11111111",
                "https://mykoho.jp/koho/013455/11111111", "テスト号", "2027-01-01",
                "北海道森町", Collections.singletonList("https://example.com/article"));
        MyKohoArticle article = new MyKohoArticle("https://example.com/article", "1001",
                "記事タイトル", "2027-01-01", body, "https://example.com/audio.mp3",
                Collections.emptyList());

        File epub = new File(inputDir, "test.epub");
        new MyKohoEpubConverter().convert(issue, Collections.singletonList(article),
                inputDir, epub);

        assertTrue(epub.isFile());
        try (ZipFile zip = new ZipFile(epub)) {
            String chapter = readEntry(zip, "OEBPS/chapter_0001.xhtml");
            assertTrue(chapter.contains("<span id=\"s001_0001\">2027-01-01</span>"));
            assertTrue(chapter.contains("<span id=\"s001_0002\">一文目です。</span>"));
            assertTrue(chapter.contains("<span id=\"s001_0003\">二文目です。</span>"));
            assertTrue(chapter.contains("<span id=\"s001_0004\">三文目です。</span>"));
            assertTrue(chapter.contains("<span id=\"s001_0005\">四文目です。</span>"));

            String smil = readEntry(zip, "OEBPS/smil/chapter_0001.smil");
            assertEquals(6, countOccurrences(smil, "<par id=\"par_"));
            assertTrue(smil.contains("../chapter_0001.xhtml#title_0001"));
            assertTrue(smil.contains("../chapter_0001.xhtml#s001_0001"));
            assertTrue(smil.contains("../chapter_0001.xhtml#s001_0005"));
            assertTrue(smil.contains("clipBegin=\"0.000s\""));
            String expectedEnd = String.format(java.util.Locale.ROOT, "%.3fs",
                    Mp3Duration.readSeconds(audioFile));
            assertTrue(smil.contains("clipEnd=\"" + expectedEnd + "\""));
            // 各parのclipEndが単調増加していること
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("clipEnd=\"([0-9.]+)s\"").matcher(smil);
            double previous = -1.0;
            int count = 0;
            while (matcher.find()) {
                double value = Double.parseDouble(matcher.group(1));
                assertTrue(value > previous);
                previous = value;
                count++;
            }
            assertEquals(6, count);
        }
    }

    private static String readEntry(ZipFile zip, String name) throws Exception {
        ZipEntry entry = zip.getEntry(name);
        assertNotNull(entry);
        try (InputStream in = zip.getInputStream(entry)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(needle, index)) >= 0) {
            count++;
            index += needle.length();
        }
        return count;
    }
}
