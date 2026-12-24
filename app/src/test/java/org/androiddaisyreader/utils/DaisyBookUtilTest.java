package org.androiddaisyreader.utils;

import static org.junit.Assert.*;

import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public class DaisyBookUtilTest {
    private static final String PATH_EBOOK_31 = "./src/test/sdcard/files-used-for-testing/testfiles/daisy3folder";
    private static final String OPF_NAME = "speechgen.opf";

    @Test
    public void getOpfFileName() {
        String fileName = DaisyBookUtil.getOpfFileName(PATH_EBOOK_31);
        assertEquals(OPF_NAME, fileName);
    }

    @Test
    public void getOpfFileNameInZipFolder_returnsBaseNameForUtf8Folder() throws Exception {
        File zip = File.createTempFile("daisy-book", ".zip");
        try {
            try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip),
                    StandardCharsets.UTF_8)) {
                out.putNextEntry(new ZipEntry("宇宙のネロB4500R04373262/Uchuno.opf"));
                out.write("<package/>".getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
            assertEquals("Uchuno.opf",
                    DaisyBookUtil.getOpfFileNameInZipFolder(zip.getAbsolutePath()));
        } finally {
            zip.delete();
        }
    }
}
