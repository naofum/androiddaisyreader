package org.androiddaisyreader.worker;

import android.content.Context;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import org.androiddaisyreader.chattyconvert.ChattyLibraryClient;
import org.androiddaisyreader.chattyconvert.model.Book;
import org.androiddaisyreader.chattyconvert.model.MyBoxBook;
import org.androiddaisyreader.model.DaisyBookInfo;
import org.androiddaisyreader.sqlite.SQLiteDaisyBookHelper;
import org.androiddaisyreader.utils.ChattyLibPreferences;
import org.androiddaisyreader.utils.Constants;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * ChattyLib の図書一覧をバックグラウンドで同期する Worker。
 * MainActivity 起動時に OneTimeWorkRequest で実行される。
 */
public class ChattyLibSyncWorker extends Worker {

    private static final String TAG = "ChattyLibSyncWorker";

    public ChattyLibSyncWorker(@NonNull Context context, @NonNull WorkerParameters params) {
        super(context, params);
    }

    @NonNull
    @Override
    public Result doWork() {
        Context context = getApplicationContext();

        // 認証情報を取得
        if (!ChattyLibPreferences.hasCredentials(context)) {
            Log.d(TAG, "ChattyLib credentials not configured, skipping sync");
            return Result.success();
        }

        String loginId = ChattyLibPreferences.getLoginId(context);
        String password = ChattyLibPreferences.getPassword(context);

        try (ChattyLibraryClient client = new ChattyLibraryClient(loginId, password)) {
            // ログイン + MY本箱一覧・共有DAISY書庫一覧取得
            client.login();
            List<MyBoxBook> myBoxBooks = client.getMyBoxBooks();
            List<Book> books = client.search();

            // MY本箱を先頭に、重複を除外して統合
            List<DaisyBookInfo> daisyBooks = buildMergedBookList(myBoxBooks, books);

            // DB に保存（トランザクション内で一括置換）
            SQLiteDaisyBookHelper sqlHelper = SQLiteDaisyBookHelper.getInstance(context);
            sqlHelper.replaceAllDaisyBooks(daisyBooks, Constants.TYPE_CHATTYLIB_BOOK);

            Log.i(TAG, "ChattyLib sync completed: " + daisyBooks.size() + " books ("
                    + myBoxBooks.size() + " in MY本箱)");
            return Result.success();

        } catch (Exception e) {
            Log.e(TAG, "ChattyLib sync failed", e);
            if (getRunAttemptCount() >= 2) {
                Log.w(TAG, "Max retry attempts reached, giving up");
                return Result.failure();
            }
            return Result.retry();
        }
    }

    /**
     * MY本箱の図書を先頭に並べ、共有DAISY書庫から重複（MY本箱に同じ図書が入っているもの）を除外して返す。
     * 並び順はそのまま DB の sort 値になる。
     */
    static List<DaisyBookInfo> buildMergedBookList(List<MyBoxBook> myBoxBooks,
                                                   List<Book> sharedBooks) {
        List<DaisyBookInfo> result = new ArrayList<>();
        Set<Integer> addedLibraryIds = new HashSet<>();
        int sort = 1;

        // 1. MY本箱の図書を先頭に表示
        if (myBoxBooks != null) {
            for (MyBoxBook myBoxBook : myBoxBooks) {
                if (myBoxBook.hasLibraryBookId()) {
                    addedLibraryIds.add(myBoxBook.getLibraryBookId());
                }
                DaisyBookInfo info = new DaisyBookInfo(
                        "mybox-" + myBoxBook.getMyBoxBookId(),
                        myBoxBook.getTitle(),
                        Constants.CHATTYLIB_MYBOX_PREFIX + myBoxBook.getMyBoxBookId(),
                        myBoxBook.getAuthor(),
                        "",
                        myBoxBook.getDate(),
                        sort++
                );
                result.add(info);
            }
        }

        // 2. 共有DAISY書庫の図書を重複なしで続ける
        if (sharedBooks != null) {
            for (Book book : sharedBooks) {
                if (!addedLibraryIds.add(book.getId())) {
                    continue;
                }
                DaisyBookInfo info = new DaisyBookInfo(
                        String.valueOf(book.getId()),
                        book.getTitle(),
                        Constants.CHATTYLIB_LIBRARY_PREFIX + book.getId(),
                        book.getAuthor(),
                        "",
                        book.getRegisteredDate(),
                        sort++
                );
                result.add(info);
            }
        }
        return result;
    }
}
