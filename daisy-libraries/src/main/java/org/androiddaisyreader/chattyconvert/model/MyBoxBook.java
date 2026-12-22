package org.androiddaisyreader.chattyconvert.model;

/**
 * ChattyLib の MY本箱にある図書1件分を表すデータクラス。
 * MY本箱ページの div.eachBook から取得する。
 */
public class MyBoxBook {

    private final int myBoxBookId;
    private final int libraryBookId;
    private final String title;
    private final String author;
    private final String uuid;
    private final String coverUrl;
    private final String readUrl;
    private final String deleteToken;
    private final String date;

    public MyBoxBook(int myBoxBookId, int libraryBookId, String title, String author,
                     String uuid, String coverUrl, String readUrl, String deleteToken,
                     String date) {
        this.myBoxBookId = myBoxBookId;
        this.libraryBookId = libraryBookId;
        this.title = title;
        this.author = author;
        this.uuid = uuid;
        this.coverUrl = coverUrl;
        this.readUrl = readUrl;
        this.deleteToken = deleteToken;
        this.date = date;
    }

    /** MY本箱側の図書ID（data-book-id / read URL の末尾ID）。 */
    public int getMyBoxBookId() {
        return myBoxBookId;
    }

    /** 共有DAISY書庫側の図書ID。表紙URLから取得できない場合は 0。 */
    public int getLibraryBookId() {
        return libraryBookId;
    }

    public boolean hasLibraryBookId() {
        return libraryBookId > 0;
    }

    public String getTitle() {
        return title;
    }

    public String getAuthor() {
        return author;
    }

    public String getUuid() {
        return uuid;
    }

    public String getCoverUrl() {
        return coverUrl;
    }

    public String getReadUrl() {
        return readUrl;
    }

    public String getDeleteToken() {
        return deleteToken;
    }

    public String getDate() {
        return date;
    }
}
