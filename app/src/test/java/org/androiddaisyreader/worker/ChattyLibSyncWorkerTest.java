package org.androiddaisyreader.worker;

import org.androiddaisyreader.chattyconvert.model.Book;
import org.androiddaisyreader.chattyconvert.model.MyBoxBook;
import org.androiddaisyreader.model.DaisyBookInfo;
import org.androiddaisyreader.utils.Constants;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * ChattyLib の MY本箱＋共有書庫の一覧統合テスト。
 */
public class ChattyLibSyncWorkerTest {

    @Test
    public void buildMergedBookList_myBoxFirstAndDeduplicatesSharedLibrary() {
        MyBoxBook createdBook = new MyBoxBook(
                28022, 0, "新規作成本", "山田太郎",
                "uuid-1", "/chattybox/images/red_pdf.jpg",
                "https://chattylib.com/chattybox/books/read/28022", "token-1", "2026/12/13");
        MyBoxBook libraryInMyBox = new MyBoxBook(
                27964, 680, "共有書庫の本", "総務省",
                "", "/library/storage/cover/680/cover.jpg",
                "https://chattylib.com/chattybox/books/read/27964", "token-2", "2026/12/10");

        Book shared680 = new Book(680, "共有書庫の本", "総務省", "DAISY", "2026-12-10");
        Book shared381 = new Book(381, "銀河鉄道の夜", "宮沢賢治", "DAISY", "2026-08-13");
        Book shared123 = new Book(123, "別の本", "著者", "DAISY", "2026-01-01");

        List<DaisyBookInfo> result = ChattyLibSyncWorker.buildMergedBookList(
                Arrays.asList(createdBook, libraryInMyBox),
                Arrays.asList(shared680, shared381, shared123));

        assertEquals(4, result.size());

        // MY本箱の本が先頭（MY本箱の表示順）
        assertEquals("新規作成本", result.get(0).getTitle());
        assertEquals(Constants.CHATTYLIB_MYBOX_PREFIX + "28022", result.get(0).getPath());
        assertEquals("mybox-28022", result.get(0).getId());
        assertEquals(1, result.get(0).getSort());

        assertEquals("共有書庫の本", result.get(1).getTitle());
        assertEquals(Constants.CHATTYLIB_MYBOX_PREFIX + "27964", result.get(1).getPath());

        // 共有書庫からはMY本箱に入っている 680 を除外
        assertEquals("銀河鉄道の夜", result.get(2).getTitle());
        assertEquals(Constants.CHATTYLIB_LIBRARY_PREFIX + "381", result.get(2).getPath());
        assertEquals("別の本", result.get(3).getTitle());
        assertEquals(4, result.get(3).getSort());

        long shared680Count = result.stream()
                .filter(b -> b.getTitle().equals("共有書庫の本"))
                .count();
        assertEquals(1L, shared680Count);
    }

    @Test
    public void buildMergedBookList_handlesEmptyMyBox() {
        Book shared381 = new Book(381, "銀河鉄道の夜", "宮沢賢治", "DAISY", "2026-08-13");

        List<DaisyBookInfo> result = ChattyLibSyncWorker.buildMergedBookList(
                Collections.emptyList(), Collections.singletonList(shared381));

        assertEquals(1, result.size());
        assertEquals(Constants.CHATTYLIB_LIBRARY_PREFIX + "381", result.get(0).getPath());
        assertEquals(1, result.get(0).getSort());
    }

    @Test
    public void buildMergedBookList_handlesNullOrEmptyInputs() {
        List<DaisyBookInfo> result = ChattyLibSyncWorker.buildMergedBookList(null, null);
        assertTrue(result.isEmpty());
    }
}
