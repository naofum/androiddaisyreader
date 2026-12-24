package org.androiddaisyreader.apps;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.androiddaisyreader.adapter.DaisyBookPagingAdapter;
import org.androiddaisyreader.base.DaisyEbookReaderBaseActivity;
import org.androiddaisyreader.download.DownloadProgressListener;
import org.androiddaisyreader.help.DaisyReaderHelpDetailActivity;
import org.androiddaisyreader.help.HelpContent;
import org.androiddaisyreader.model.DaisyBookInfo;
import org.androiddaisyreader.player.IntentController;
import org.androiddaisyreader.sapieconvert.SapieLibraryClient;
import org.androiddaisyreader.sapieconvert.exception.SapieLibraryException;
import org.androiddaisyreader.sapieconvert.model.Book;
import org.androiddaisyreader.sapieconvert.model.SearchResult;
import org.androiddaisyreader.sqlite.SQLiteDaisyBookHelper;
import org.androiddaisyreader.utils.Constants;
import org.androiddaisyreader.utils.DaisyBookUtil;
import org.androiddaisyreader.utils.LogFile;
import org.androiddaisyreader.utils.SapiePreferences;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.Spannable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.Toast;

import com.github.naofum.androiddaisyreader.R;

/**
 * サピエ図書館のデイジーデータ検索・ダウンロード画面。
 * タイトル・著者を1語で検索する簡易検索（1つの検索窓）と、ページング対応の一覧を提供する。
 * 検索は2文字以上を対象とし、IME変換中は自動検索を抑止する。
 */
@SuppressLint("NewApi")
public class DaisyReaderSapieBooksActivity extends DaisyEbookReaderBaseActivity {

    private static final String TAG = "SapieBooks";
    private static final int PAGE_SIZE = 50;
    /** 検索を実行する最小文字数。1文字はサーバー側でも重く対象が絞れないため行わない。 */
    private static final int MIN_QUERY_LENGTH = 2;
    /** 検索入力のデバウンス（ms）。 */
    private static final long SEARCH_DEBOUNCE_MS = 800;
    private static final int CLICK_ID_DOWNLOAD_CANCEL = 100004;

    private SQLiteDaisyBookHelper mSql;
    private DaisyBookPagingAdapter mPagingAdapter;
    private DaisyBookInfo mDaisyBook;

    private EditText mTextSearch;

    // Paging
    private final ExecutorService pagingExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService downloadExecutor = Executors.newSingleThreadExecutor();
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private DownloadProgressController downloadProgress;
    private final AtomicBoolean downloading = new AtomicBoolean(false);
    private volatile SapieLibraryClient activeDownloadClient;
    private volatile boolean isLoadingMore = false;
    private volatile boolean hasMoreData = true;
    private volatile int currentPage = 0;
    private volatile String currentSessionToken = "";
    private volatile String currentRtnme = "";
    // 検索世代カウンター。新しいreset検索が始まると加算し、
    // 古い検索の結果やトーストが遅れて反映されるのを防ぐ。
    private volatile int searchGeneration = 0;

    // 検索とダウンロードで同一のセッション(Cookie)を共有するためのクライアント。
    // サピエのトークン(S00221)は発行時のCookieセッションに紐づくため、
    // 検索時とダウンロード時で別インスタンスを使うと「セッションが無効」になる。
    private volatile SapieLibraryClient sharedClient;

    // bookId -> ダウンロードフォーム(download.aspx 用の hidden input 一式)。
    // 検索結果パース時に保持し、ダウンロード時にそのままPOSTする。
    private final java.util.Map<String, java.util.Map<String, String>> downloadForms =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 共有クライアントを取得する（なければ生成）。
     * 認証情報があればログイン可能なクライアントを、なければゲストクライアントを返す。
     */
    private synchronized SapieLibraryClient getSharedClient() {
        if (sharedClient == null) {
            String loginId = SapiePreferences.getLoginId(getApplicationContext());
            String password = SapiePreferences.getPassword(getApplicationContext());
            Log.i(TAG, "getSharedClient: creating client, hasCredentials="
                    + (loginId != null && !loginId.isEmpty()));
            // 検索はゲストセッションで行う（会員ログイン後のセッションだと
            // ゲスト用検索CGIが0件を返すため、ここではログインしない）。
            // ログインはダウンロード時に同一クライアント上で遅延実行し、
            // 同一Cookieセッションを維持することでトークン整合性を保つ。
            sharedClient = new SapieLibraryClient(
                    loginId != null ? loginId : "",
                    password != null ? password : "");
        }
        return sharedClient;
    }

    /**
     * 共有クライアントを破棄する（検索条件リセット時などにセッションを作り直すため）。
     */
    private synchronized void resetSharedClient() {
        if (sharedClient != null) {
            try {
                sharedClient.close();
            } catch (Exception ignored) {
            }
            sharedClient = null;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_sapie_books);

        mTextSearch = findViewById(R.id.edit_text_search);
        downloadProgress = new DownloadProgressController(this);
        View downloadCancelButton = findViewById(R.id.download_cancel_button);
        downloadCancelButton.setOnClickListener(v -> {
            if (handleClickItem(CLICK_ID_DOWNLOAD_CANCEL)) {
                cancelDownload();
            } else {
                speakTextOnHandler(getString(R.string.sapie_download_cancel));
            }
        });

        String websiteName = getIntent().getStringExtra(Constants.NAME_WEBSITE);

        mSql = SQLiteDaisyBookHelper.getInstance(this);

        androidx.recyclerview.widget.RecyclerView recyclerView =
                findViewById(R.id.recycler_view_sapie_books);
        androidx.recyclerview.widget.LinearLayoutManager layoutManager =
                new androidx.recyclerview.widget.LinearLayoutManager(this);
        recyclerView.setLayoutManager(layoutManager);
        mPagingAdapter = new DaisyBookPagingAdapter((book, position) -> {
            mDaisyBook = book;
            boolean isDoubleTap = handleClickItem(position);
            if (isDoubleTap) {
                downloadABook(position);
            } else {
                speakTextOnHandler(book.getTitle());
            }
        });
        recyclerView.setAdapter(mPagingAdapter);

        recyclerView.addOnScrollListener(new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(androidx.recyclerview.widget.RecyclerView rv, int dx, int dy) {
                super.onScrolled(rv, dx, dy);
                if (dy <= 0) return;
                int totalItemCount = layoutManager.getItemCount();
                int lastVisibleItem = layoutManager.findLastVisibleItemPosition();
                if (lastVisibleItem >= totalItemCount - 10) {
                    loadMoreData();
                }
            }
        });

        // 検索窓のウォッチャーは onCreate で一度だけ設定する。
        // onResume で設定すると画面復帰のたびに多重登録され、
        // 1回の入力で複数回検索が走ってしまう。
        setupSearchWatchers();

        // 初回データロード（空検索）
        loadPagingData();

        getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        getSupportActionBar().setTitle(websiteName != null && !websiteName.isEmpty()
                ? websiteName : getString(R.string.sapie_books));
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        menu.add(0, Constants.SUBMENU_HELP, 1, R.string.submenu_help)
                .setIcon(R.drawable.ic_menu_help)
                .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
            case Constants.SUBMENU_HELP:
                DaisyReaderHelpDetailActivity.open(this, HelpContent.ID_SAPIE_LIBRARY);
                return true;
            case android.R.id.home:
                backToTopScreen();
                break;
            default:
                return super.onOptionsItemSelected(item);
        }
        return false;
    }

    private void setupSearchWatchers() {
        TextWatcher watcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                // 入力が変わるたびに前回の予約をキャンセルする
                searchHandler.removeCallbacksAndMessages(null);
                // IME 変換中は自動検索しない（変換確定後に発火させる）
                if (isComposing(s)) {
                    return;
                }
                // デバウンス: Web検索なので入力が落ち着くまで待つ（連打でAPIを叩かない）
                searchHandler.postDelayed(() -> loadPagingData(), SEARCH_DEBOUNCE_MS);
            }
        };
        mTextSearch.addTextChangedListener(watcher);

        // IME の「検索」アクションで即検索する
        mTextSearch.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        mTextSearch.setOnEditorActionListener((v, actionId, event) -> {
            boolean isSearch = actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN);
            if (!isSearch) {
                return false;
            }
            // 変換中は確定操作を優先し、ここでは検索しない
            if (isComposing(mTextSearch.getText())) {
                return false;
            }
            searchHandler.removeCallbacksAndMessages(null);
            loadPagingData();
            hideKeyboard();
            return true;
        });
    }

    /**
     * IME の変換中かどうか（変換中は自動検索を抑止する）。
     */
    private boolean isComposing(CharSequence text) {
        if (!(text instanceof Spannable)) {
            return false;
        }
        Spannable spannable = (Spannable) text;
        return BaseInputConnection.getComposingSpanStart(spannable) != -1
                || BaseInputConnection.getComposingSpanEnd(spannable) != -1;
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(mTextSearch.getWindowToken(), 0);
        }
    }

    /**
     * 初回/検索条件変更時のデータロード（1ページ目）。
     */
    private void loadPagingData() {
        final String query = mTextSearch.getText().toString().trim();
        // 新しい条件を優先するため、先に世代を進めてから実行中の検索をキャンセルする
        final int generation = ++searchGeneration;
        cancelInFlightSearch();

        if (query.length() < MIN_QUERY_LENGTH) {
            // 2文字未満は検索しない（初期は何も表示しない）
            if (query.length() == 1) {
                Toast.makeText(DaisyReaderSapieBooksActivity.this,
                        getString(R.string.sapie_search_min_length), Toast.LENGTH_SHORT).show();
            }
            mPagingAdapter.submitList(new ArrayList<>());
            return;
        }

        pagingExecutor.execute(() -> doSearch(query, true, generation));
    }

    /**
     * 実行中の検索があればキャンセルする（新しい検索条件を優先するため）。
     */
    private void cancelInFlightSearch() {
        SapieLibraryClient client = sharedClient;
        if (client != null) {
            client.cancelSearch();
        }
    }

    /**
     * スクロール時の追加ページロード。
     */
    private void loadMoreData() {
        final String query = mTextSearch.getText().toString().trim();
        final int generation = searchGeneration;
        pagingExecutor.execute(() -> doSearch(query, false, generation));
    }

    /**
     * 検索を実行して一覧を更新する。
     * ページング状態はすべてこの単一スレッド上でのみ更新する。
     *
     * @param query タイトル・著者の検索語（空可）
     * @param reset true の場合は1ページ目から検索し直す
     */
    private void doSearch(String query, boolean reset, int generation) {
        // 既に新しい検索が始まっていれば、この(古い)検索は破棄する
        if (generation != searchGeneration) {
            return;
        }
        if (reset) {
            currentPage = 0;
            currentSessionToken = "";
            currentRtnme = "";
            hasMoreData = true;
            isLoadingMore = false;
            // 検索条件が変わると旧ダウンロードフォーム(セッション固有値)は無効になるのでクリア
            downloadForms.clear();
            // 注意: ここでセッション(sharedClient)は破棄しない。
            // 破棄すると検索条件を変えるたびにブロッキングな再ログインが走り、
            // 検索結果の表示が極端に遅くなる。トークンのみリセットすれば十分。
        } else {
            if (isLoadingMore || !hasMoreData) return;
            isLoadingMore = true;
        }

        int page = reset ? 1 : currentPage + 1;
        try {
            // 検索とダウンロードで同一セッションを共有する（クライアントは閉じない）
            Log.i(TAG, "doSearch: start query='" + query
                    + "' page=" + page + " reset=" + reset + " gen=" + generation);
            SapieLibraryClient client = getSharedClient();
            long t0 = System.currentTimeMillis();
            SearchResult result = client.search(query, page,
                    currentSessionToken, currentRtnme);
            Log.i(TAG, "doSearch: search returned " + result.getBooks().size()
                    + " books (total=" + result.getTotalCount() + ", hasNext="
                    + result.isHasNext() + ") in " + (System.currentTimeMillis() - t0) + "ms");

            // 検索中に新しい検索が始まっていたら結果を捨てる
            if (generation != searchGeneration) {
                isLoadingMore = false;
                return;
            }

            currentPage = result.getPage();
            currentSessionToken = result.getSessionToken();
            currentRtnme = result.getRtnme();
            hasMoreData = result.isHasNext();
            isLoadingMore = false;

            List<DaisyBookInfo> books = toDaisyBooks(result, page);
            runOnUiThread(() -> {
                // UI反映直前にも世代を確認する
                if (generation != searchGeneration) {
                    return;
                }
                if (reset) {
                    mPagingAdapter.submitList(books);
                    if (books.isEmpty()) {
                        Toast.makeText(DaisyReaderSapieBooksActivity.this,
                                getString(R.string.sapie_search_no_result), Toast.LENGTH_SHORT).show();
                    }
                } else if (!books.isEmpty()) {
                    List<DaisyBookInfo> currentList =
                            new ArrayList<>(mPagingAdapter.getCurrentList());
                    currentList.addAll(books);
                    mPagingAdapter.submitList(currentList);
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "Search failed", e);
            org.androiddaisyreader.utils.LogFile.e(TAG, "Search failed", e);
            isLoadingMore = false;
            if (generation != searchGeneration) {
                return;
            }
            runOnUiThread(() -> {
                if (generation != searchGeneration) {
                    return;
                }
                Toast.makeText(DaisyReaderSapieBooksActivity.this,
                        getString(R.string.error_cannot_dowload), Toast.LENGTH_LONG).show();
            });
        }
    }

    /**
     * 検索結果をDaisyBookInfoリストに変換する。
     */
    private List<DaisyBookInfo> toDaisyBooks(SearchResult result, int page) {
        List<DaisyBookInfo> books = new ArrayList<>();
        int sort = (page - 1) * PAGE_SIZE + 1;
        for (Book book : result.getBooks()) {
            DaisyBookInfo info = new DaisyBookInfo(
                    book.getId(),
                    book.getTitle(),
                    "sapie://" + book.getId(),
                    book.getAuthor(),
                    book.getLibrary(),
                    book.getPublisher(),
                    sort++
            );
            books.add(info);
            // ダウンロードフォームを bookId で引けるよう保持する
            java.util.Map<String, String> form = book.getDownloadForm();
            if (form != null && !form.isEmpty()) {
                downloadForms.put(book.getId(), form);
            }
        }
        return books;
    }

    @Override
    protected void onResume() {
        super.onResume();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (downloadProgress != null) {
            downloadProgress.cancelForDestroy();
        }
        // 画面終了時もダウンロードを中断する。部分ファイル削除はバックグラウンド処理側で行う。
        SapieLibraryClient active = activeDownloadClient;
        if (active != null) {
            active.cancelDownload();
        }
        SapieLibraryClient shared;
        synchronized (this) {
            shared = sharedClient;
            sharedClient = null;
            if (shared != null) {
                shared.cancelSearch();
                if (downloading.get()) {
                    shared.cancelDownload();
                }
            }
        }
        searchHandler.removeCallbacksAndMessages(null);
        pagingExecutor.shutdown();
        downloadExecutor.shutdown();

        // ダウンロード処理の後始末が終わってからクライアントを閉じる。
        if (shared == null) {
            return;
        }
        Thread closer = new Thread(() -> {
            try {
                downloadExecutor.awaitTermination(30, TimeUnit.SECONDS);
                pagingExecutor.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                downloadExecutor.shutdownNow();
                pagingExecutor.shutdownNow();
                try {
                    shared.close();
                } catch (Exception ignored) {
                    // クローズ失敗は無視
                }
            }
        }, "SapieLibraryClient-close");
        closer.setDaemon(true);
        closer.start();
    }

    /** ダウンロードのキャンセル。実行中の通信を中断する。UI スレッドから呼ぶ。 */
    private void cancelDownload() {
        if (!downloadProgress.beginCancel()) {
            return;
        }
        SapieLibraryClient client = activeDownloadClient;
        if (client != null) {
            client.cancelDownload();
        } else {
            SapieLibraryClient shared = sharedClient;
            if (shared != null) {
                shared.cancelDownload();
            }
        }
    }

    /** 画面終了後に生成された共有クライアントを、同一インスタンスなら閉じて破棄する。 */
    private synchronized void closeSharedClientIfSame(SapieLibraryClient client) {
        if (sharedClient == client) {
            sharedClient = null;
            try {
                client.close();
            } catch (Exception ignored) {
                // クローズ失敗は無視
            }
        }
    }

    private void downloadABook(int position) {
        boolean isConnected = DaisyBookUtil.getConnectivityStatus(this)
                != Constants.CONNECT_TYPE_NOT_CONNECTED;
        IntentController intent = new IntentController(this);
        if (!isConnected) {
            intent.pushToDialog(
                    getString(R.string.error_connect_internet),
                    getString(R.string.error_title), R.raw.error,
                    false, false, null);
            return;
        }

        if (mDaisyBook == null) return;
        String bookPath = mDaisyBook.getPath();
        if (bookPath == null || !bookPath.startsWith("sapie://")) return;

        final String bookId = bookPath.replace("sapie://", "");
        final String bookTitle = mDaisyBook.getTitle();
        final java.util.Map<String, String> downloadForm = downloadForms.get(bookId);
        if (downloadForm == null || downloadForm.isEmpty()) {
            Log.e(TAG, "No download form for bookId=" + bookId + " (再検索が必要)");
            speakText(getString(R.string.error_cannot_dowload));
            showErrorWithLogSend(R.string.error_cannot_dowload);
            return;
        }
        // 取り違え切り分け用: どの本を、どのフォームで落とすのかを記録する。
        Log.i(TAG, "download: bookId=" + bookId + ", title=" + bookTitle
                + ", formS00224=" + downloadForm.get("S00224")
                + ", formS00215=" + downloadForm.get("S00215")
                + ", formS00101=" + downloadForm.get("S00101")
                + ", bookIdMatch=" + bookId.equals(downloadForm.get("S00224")));
        Map<String, String> startExtras = new LinkedHashMap<>();
        startExtras.put("bookId", bookId);
        startExtras.put("title", bookTitle);
        startExtras.put("formS00101", String.valueOf(downloadForm.get("S00101")));
        startExtras.put("formS00202", String.valueOf(downloadForm.get("S00202")));
        startExtras.put("formS00215", String.valueOf(downloadForm.get("S00215")));
        startExtras.put("formS00222", String.valueOf(downloadForm.get("S00222")));
        startExtras.put("formS00224", String.valueOf(downloadForm.get("S00224")));
        startExtras.put("bookIdMatch", String.valueOf(bookId.equals(downloadForm.get("S00224"))));
        LogFile.logContext(TAG, "Sapie download request", startExtras);

        if (!downloading.compareAndSet(false, true)) {
            return;
        }
        downloadProgress.show();
        Toast.makeText(this, getString(R.string.message_downloading_file), Toast.LENGTH_SHORT).show();
        speakText(getString(R.string.message_downloading_file));

        downloadExecutor.execute(() -> {
            File downloadedFile = null;
            try {
                if (downloadProgress.isCancelled()) {
                    throw new java.io.IOException("Download cancelled");
                }
                File tempDir = new File(getCacheDir(), "sapie");
                if (!tempDir.exists()) tempDir.mkdirs();

                // 検索と同一のセッション(Cookie)を使って、検索結果に埋め込まれていた
                // ダウンロードフォームをそのまま download.aspx へPOSTする。
                SapieLibraryClient client = getSharedClient();
                if (downloadProgress.isCancelled()) {
                    if (isFinishing() || isDestroyed()) {
                        closeSharedClientIfSame(client);
                    }
                    throw new java.io.IOException("Download cancelled");
                }
                client.resetDownloadCancellation();
                activeDownloadClient = client;
                if (downloadProgress.isCancelled()) {
                    if (isFinishing() || isDestroyed()) {
                        closeSharedClientIfSame(client);
                    }
                    throw new java.io.IOException("Download cancelled");
                }
                DownloadProgressListener listener = downloadProgress::onProgress;
                downloadedFile = client.download(downloadForm, tempDir, listener);
                activeDownloadClient = null;
                if (downloadProgress.isCancelled()) {
                    downloadedFile.delete();
                    downloadedFile = null;
                    throw new java.io.IOException("Download cancelled");
                }

                // 通信完了。ローカル保存中は進捗不明のため不確定表示にする。
                downloadProgress.setFinalizing();

                String safeTitle = bookTitle.replaceAll("[\\\\/:*?\"<>|]", "_");
                String fileName = safeTitle + fileExtensionOf(downloadedFile);
                String mimeType = fileName.endsWith(".zip") ? "application/zip" : "application/octet-stream";
                long downloadedSize = downloadedFile.length();
                Uri savedUri = saveToDownloadsAndMediaStore(downloadedFile, fileName, mimeType);
                String savedPath = (savedUri != null) ? savedUri.toString() : downloadedFile.getAbsolutePath();

                DaisyBookInfo updatedInfo = new DaisyBookInfo(
                        mDaisyBook.getId(), bookTitle,
                        savedPath,
                        mDaisyBook.getAuthor(), mDaisyBook.getPublisher(),
                        mDaisyBook.getDate(), mDaisyBook.getSort());
                mSql.addOrReplaceDaisyBook(updatedInfo, Constants.TYPE_DOWNLOADED_BOOK);
                DaisyBookUtil.addRecentBookToSQLite(updatedInfo,
                        Constants.NUMBER_OF_RECENTBOOK_DEFAULT, mSql);

                downloadedFile.delete();
                downloadedFile = null;

                Map<String, String> savedExtras = new LinkedHashMap<>();
                savedExtras.put("bookId", bookId);
                savedExtras.put("fileName", fileName);
                savedExtras.put("size", String.valueOf(downloadedSize));
                savedExtras.put("mimeType", mimeType);
                savedExtras.put("savedToMediaStore", String.valueOf(savedUri != null));
                LogFile.logContext(TAG, "Sapie download saved", savedExtras);

                showDownloadCompleteNotification(fileName, savedUri);

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    Toast.makeText(DaisyReaderSapieBooksActivity.this,
                            getString(R.string.message_download_complete), Toast.LENGTH_SHORT).show();
                    Intent downloaded = new Intent(DaisyReaderSapieBooksActivity.this,
                            DaisyReaderDownloadedBooks.class);
                    startActivity(downloaded);
                });
            } catch (Exception e) {
                if (downloadedFile != null) {
                    downloadedFile.delete();
                }
                if (downloadProgress.isCancelled()) {
                    Log.i(TAG, "Sapie download cancelled: bookId=" + bookId);
                    Map<String, String> cancelExtras = new LinkedHashMap<>();
                    cancelExtras.put("bookId", bookId);
                    cancelExtras.put("title", bookTitle);
                    LogFile.logContext(TAG, "Sapie download cancelled", cancelExtras);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        String message = getString(R.string.sapie_download_canceled);
                        Toast.makeText(DaisyReaderSapieBooksActivity.this,
                                message, Toast.LENGTH_LONG).show();
                        speakText(message);
                    });
                } else {
                    Log.e(TAG, "Download failed", e);
                    Map<String, String> failureExtras = new LinkedHashMap<>();
                    failureExtras.put("bookId", bookId);
                    failureExtras.put("title", bookTitle);
                    if (e instanceof SapieLibraryException) {
                        failureExtras.putAll(((SapieLibraryException) e).getDiagnostics());
                    } else {
                        failureExtras.put("error", e.getClass().getSimpleName());
                    }
                    LogFile.logContext(TAG, "Sapie download failed", failureExtras);
                    LogFile.e(TAG, "Sapie download failed: bookId=" + bookId, e);
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        speakText(getString(R.string.error_cannot_dowload));
                        showErrorWithLogSend(getString(R.string.error_cannot_dowload), e, failureExtras);
                    });
                }
            } finally {
                activeDownloadClient = null;
                downloading.set(false);
                downloadProgress.hide();
            }
        });
    }

    private String fileExtensionOf(File file) {
        String name = file.getName();
        int idx = name.lastIndexOf('.');
        return idx >= 0 ? name.substring(idx) : ".zip";
    }

    /**
     * ダウンロードしたファイルを公開 Downloads フォルダーに保存し、MediaStore に登録する。
     */
    private Uri saveToDownloadsAndMediaStore(File sourceFile, String fileName, String mimeType) {
        android.content.ContentResolver resolver = getContentResolver();

        String selection = android.provider.MediaStore.Downloads.DISPLAY_NAME + "=? AND "
                + android.provider.MediaStore.Downloads.RELATIVE_PATH + "=?";
        String[] selectionArgs = new String[]{
                fileName,
                android.os.Environment.DIRECTORY_DOWNLOADS + "/DaisyReader/"
        };
        try {
            resolver.delete(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    selection, selectionArgs);
        } catch (Exception e) {
            // ignore
        }

        android.content.ContentValues values = new android.content.ContentValues();
        values.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, fileName);
        values.put(android.provider.MediaStore.Downloads.MIME_TYPE, mimeType);
        values.put(android.provider.MediaStore.Downloads.RELATIVE_PATH,
                android.os.Environment.DIRECTORY_DOWNLOADS + "/DaisyReader");

        Uri uri = resolver.insert(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            Log.e(TAG, "Failed to create MediaStore entry");
            return null;
        }

        try (java.io.InputStream in = new java.io.FileInputStream(sourceFile);
             java.io.OutputStream out = resolver.openOutputStream(uri)) {
            if (out == null) {
                resolver.delete(uri, null, null);
                return null;
            }
            byte[] buffer = new byte[8192];
            int bytesRead;
            while ((bytesRead = in.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
            }
            out.flush();
        } catch (java.io.IOException e) {
            Log.e(TAG, "Failed to copy to Downloads", e);
            resolver.delete(uri, null, null);
            return null;
        }

        return uri;
    }

    /**
     * ダウンロード完了の通知を表示する。タップで書籍を開く。
     */
    private void showDownloadCompleteNotification(String fileName, Uri fileUri) {
        String channelId = "sapie_download";
        android.app.NotificationManager notificationManager =
                (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            android.app.NotificationChannel channel = new android.app.NotificationChannel(
                    channelId,
                    getString(R.string.sapie_settings_title),
                    android.app.NotificationManager.IMPORTANCE_DEFAULT);
            channel.setDescription("Sapie download notifications");
            notificationManager.createNotificationChannel(channel);
        }

        Intent openIntent = new Intent(this, DaisyEbookReaderModeChoiceActivity.class);
        openIntent.putExtra(Constants.DAISY_PATH, fileUri != null ? fileUri.toString() : "");
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        android.app.PendingIntent pendingIntent = android.app.PendingIntent.getActivity(
                this, bookIdFromUri(fileUri),
                openIntent, android.app.PendingIntent.FLAG_UPDATE_CURRENT | android.app.PendingIntent.FLAG_IMMUTABLE);

        androidx.core.app.NotificationCompat.Builder builder =
                new androidx.core.app.NotificationCompat.Builder(this, channelId)
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle(getString(R.string.message_download_complete))
                        .setContentText(fileName)
                        .setAutoCancel(true)
                        .setContentIntent(pendingIntent);

        notificationManager.notify(bookIdFromUri(fileUri), builder.build());
    }

    private int bookIdFromUri(Uri uri) {
        if (uri == null) return 0;
        try {
            String lastSegment = uri.getLastPathSegment();
            return lastSegment != null ? lastSegment.hashCode() : 0;
        } catch (Exception e) {
            return 0;
        }
    }
}
