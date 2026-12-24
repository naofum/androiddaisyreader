package org.androiddaisyreader.utils;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import org.androiddaisyreader.apps.PrivateException;
import org.androiddaisyreader.model.BookContext;
import org.androiddaisyreader.model.DaisyBook;
import org.androiddaisyreader.model.DaisyBookInfo;
import org.androiddaisyreader.model.FileSystemContext;
import org.androiddaisyreader.model.NccSpecification;
import org.androiddaisyreader.model.Opf31Specification;
import org.androiddaisyreader.model.OpfSpecification;
import org.androiddaisyreader.model.ZippedBookContext;
import org.androiddaisyreader.model.ZippedBookInfo;
import org.androiddaisyreader.sqlite.SQLiteDaisyBookHelper;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Build;
import android.util.Log;

/**
 * @author LogiGear
 * @date Jul 15, 2013
 */

public class DaisyBookUtil {
    private static final String TAG = "DAISYBookUtil";
    /**
     * Search book with text.
     *
     * @param textSearch       the text search
     * @param listBook         the list recent books
     * @param listBookOriginal the list recent book original
     */
    public static List<DaisyBookInfo> searchBookWithText(CharSequence textSearch,
                                                         List<DaisyBookInfo> listBook, List<DaisyBookInfo> listBookOriginal) {
        listBook.clear();
        for (int i = 0; i < listBookOriginal.size(); i++) {
            if (listBookOriginal.get(i).getTitle().toString().toUpperCase(Locale.getDefault())
                    .contains(textSearch.toString().toUpperCase(Locale.getDefault()))) {
                listBook.add(listBookOriginal.get(i));
            }
        }
        return listBook;
    }

    /**
     * Get status of connection.
     *
     * @param context
     * @return status of connection
     */
    public static int getConnectivityStatus(Context context) {
        ConnectivityManager cm = (ConnectivityManager) context
                .getSystemService(Context.CONNECTIVITY_SERVICE);

        NetworkInfo activeNetwork = cm.getActiveNetworkInfo();
        if (null != activeNetwork) {
            if (activeNetwork.getType() == ConnectivityManager.TYPE_WIFI) {
                return Constants.CONNECT_TYPE_WIFI;
            }

            if (activeNetwork.getType() == ConnectivityManager.TYPE_MOBILE) {
                return Constants.CONNECT_TYPE_MOBILE;
            }
        }
        return Constants.CONNECT_TYPE_NOT_CONNECTED;
    }

    /**
     * Tests if the directory contains the essential root file for a Daisy book
     * Currently it's limited to checking for Daisy 2.02 books.
     *
     * @param folder for the directory to check
     * @return true if the directory is deemed to contain a Daisy Book, else
     * false.
     */

    public static boolean folderContainsDaisy202Book(File folder) {
        boolean result = false;
        if (folder.getAbsolutePath().endsWith(Constants.SUFFIX_ZIP_FILE)) {
            result = zipFileContainsDaisy202Book(folder.getAbsolutePath());
        } else {

            if (!folder.isDirectory()) {
                result = false;
            }

            if (folder.getAbsolutePath().contains(Constants.FILE_NCC_NAME_NOT_CAPS)) {
                result = true;
            }

            if (new File(folder, Constants.FILE_NCC_NAME_NOT_CAPS).exists()) {
                result = true;
            }
            // Minor hack to cope with the potential of ALL CAPS filename, as
            // per
            // http://www.daisy.org/z3986/specifications/daisy_202.html#ncc
            if (new File(folder, Constants.FILE_NCC_NAME_CAPS).exists()) {
                result = true;
            }
        }

        return result;
    }

    /**
     * Does the folder represent a DAISY 3.0 book?
     *
     * @param folder the folder
     * @return true, if successful
     */
    public static boolean folderContainsDaisy30Book(File folder) {
        boolean result = false;
        if (!folder.isDirectory()) {
            result = false;
        }
        String fileName = getOpfFileName(folder.getAbsolutePath());
        if (folder.getAbsolutePath().endsWith(Constants.SUFFIX_ZIP_FILE) || folder.getAbsolutePath().endsWith(Constants.SUFFIX_EPUB_FILE)) {
            fileName = getOpfFileNameInZipFolder(folder.getAbsolutePath());
        }
        if (fileName != null) {
            result = true;
        }
        return result;
    }

    /**
     * @param filename
     * @return true if the uri has a zip file daisy book, else false.
     */
    private static boolean zipFileContainsDaisy202Book(String filename) {
        ZipEntry entry;
        ZipFile zipContents = null;
        boolean found = false;
        try {
            zipContents = new ZipFile(filename, Charset.forName("ISO-8859-1"));
            Enumeration<? extends ZipEntry> e = zipContents.entries();
            while (e.hasMoreElements()) {
                entry = (ZipEntry) e.nextElement();
                if (entry.getName().contains(Constants.FILE_NCC_NAME_NOT_CAPS)
                        || entry.getName().contains(Constants.FILE_NCC_NAME_CAPS)) {
                    found = true;
                    break;
                }
            }
//            zipContents.close();
        } catch (IOException e) {
            Log.d("IOException", e.getMessage());
        } finally {
            try {
                if (zipContents != null) {
                    zipContents.close();
                }
            } catch (IOException e) {
                //
            }
        }
        return found;
    }

    /**
     * Gets the opf file name in zip folder.
     *
     * @param path the path
     * @return the opf file name in zip folder
     */
    public static String getOpfFileNameInZipFolder(String path, Context... context) {
        String zippedName = zipLogName(path);
        try {
            File zipFile;
            if (path.startsWith(Constants.PREFIX_CONTENT_SCHEME)) {
                // content:// URI はキャッシュ経由でZipFileとして開く
                zipFile = CacheHelper.copyToCache(context[0], path);
            } else {
                zipFile = new File(path);
            }
            return lookupOpfInZip(zipFile, Charset.forName("ISO-8859-1"),
                    "ISO-8859-1", zippedName);
        } catch (IOException e) {
            logZipOpfFailure(zippedName, "ISO-8859-1", e);
            return "";
        }
    }

    /**
     * Gets the opf file name in zip folder.
     *
     * @param path the path
     * @return the opf file name in zip folder
     */
    public static String getOpfFileNameInZipFolder(String path, Charset charset, Context... context) {
        String zippedName = zipLogName(path);
        try {
            if (path.startsWith(Constants.PREFIX_CONTENT_SCHEME)) {
                // content:// URI はキャッシュ経由でZipFileとして開く
                File cachedFile = CacheHelper.copyToCache(context[0], path);
                String charsetName = charset != null ? charset.name() : "UTF-8";
                return lookupOpfInZip(cachedFile, charset, charsetName, zippedName);
            } else {
                Charset effective = Charset.forName("ISO-8859-1");
                return lookupOpfInZip(new File(path), effective, effective.name(), zippedName);
            }
        } catch (IOException e) {
            String charsetName = charset != null ? charset.name() : "UTF-8";
            logZipOpfFailure(zippedName, charsetName, e);
            return "";
        }
    }

    private static String lookupOpfInZip(File zipFile, Charset charset, String charsetName,
                                         String zippedName) {
        String result = "";
        int entries = -1;
        long startedAt = System.currentTimeMillis();
        try (ZipFile zipContents = charset != null
                ? new ZipFile(zipFile, charset) : new ZipFile(zipFile)) {
            entries = zipContents.size();
            Enumeration<? extends ZipEntry> e = zipContents.entries();
            while (e.hasMoreElements()) {
                ZipEntry entry = e.nextElement();
                if (entry.getName().endsWith(".opf")) {
                    // フォルダー名はZIPの文字コード設定によって文字化けするため、
                    // ベース名だけを返す。ZippedBookContext.getResource は
                    // パス末尾一致でエントリを検索するので文字コードに依存しない。
                    result = entryBaseName(entry.getName());
                    break;
                }
            }
        } catch (IOException e) {
            logZipOpfFailure(zippedName, charsetName, e);
            return "";
        }

        Map<String, String> extras = new LinkedHashMap<>();
        extras.put("zip", zippedName);
        extras.put("charset", charsetName);
        extras.put("entries", String.valueOf(entries));
        extras.put("opf", result.isEmpty() ? "not_found" : result);
        extras.put("elapsedMs", String.valueOf(System.currentTimeMillis() - startedAt));
        LogFile.logContext(TAG, "zip opf search", extras);
        return result;
    }

    private static void logZipOpfFailure(String zippedName, String charsetName, IOException e) {
        Log.d("IOException", e.getMessage());
        Map<String, String> extras = new LinkedHashMap<>();
        extras.put("zip", zippedName);
        extras.put("charset", charsetName);
        extras.put("error", e.getClass().getSimpleName());
        LogFile.logContext(TAG, "zip opf search failed", extras);
    }

    private static String zipLogName(String path) {
        if (path == null) {
            return "";
        }
        String name = path;
        int query = name.indexOf('?');
        if (query >= 0) {
            name = name.substring(0, query);
        }
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        return name.length() > 100 ? name.substring(0, 100) + "..." : name;
    }

    private static String entryBaseName(String entryName) {
        if (entryName == null) {
            return "";
        }
        int slash = Math.max(entryName.lastIndexOf('/'), entryName.lastIndexOf('\\'));
        return slash >= 0 ? entryName.substring(slash + 1) : entryName;
    }

    /**
     * return the NccFileName for a given book's root folder.
     *
     * @param currentDirectory
     * @return the filename as a string if it exists, else null.
     */
    public static String getNccFileName(File currentDirectory) {
        if (new File(currentDirectory, Constants.FILE_NCC_NAME_NOT_CAPS).exists()) {
            return Constants.FILE_NCC_NAME_NOT_CAPS;
        }

        if (new File(currentDirectory, Constants.FILE_NCC_NAME_CAPS).exists()) {
            return Constants.FILE_NCC_NAME_CAPS;
        }

        return null;
    }

    /**
     * get book context from filename.
     *
     * @param filename
     * @return book context
     * @throws IOException
     */
    public static BookContext openBook(String filename, Context... context) throws IOException {
        BookContext bookContext = null;
        if (filename.startsWith(Constants.PREFIX_CONTENT_SCHEME)) {
            // content:// URI はZipFileで直接開けないため、キャッシュにコピーしてから開く
            java.io.File cachedFile = CacheHelper.copyToCache(context[0], filename);
            bookContext = new ZippedBookContext(cachedFile.getAbsolutePath());
        } else {
            File directory = new File(filename);
            boolean isDirectory = directory.isDirectory();
            if (isDirectory) {
                bookContext = new FileSystemContext(filename);
            } else {
                // TODO 20130329 (jharty): think through why I used getParent
                // previously.
                bookContext = new FileSystemContext(directory.getParent());
            }
            directory = null;
            if (filename.endsWith(Constants.SUFFIX_ZIP_FILE) || filename.endsWith(Constants.SUFFIX_EPUB_FILE)) {
                bookContext = new ZippedBookContext(filename);
            } else {
                directory = new File(filename);
                bookContext = new FileSystemContext(directory.getParent());
                directory = null;
            }
        }
        return bookContext;
    }

    /**
     * open book from path
     *
     * @param path
     * @return Daisy202Book
     */
    public static DaisyBook getDaisy202Book(String path, Context... context) throws IOException {
        InputStream contents = null;
        DaisyBook book = null;
        try {
            BookContext bookContext = openBook(path, context);
            contents = bookContext.getResource(Constants.FILE_NCC_NAME_NOT_CAPS);
            if (contents == null) {
                return null;
            }
            book = NccSpecification.readFromStream(contents);
        } finally {
            if (contents != null) {
                contents.close();
            }
        }
        return book;
    }

    /**
     * Gets the daisy30 book.
     *
     * @param path the path
     * @return the daisy30 book
     * @throws IOException Signals that an I/O exception has occurred.
     */
    public static DaisyBook getDaisy30Book(String path, Context... context) throws IOException {
        InputStream contents = null;
        DaisyBook book = null;
        String filename = "";
        BookContext bookContext = null;
        try {
            if (path.startsWith(Constants.PREFIX_CONTENT_SCHEME)) {
                bookContext = openBook(path, context);
                contents = bookContext.getResource(getOpfFileNameInZipFolder(path, context));
            } else if (path.endsWith(Constants.SUFFIX_ZIP_FILE) || path.endsWith(Constants.SUFFIX_EPUB_FILE)) {
                bookContext = openBook(path, context);
                contents = bookContext.getResource(getOpfFileNameInZipFolder(path, context));
            } else {
                filename = path + File.separator + getOpfFileName(path);
                bookContext = openBook(filename, context);
                contents = bookContext.getResource(getOpfFileName(path));
            }
            if (contents != null) {
                // content:// URI の場合は拡張子がないため、キャッシュファイルの拡張子で判定
                boolean isEpub = path.endsWith(Constants.SUFFIX_EPUB_FILE);
                if (!isEpub && path.startsWith(Constants.PREFIX_CONTENT_SCHEME)) {
                    String cachedPath = CacheHelper.getCachedPath(context[0], path);
                    if (cachedPath != null && cachedPath.endsWith(Constants.SUFFIX_EPUB_FILE)) {
                        isEpub = true;
                    }
                    // キャッシュファイルの拡張子でも判定できない場合、URIに "epub" が含まれるかで判定
                    if (!isEpub && path.toLowerCase().contains("epub")) {
                        isEpub = true;
                    }
                }
                if (isEpub) {
                    book = Opf31Specification.readFromStream(contents, bookContext);
                } else {
                    book = OpfSpecification.readFromStream(contents, bookContext);
                }
            }
        } finally {
            if (contents != null) {
                contents.close();
            }
        }
        return book;
    }

    /**
     * Gets the opf file name.
     *
     * @param path the folder contains file opf.
     * @return the opf file name
     */
    public static String getOpfFileName(String path) {
        String fileName = null;
        File folder = new File(path);
        if (folder.isDirectory()) {
            File[] listOfFiles = folder.listFiles();
            if (listOfFiles != null) {
                for (File file : listOfFiles) {
                    if (file.isFile() && file.getName().endsWith(".opf")) {
                        fileName = file.getName();
                        break;
                    }
                }
            }
        }
        return fileName;
    }


    /**
     * Gets the daisy book.
     *
     * @param path   the path
     * @param isLoop the is loop
     * @return the daisy book
     */
    public static List<String> getDaisyBook(File path, boolean isLoop) {
        List<String> result = new ArrayList<String>();
        getDaisyBookRecursive(path, result);
        return result;
    }

    private static void getDaisyBookRecursive(File path, List<String> result) {
        if (folderContainsDaisy202Book(path) || folderContainsDaisy30Book(path)) {
            result.add(path.getAbsolutePath());
        } else if (path.listFiles() != null) {
            File[] files = path.listFiles();
            for (File file : files) {
                if (folderContainsDaisy202Book(file) || folderContainsDaisy30Book(file)) {
                    result.add(file.getAbsolutePath());
                } else if (file.isDirectory()) {
                    getDaisyBookRecursive(file, result);
                }
            }
        }
    }

    /**
     * Find daisy format.
     *
     * @param path the path
     * @return the int
     */
    public static int findDaisyFormat(String path, Context... context) {
        int result = 0;
        if (path.startsWith(Constants.PREFIX_CONTENT_SCHEME)) {
            InputStream contents = null;
            Log.d(TAG, path);
            if (context != null && context.length > 0) {
                try {
                    BookContext bookContext = openBook(path, context[0]);
                    contents = bookContext.getResource("ncc.html");
                } catch (IOException e) {
                    //
                }
            }
            if (contents == null) {
                result = Constants.DAISY_30_FORMAT;
            } else {
                result = Constants.DAISY_202_FORMAT;
            }
        } else {
            File file = new File(path);
            if (folderContainsDaisy202Book(new File(path))) {
                result = Constants.DAISY_202_FORMAT;
            } else if (folderContainsDaisy30Book(file)) {
                result = Constants.DAISY_30_FORMAT;
            }
        }
        return result;
    }

    /**
     * Adds the recent book to sql lite.
     *
     * @param daisyBook the daisy book
     */
    public static void addRecentBookToSQLite(DaisyBookInfo daisyBook, int numberOfRecentBooks,
                                             SQLiteDaisyBookHelper sql) {
        if (numberOfRecentBooks > 0) {
            int lastestIdRecentBooks = 0;
            List<DaisyBookInfo> recentBooks = sql.getAllDaisyBook(Constants.TYPE_RECENT_BOOK);
            if (recentBooks.size() > 0) {
                lastestIdRecentBooks = recentBooks.get(0).getSort();
            }
            if (sql.isExists(daisyBook.getTitle(), Constants.TYPE_RECENT_BOOK)) {
                DaisyBookInfo existing = sql.getDaisyBookByTitle(daisyBook.getTitle(),
                        Constants.TYPE_RECENT_BOOK);
                if (existing != null) {
                    sql.deleteDaisyBook(existing.getId());
                }
            }
            daisyBook.setSort(lastestIdRecentBooks + 1);
            sql.addDaisyBook(daisyBook, Constants.TYPE_RECENT_BOOK);
        }
    }

    public String getBookTitle(String path, Context context) throws PrivateException {
        DaisyBook daisyBook = null;
        String titleOfBook = "";
        try {
            if (path.startsWith(Constants.PREFIX_CONTENT_SCHEME)) {
                // content:// URI はキャッシュしてからZipFileで対象エントリだけを読む
                // （ZipInputStreamで全エントリを走査すると大きな音声付き書籍で遅い）。
                java.io.File cachedFile = CacheHelper.copyToCache(context, path);
                DaisyBookInfo bookInfo = ZippedBookInfo.readFromZipFile(cachedFile, Charset.forName("MS932"));
                titleOfBook = (bookInfo != null && bookInfo.getTitle() != null) ? bookInfo.getTitle() : "";
            } else {
                if (DaisyBookUtil.findDaisyFormat(path) == Constants.DAISY_202_FORMAT) {
                    daisyBook = DaisyBookUtil.getDaisy202Book(path, context);
                }
                // DAISY 2.02 で読めなかった場合は DAISY 3.0 / EPUB で試行
                if (daisyBook == null) {
                    daisyBook = DaisyBookUtil.getDaisy30Book(path, context);
                }
                if (daisyBook != null) {
                    titleOfBook = daisyBook.getTitle() == null ? "" : daisyBook.getTitle();
                }
            }
        } catch (IllegalArgumentException iae) {
            try {
                if (path.startsWith(Constants.PREFIX_CONTENT_SCHEME)) {
                    java.io.File cachedFile = CacheHelper.copyToCache(context, path);
                    DaisyBookInfo bookInfo = ZippedBookInfo.readFromZipFile(cachedFile, Charset.defaultCharset());
                    titleOfBook = (bookInfo != null && bookInfo.getTitle() != null) ? bookInfo.getTitle() : "";
                }
            } catch (IOException ie) {
                throw new PrivateException(ie, context, path);
            }
        } catch (Exception e) {
            PrivateException ex = new PrivateException(e, context, path);
            throw ex;
        }
        return titleOfBook;
    }
}
