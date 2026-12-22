package org.androiddaisyreader.model;

import static org.androiddaisyreader.model.XmlUtilities.mapUnsupportedEncoding;
import static org.androiddaisyreader.model.XmlUtilities.obtainEncodingStringFromInputStream;

import android.os.Build;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

public class ZippedBookInfo extends DefaultHandler {
    private Element current;
    private StringBuilder buffer = new StringBuilder();
    private DaisyBookInfo daisyBookInfo = new SimpleDaisyBookInfo();

    private enum Element {
        A, HTML, META, TITLE, H1, H2, H3, H4, H5, H6, SPAN;
        @Override
        public String toString() {
            return this.name().toLowerCase();
        }
    }

    private final Map<String, Element> elementMap = new HashMap<String, Element>(
            Element.values().length);
    {
        for (Element e : Element.values()) {
            elementMap.put(e.toString(), e);
        }
    }

    private final Map<String, Smil.Meta> metaMap = new HashMap<String, Smil.Meta>(
            Smil.Meta.values().length);
    {
        for (Smil.Meta m : Smil.Meta.values()) {
            metaMap.put(m.toString(), m);
        }
    }

//    public void DaisyBookInfo() {
//        daisyBookInfo = new SimpleDaisyBookInfo();
//    }

    private DaisyBookInfo getBookInfo() {
        return daisyBookInfo;
    }

    @Override
    public void startElement(String uri, String localName, String name, Attributes attributes) {
        current = elementMap.get(ParserUtilities.getName(localName, name));

        if (name.contains("dc")) {
            buffer.setLength(0);
        }
        if (current == null) {
            return;
        }

        switch (current) {
            case A:
            case H1:
            case H2:
            case H3:
            case H4:
            case H5:
            case H6:
            case SPAN:
                break;
            case META:
                handleMeta(attributes);
                break;
            default:
                // do nothing for now for unmatched elements
                break;
        }
    }

    @Override
    public void endElement(String uri, String localName, String name) throws SAXException {

        // add current element type to the book model.
        current = elementMap.get(ParserUtilities.getName(localName, name));
        if (name.contains("dc")) {
            handleMetadata(name);
        }
        if (current == null) {
            return;
        }

        switch (current) {
            case H1:
            case H2:
            case H3:
            case H4:
            case H5:
            case H6:
            case HTML:
                break;
            default:
                break;
        }
    }

    @Override
    public void characters(char[] ch, int start, int length) throws SAXException {
        super.characters(ch, start, length);
        buffer.append(ch, start, length);
    }


    private void handleMeta(Attributes attributes) {
        String metaName = null;
        String content = null;
        String scheme = null;

        for (int i = 0; i < attributes.getLength(); i++) {
            String name = attributes.getLocalName(i);
            // The following code fixes the failure in travis-ci. Newer parsers
            // don't return data for getLocalName. Instead they return the
            // Qualified Name.
            if (name.length() == 0) {
                name = attributes.getQName(i);
            }

            if (name.equalsIgnoreCase("name") || name.equalsIgnoreCase("Content-type")) {
                metaName = attributes.getValue(i);
            }

            if (name.equalsIgnoreCase("content")) {
                content = attributes.getValue(i);
            }

            if (name.equalsIgnoreCase("scheme")) {
                scheme = attributes.getValue(i);
            }
        }

        Smil.Meta meta = metaMap.get(metaName);
        if (meta == null) {
            return;
        }

        switch (meta) {
            case DATE:
                daisyBookInfo.setDate(content);
                break;
            case TITLE:
                daisyBookInfo.setTitle(content);
                break;
            // Added by Logigear to resolve case: the daisy book is not audio.
            // Date: Jun-13-2013
            case CREATOR:
                daisyBookInfo.setAuthor(content);
                break;
            case PUBLISHER:
                daisyBookInfo.setPublisher(content);
                break;
            case LANGUAGE:
                ((SimpleDaisyBookInfo)daisyBookInfo).setLanguage(content);
                break;

            default:
                // this handles null (apparently :)
        }
    }

    private void handleMetadata(String tagName) {
        String content = buffer.toString();
        Smil.Meta meta = metaMap.get(tagName.toLowerCase());

        if (meta == null) {
            return;
        }
        switch (meta) {
            case DATE:
                daisyBookInfo.setDate(content);
                break;
            case TITLE:
                daisyBookInfo.setTitle(content);
                break;
            // Added by Logigear to resolve case: the daisy book is not audio.
            // Date: Jun-13-2013
            case CREATOR:
                daisyBookInfo.setAuthor(content);
                break;
            case PUBLISHER:
                daisyBookInfo.setPublisher(content);
                break;
            case LANGUAGE:
                ((SimpleDaisyBookInfo)daisyBookInfo).setLanguage(content);
                break;

            default:
                // this handles null (apparently :)
                break;
        }
    }


    public static DaisyBookInfo readFromStream(InputStream contents) throws IOException {
        String encoding = obtainEncodingStringFromInputStream(contents);
        encoding = mapUnsupportedEncoding(encoding);
//        System.out.println(encoding);
        return readFromStream(contents, encoding);
    }

    public static DaisyBookInfo readFromStream(InputStream contents, String encoding)
            throws IOException {
        ZippedBookInfo specification = new ZippedBookInfo();
        try {
            XMLReader saxParser = Smil.getSaxParser();
            saxParser.setContentHandler(specification);
            saxParser.parse(new InputSource(new InputStreamReader(contents, encoding)));

        } catch (Exception e) {
            throw new IOException("Couldn't parse the ncc.html or .opf contents.", e);
        } finally {
            try {
                if (contents != null) {
                    contents.close();
                }
            } catch (IOException e) {
                //
            }
        }
        return specification.getBookInfo();
    }

    public static DaisyBookInfo readFromStreamWithName(InputStream contents, Charset charset, String opfFileName) throws IOException {
        String encoding = obtainEncodingStringFromInputStream(contents);
        encoding = mapUnsupportedEncoding(encoding);
//        System.out.println(encoding);
        return readFromStreamWithName(contents, charset, opfFileName, encoding);
    }

    public static DaisyBookInfo readFromStreamWithName(InputStream contents, Charset charset, String opfFileName, String encoding)
            throws IOException {
        ZippedBookInfo specification = new ZippedBookInfo();
        if (opfFileName.endsWith("ncc.html")) {
            ((SimpleDaisyBookInfo) specification.daisyBookInfo).setDaisy202(true);
        }
        ((SimpleDaisyBookInfo)specification.daisyBookInfo).setOpfFileName(opfFileName);
        if (charset != null) {
            ((SimpleDaisyBookInfo) specification.daisyBookInfo).setZipCharset(charset.name());
        }
        try {
            XMLReader saxParser = Smil.getSaxParser();
            saxParser.setContentHandler(specification);
            saxParser.parse(new InputSource(new InputStreamReader(contents, encoding)));

        } catch (Exception e) {
            throw new IOException("Couldn't parse the ncc.html or .opf contents.", e);
        } finally {
            try {
                if (contents != null) {
                    contents.close();
                }
            } catch (IOException e) {
                //
            }
        }
        return specification.getBookInfo();
    }

    public static DaisyBookInfo readFromZipStream(InputStream zipContents) throws IOException {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N || Build.VERSION.SDK_INT == 0) {
            return readFromZipStream(zipContents, Charset.forName("MS932"));
        } else {
            return readFromZipStream(zipContents, null);
        }
    }

    public static DaisyBookInfo readFromZipStream(InputStream zipContents, Charset charset) throws IOException {
        ZipEntry zipEntry;
        ZipInputStream contents;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N || Build.VERSION.SDK_INT == 0) {
            contents = new ZipInputStream(zipContents, charset);
        } else {
            contents = new ZipInputStream(zipContents);
        }
        zipEntry = contents.getNextEntry();
        while (zipEntry != null) {
            String name = ZipSecurity.validateEntryName(zipEntry.getName());
            if (name.toLowerCase().endsWith("ncc.html")) {
                return readFromStreamWithName(new BufferedInputStream(contents), charset, name);
            } else if (name.toLowerCase().endsWith(".opf")) {
                return readFromStreamWithName(new BufferedInputStream(contents), charset, name);
            }
            zipEntry = contents.getNextEntry();
        }
        return null;
    }

    /**
     * ZIPファイルから ncc.html または .opf だけを直接読んで書誌情報を取得する。
     *
     * <p>{@link #readFromZipStream} は目的のエントリまで全エントリを展開・CRC走査するため、
     * 大きな音声ファイルが先頭にある書籍では非常に遅い。ZipFile のエントリ一覧から
     * 対象だけを開くことで、全データを走査せずに済む。</p>
     */
    public static DaisyBookInfo readFromZipFile(File zipFile, Charset charset) throws IOException {
        ZipFile zipContents;
        try {
            zipContents = new ZipFile(zipFile);
        } catch (ZipException e) {
            // 古いZIPでエントリ名がUTF-8でない場合はMS932で再試行する。
            zipContents = new ZipFile(zipFile, Charset.forName("MS932"));
        }
        try {
            Enumeration<? extends ZipEntry> entries = zipContents.entries();
            while (entries.hasMoreElements()) {
                ZipEntry zipEntry = entries.nextElement();
                if (zipEntry.isDirectory()) {
                    continue;
                }
                String name = ZipSecurity.validateEntryName(zipEntry.getName());
                String lowerName = name.toLowerCase(Locale.ROOT);
                if (lowerName.endsWith("ncc.html") || lowerName.endsWith(".opf")) {
                    try (InputStream input = new BufferedInputStream(zipContents.getInputStream(zipEntry))) {
                        return readFromStreamWithName(input, charset, name);
                    }
                }
            }
        } finally {
            zipContents.close();
        }
        return null;
    }

}
