package nl.siegmann.epublib.domain;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;

/**
 * ファイルの内容をメモリへ一括読み込みせず、必要時にストリームとして提供する Resource。
 * 大量の音声ファイルを含むEPUBを組み立てる際のOOMを防ぐ。
 */
public class FileResource extends Resource {

    private static final long serialVersionUID = 1L;

    private final File file;

    public FileResource(String id, File file, String href, MediaType mediaType) {
        this(id, file, href, mediaType, null);
    }

    public FileResource(String id, File file, String href, MediaType mediaType,
                        String inputEncoding) {
        super(id, null, href, mediaType, inputEncoding);
        this.file = file;
    }

    @Override
    public InputStream getInputStream() throws IOException {
        return new BufferedInputStream(new FileInputStream(file));
    }

    @Override
    public byte[] getData() throws IOException {
        if (data == null) {
            data = Files.readAllBytes(file.toPath());
        }
        return data;
    }

    @Override
    public long getSize() {
        return data != null ? data.length : file.length();
    }

    @Override
    public void close() {
        data = null;
    }

    /**
     * getData() によりメモリへ読み込まれたかを返す（テスト用）。
     */
    boolean isDataLoaded() {
        return data != null;
    }
}
