package org.androiddaisyreader.apps;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import com.github.library.dodp.download.ContentDownloader;
import com.github.library.dodp.model.Announcements;
import com.github.library.dodp.model.ContentItem;
import com.github.library.dodp.model.ContentList;
import com.github.library.dodp.model.ContentMetadata;
import com.github.library.dodp.model.Resource;
import com.github.library.dodp.model.Resources;
import com.github.naofum.androiddaisyreader.R;

import org.androiddaisyreader.base.DaisyEbookReaderBaseActivity;
import org.androiddaisyreader.download.DownloadRetry;
import org.androiddaisyreader.help.DaisyReaderHelpDetailActivity;
import org.androiddaisyreader.help.HelpContent;
import org.androiddaisyreader.model.DaisyBookInfo;
import org.androiddaisyreader.sapie.SapieDodpClient;
import org.androiddaisyreader.sapie.menu.Choice;
import org.androiddaisyreader.sapie.menu.MenuController;
import org.androiddaisyreader.sapie.menu.QuestionResult;
import org.androiddaisyreader.sqlite.SQLiteDaisyBookHelper;
import org.androiddaisyreader.utils.Constants;
import org.androiddaisyreader.utils.DaisyBookUtil;
import org.androiddaisyreader.utils.SapiePreferences;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * サピエ図書館 DODP 専用メニュー画面。
 *
 * <p>BROWSE 方式（動的メニュー）を汎用ダイアログエンジンで辿り、検索結果一覧・ネット閲覧室から
 * 貸出（ダウンロード）・返却を行う。実際のメニュー階層・文言はサーバーが動的に返すため、
 * レスポンス種別（{@link QuestionResult}）に応じてビューを切り替える。</p>
 */
@SuppressLint("NewApi")
public class DaisyReaderSapieDodpActivity extends DaisyEbookReaderBaseActivity {

    private static final String TAG = "SapieDodp";

    // ボタンのダブルタップ判定に使う位置キー（リスト項目の position と衝突しない大きな値）
    private static final int CLICK_ID_ANNOUNCEMENTS = 100000;
    private static final int CLICK_ID_ISSUED_LIST = 100001;
    private static final int CLICK_ID_INPUT_SUBMIT = 100002;
    private static final int CLICK_ID_BACK = 100003;
    private static final int CLICK_ID_DOWNLOAD_CANCEL = 100004;

    /** お知らせのプレビューの最大文字数。 */
    private static final int ANNOUNCEMENT_PREVIEW_MAX = 40;

    private enum ViewState { MENU, INPUT, CONTENT_LIST, ISSUED_LIST, ANNOUNCEMENTS }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private SapieDodpClient client;
    private MenuController menu;
    private SQLiteDaisyBookHelper mSql;

    // UI
    private LinearLayout root;
    private TextView headerText;
    private ListView listView;
    private EditText inputField;
    private Button inputSubmit;
    private Button announcementsButton;
    private Button issuedListButton;
    private Button backButton;

    // ダウンロード進捗表示
    private TextView downloadProgressText;
    private ProgressBar downloadProgressBar;
    private ImageButton downloadCancelButton;
    private final AtomicBoolean downloading = new AtomicBoolean(false);
    private final AtomicBoolean downloadCancelled = new AtomicBoolean(false);
    private volatile ContentDownloader currentDownloader;
    // 進捗更新の間引き用（ダウンロードスレッドからのみ更新）
    private long lastProgressPostMillis;
    private int lastProgressPercent = -1;
    private int lastProgressIndex = -1;
    private static final long PROGRESS_POST_INTERVAL_MS = 200;

    // 画面名の読み上げ制御
    private static final long SCREEN_NAME_REPEAT_GUARD_MS = 1500;
    private long lastScreenNameSpokenAt = 0;
    private boolean initialMenuSpoken = false;

    // 動的メニュー用の現在の選択肢
    private final List<Choice> currentChoices = new ArrayList<>();
    // 現在表示中メニューの質問ID（multipleChoiceQuestion の id）。選択時に value とともに送る。
    private String currentMenuQuestionId;
    // 一覧用の現在アイテム
    private final List<ContentItem> currentItems = new ArrayList<>();
    // お知らせ一覧用の現在アイテム
    private final List<Announcements.Announcement> currentAnnouncements = new ArrayList<>();
    // 入力質問の questionId
    private String currentInputQuestionId;
    // 現在表示中の検索結果一覧の listId（返却後の再取得用）
    private String currentContentListRef;
    private ViewState state = ViewState.MENU;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        if (!SapiePreferences.hasCredentials(this)) {
            Toast.makeText(this, getString(R.string.sapie_login_required), Toast.LENGTH_LONG).show();
            finish();
            return;
        }

        buildUi();

        getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        getSupportActionBar().setTitle(R.string.sapie_books);

        mSql = SQLiteDaisyBookHelper.getInstance(this);

        String loginId = SapiePreferences.getLoginId(this);
        String password = SapiePreferences.getPassword(this);
        client = new SapieDodpClient(loginId, password);
        menu = new MenuController(client);

        openRootMenu();
    }

    /**
     * 画面をプログラマティックに構築する（ヘッダ＋リスト＋入力欄＋戻る）。
     */
    private void buildUi() {
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        headerText = new TextView(this);
        headerText.setTextSize(18);
        headerText.setPadding(0, 0, 0, pad);
        root.addView(headerText);

        announcementsButton = new Button(this);
        announcementsButton.setText(R.string.sapie_announcements);
        setDoubleClickButton(announcementsButton, CLICK_ID_ANNOUNCEMENTS, this::loadAnnouncements);
        announcementsButton.setLayoutParams(createButtonLayoutParams());
        root.addView(announcementsButton);

        issuedListButton = new Button(this);
        issuedListButton.setText(R.string.sapie_list_issued);
        setDoubleClickButton(issuedListButton, CLICK_ID_ISSUED_LIST, this::loadIssuedList);
        issuedListButton.setLayoutParams(createButtonLayoutParams());
        root.addView(issuedListButton);

        // 入力欄（INPUT 状態でのみ表示）
        inputField = new EditText(this);
        inputField.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        inputField.setVisibility(View.GONE);
        // 設定画面の入力欄と同じ高さ・文字サイズに合わせる（アクセシビリティ）
        int inputHeight = getResources().getDimensionPixelSize(R.dimen.input_field_height);
        inputField.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, inputHeight));
        inputField.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                getResources().getDimension(R.dimen.input_field_text_size));
        inputField.setGravity(Gravity.CENTER_VERTICAL);
        // IME の「検索」アクションで確定できるようにする
        inputField.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        inputField.setOnEditorActionListener((v, actionId, event) -> {
            boolean isSearch = actionId == EditorInfo.IME_ACTION_SEARCH
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN);
            if (isSearch) {
                submitInput();
                return true;
            }
            return false;
        });
        root.addView(inputField);

        inputSubmit = new Button(this);
        inputSubmit.setText(R.string.sapie_input_submit);
        inputSubmit.setVisibility(View.GONE);
        setDoubleClickButton(inputSubmit, CLICK_ID_INPUT_SUBMIT, this::submitInput);
        inputSubmit.setLayoutParams(createButtonLayoutParams());
        root.addView(inputSubmit);

        listView = new ListView(this);
        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        listView.setLayoutParams(listParams);
        listView.setOnItemClickListener((parent, view, position, id) -> onListItemClicked(position));
        root.addView(listView);

        downloadProgressText = new TextView(this);
        downloadProgressText.setVisibility(View.GONE);
        downloadProgressText.setPadding(0, pad / 2, 0, 0);
        root.addView(downloadProgressText);

        // プログレスバーと、その右横の小さいキャンセルボタン（太い×）。
        LinearLayout downloadProgressRow = new LinearLayout(this);
        downloadProgressRow.setOrientation(LinearLayout.HORIZONTAL);
        downloadProgressRow.setGravity(Gravity.CENTER_VERTICAL);

        downloadProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        downloadProgressBar.setMax(100);
        downloadProgressBar.setIndeterminate(true);
        downloadProgressBar.setVisibility(View.GONE);
        downloadProgressBar.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        downloadProgressRow.addView(downloadProgressBar);

        downloadCancelButton = new ImageButton(this);
        downloadCancelButton.setImageResource(R.drawable.ic_cancel_thick);
        downloadCancelButton.setContentDescription(getString(R.string.sapie_download_cancel));
        downloadCancelButton.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        downloadCancelButton.setPadding(pad, pad, pad, pad);
        int minTouchSize = (int) (48 * getResources().getDisplayMetrics().density);
        downloadCancelButton.setMinimumWidth(minTouchSize);
        downloadCancelButton.setMinimumHeight(minTouchSize);
        TypedValue selectableBackground = new TypedValue();
        if (getTheme().resolveAttribute(
                android.R.attr.selectableItemBackgroundBorderless, selectableBackground, true)) {
            downloadCancelButton.setBackgroundResource(selectableBackground.resourceId);
        }
        downloadCancelButton.setVisibility(View.GONE);
        setDoubleClickButton(downloadCancelButton, CLICK_ID_DOWNLOAD_CANCEL,
                getString(R.string.sapie_download_cancel), this::cancelDownload);
        downloadProgressRow.addView(downloadCancelButton,
                new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(downloadProgressRow);

        backButton = new Button(this);
        backButton.setText(R.string.sapie_menu_back);
        setDoubleClickButton(backButton, CLICK_ID_BACK, this::goBack);
        backButton.setLayoutParams(createButtonLayoutParams());
        root.addView(backButton);

        setContentView(root);
    }

    /**
     * ボタンをダブルタップで実行、シングルタップでラベル読み上げにする。
     * アプリ全体の操作感（ダブルタップで実行・シングルで読み上げ）と合わせる。
     *
     * @param button  対象ボタン
     * @param clickId ダブルタップ判定に使う一意の位置キー（リスト position と衝突しない値）
     * @param action  ダブルタップで実行する処理
     */
    private void setDoubleClickButton(final Button button, final int clickId,
                                      final Runnable action) {
        setDoubleClickButton(button, clickId, button.getText(), action);
    }

    /**
     * ボタンをダブルタップで実行、シングルタップで指定ラベルを読み上げにする。
     * 表示が記号（×など）の場合でも、読み上げラベルを別に指定できる。
     */
    private void setDoubleClickButton(final View button, final int clickId,
                                      final CharSequence spokenLabel, final Runnable action) {
        button.setOnClickListener(v -> {
            if (handleClickItem(clickId)) {
                action.run();
            } else {
                speakTextOnHandler(spokenLabel.toString());
            }
        });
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
        if (item.getItemId() == Constants.SUBMENU_HELP) {
            DaisyReaderHelpDetailActivity.open(this, HelpContent.ID_SAPIE_DODP);
            return true;
        }
        if (item.getItemId() == android.R.id.home) {
            onBackPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ------------------------------------------------------------------
    // メニュー（動的ダイアログエンジン）
    // ------------------------------------------------------------------

    private void openRootMenu() {
        showLoading();
        executor.execute(() -> {
            try {
                QuestionResult result = menu.openRoot();
                runOnUiThread(() -> renderQuestion(result));
            } catch (Exception e) {
                reportError(e);
            }
        });
    }

    private void selectChoice(String questionId, String choiceId) {
        showLoading();
        executor.execute(() -> {
            try {
                QuestionResult result = menu.select(questionId, choiceId);
                runOnUiThread(() -> renderQuestion(result));
            } catch (Exception e) {
                reportError(e);
            }
        });
    }

    private void submitInput() {
        final String value = inputField.getText().toString().trim();
        final String questionId = currentInputQuestionId;
        if (questionId == null) {
            return;
        }
        showLoading();
        executor.execute(() -> {
            try {
                QuestionResult result = menu.submitInput(questionId, value);
                runOnUiThread(() -> renderQuestion(result));
            } catch (Exception e) {
                reportError(e);
            }
        });
    }

    private void goBack() {
        if (state == ViewState.ISSUED_LIST || state == ViewState.ANNOUNCEMENTS) {
            openRootMenu();
            return;
        }
        showLoading();
        executor.execute(() -> {
            try {
                QuestionResult result = menu.back();
                if (result == null) {
                    // これ以上戻れない → 画面を閉じる
                    runOnUiThread(this::finish);
                } else {
                    runOnUiThread(() -> renderQuestion(result));
                }
            } catch (Exception e) {
                reportError(e);
            }
        });
    }

    /**
     * QuestionResult の種別に応じてビューを切り替える（ステートマシンの描画側）。
     */
    private void renderQuestion(QuestionResult result) {
        switch (result.getType()) {
            case MULTIPLE_CHOICE:
                renderMultipleChoice(result);
                break;
            case INPUT:
                renderInput(result);
                break;
            case CONTENT_LIST:
                loadContentList(result.getContentListRef());
                break;
            case TEXT:
            default:
                renderText(result);
                break;
        }
    }

    private void renderMultipleChoice(QuestionResult result) {
        state = ViewState.MENU;
        currentChoices.clear();
        currentChoices.addAll(result.getChoices());
        currentMenuQuestionId = result.getQuestionId();
        showHeader(result.getText());
        setInputVisible(false);

        List<String> labels = new ArrayList<>();
        for (Choice c : result.getChoices()) {
            labels.add(c.getText() != null ? c.getText() : c.getId());
        }
        listView.setAdapter(new ArrayAdapter<>(this,
                R.layout.sapie_list_item, R.id.text1, labels));
        speakMenuText(result.getText());
    }

    private void renderInput(QuestionResult result) {
        state = ViewState.INPUT;
        currentInputQuestionId = result.getQuestionId();
        showHeader(result.getText());
        setInputVisible(true);
        inputField.setText("");
        // 入力欄にフォーカスする（キーボードは自動表示しない）。GONE→VISIBLE 直後は
        // requestFocus が効かないことがあるため post でレイアウト後に実行する。
        inputField.post(() -> inputField.requestFocus());
        listView.setAdapter(new ArrayAdapter<>(this,
                R.layout.sapie_list_item, R.id.text1, new ArrayList<String>()));
        speakMenuText(result.getText());
    }

    private void renderText(QuestionResult result) {
        state = ViewState.MENU;
        currentChoices.clear();
        setInputVisible(false);
        String text = result.getText() != null ? result.getText()
                : getString(R.string.sapie_no_items);
        showHeader(text);
        listView.setAdapter(new ArrayAdapter<>(this,
                R.layout.sapie_list_item, R.id.text1, new ArrayList<String>()));
        speakMenuText(text);
    }

    // ------------------------------------------------------------------
    // 検索結果一覧・ネット閲覧室
    // ------------------------------------------------------------------

    private void loadContentList(final String listId) {
        currentContentListRef = listId;
        showLoading();
        executor.execute(() -> {
            try {
                ContentList list = client.getContentList(listId, 0, -1);
                runOnUiThread(() -> renderContentList(list));
            } catch (Exception e) {
                reportError(e);
            }
        });
    }

    private void renderContentList(ContentList list) {
        state = ViewState.CONTENT_LIST;
        setInputVisible(false);
        currentItems.clear();
        List<String> labels = new ArrayList<>();
        if (list != null && list.getItems() != null) {
            for (ContentItem item : list.getItems()) {
                currentItems.add(item);
                String label = item.getLabel() != null ? item.getLabel().getText() : null;
                labels.add(label != null ? label : item.getId());
            }
        }
        String header = (list != null && list.getLabel() != null && list.getLabel().getText() != null)
                ? list.getLabel().getText()
                : getString(R.string.sapie_books);
        showHeader(header);
        if (labels.isEmpty()) {
            labels.add(getString(R.string.sapie_no_items));
        }
        listView.setAdapter(new ArrayAdapter<>(this,
                R.layout.sapie_list_item, R.id.text1, labels));
        speakText(header);
    }

    private void loadIssuedList() {
        showLoading();
        executor.execute(() -> {
            try {
                ContentList list = client.getIssued();
                runOnUiThread(() -> renderIssuedList(list));
            } catch (Exception e) {
                reportError(e);
            }
        });
    }

    private void renderIssuedList(ContentList list) {
        state = ViewState.ISSUED_LIST;
        setInputVisible(false);
        currentItems.clear();
        List<String> labels = new ArrayList<>();
        if (list != null && list.getItems() != null) {
            for (ContentItem item : list.getItems()) {
                currentItems.add(item);
                String label = item.getLabel() != null ? item.getLabel().getText() : null;
                labels.add(label != null ? label : item.getId());
            }
        }
        String header = (list != null && list.getLabel() != null && list.getLabel().getText() != null)
                ? list.getLabel().getText()
                : getString(R.string.sapie_list_issued);
        showHeader(header);
        if (labels.isEmpty()) {
            labels.add(getString(R.string.sapie_no_items));
        }
        listView.setAdapter(new ArrayAdapter<>(this,
                R.layout.sapie_list_item, R.id.text1, labels));
        speakText(header);
    }

    // ------------------------------------------------------------------
    // お知らせ（Announcement）
    // ------------------------------------------------------------------

    private void loadAnnouncements() {
        showLoading();
        executor.execute(() -> {
            try {
                Announcements announcements = client.getServiceAnnouncements();
                runOnUiThread(() -> renderAnnouncements(announcements));
            } catch (Exception e) {
                // お知らせは非対応/取得失敗でも致命的ではないので空表示にする
                org.androiddaisyreader.utils.LogFile.e(TAG, "Sapie DODP announcements failed", e);
                runOnUiThread(() -> renderAnnouncements(
                        new Announcements(Collections.<Announcements.Announcement>emptyList())));
            }
        });
    }

    private void renderAnnouncements(Announcements announcements) {
        state = ViewState.ANNOUNCEMENTS;
        setInputVisible(false);
        currentItems.clear();
        currentAnnouncements.clear();
        List<String> labels = new ArrayList<>();
        if (announcements != null && announcements.getAnnouncements() != null) {
            // 重要（priority が小さいほど重要）が上に来るように並べる
            List<Announcements.Announcement> list =
                    new ArrayList<>(announcements.getAnnouncements());
            Collections.sort(list, (a, b) -> Integer.compare(a.getPriority(), b.getPriority()));
            for (Announcements.Announcement a : list) {
                currentAnnouncements.add(a);
                labels.add(previewOf(a));
            }
        }
        // ヘッダーを「n件のお知らせがあります」/「新しいお知らせはありません」にし、
        // speakText(header) でそのまま読み上げる。
        final String header;
        if (labels.isEmpty()) {
            header = getString(R.string.sapie_announcements_none);
            labels.add(header);
        } else {
            header = getString(R.string.sapie_announcements_count, labels.size());
        }
        showHeader(header);
        listView.setAdapter(new ArrayAdapter<>(this,
                R.layout.sapie_list_item, R.id.text1, labels));
        speakText(header);
    }

    /**
     * お知らせのプレビュー（先頭1行、長ければ最大 {@value #ANNOUNCEMENT_PREVIEW_MAX} 文字＋…）を作る。
     * priority==1 は重要として接頭辞を付ける。
     */
    private String previewOf(Announcements.Announcement a) {
        String text = (a.getLabel() != null && a.getLabel().getText() != null)
                ? a.getLabel().getText() : "";
        String firstLine = text;
        int nl = firstLine.indexOf('\n');
        if (nl >= 0) {
            firstLine = firstLine.substring(0, nl);
        }
        firstLine = firstLine.replaceAll("\\s+", " ").trim();
        if (firstLine.length() > ANNOUNCEMENT_PREVIEW_MAX) {
            firstLine = firstLine.substring(0, ANNOUNCEMENT_PREVIEW_MAX) + "…";
        }
        if (firstLine.isEmpty()) {
            firstLine = a.getId() != null ? a.getId() : "";
        }
        String prefix = (a.getPriority() == 1) ? getString(R.string.sapie_important_prefix) : "";
        return prefix + firstLine;
    }

    /**
     * お知らせの全文をダイアログ表示＋TTSで読み上げ、既読にする。
     */
    private void showAnnouncement(final Announcements.Announcement a) {
        final String text = (a.getLabel() != null && a.getLabel().getText() != null)
                ? a.getLabel().getText() : "";
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.sapie_announcements)
                .setMessage(text)
                .setPositiveButton(R.string.ok, null)
                .show();
        speakText(text);
        // 既読マーク（失敗は無視）
        final String id = a.getId();
        if (id != null && !id.isEmpty()) {
            executor.execute(() -> {
                try {
                    client.markAnnouncementsAsRead(Collections.singletonList(id));
                } catch (Exception e) {
                    org.androiddaisyreader.utils.LogFile.e(TAG, "markAnnouncementsAsRead failed", e);
                }
            });
        }
    }

    // ------------------------------------------------------------------
    // リスト項目クリック
    // ------------------------------------------------------------------

    private void onListItemClicked(int position) {
        boolean isDoubleTap = handleClickItem(position);
        if (state == ViewState.MENU) {
            if (position < 0 || position >= currentChoices.size()) {
                return;
            }
            Choice choice = currentChoices.get(position);
            if (isDoubleTap) {
                selectChoice(currentMenuQuestionId, choice.getId());
            } else {
                speakTextOnHandler(choice.getText());
            }
        } else if (state == ViewState.CONTENT_LIST) {
            if (position < 0 || position >= currentItems.size()) {
                return;
            }
            ContentItem item = currentItems.get(position);
            String label = item.getLabel() != null ? item.getLabel().getText() : item.getId();
            if (isDoubleTap) {
                confirmItemAction(item, label);
            } else {
                speakTextOnHandler(label);
            }
        } else if (state == ViewState.ISSUED_LIST) {
            if (position < 0 || position >= currentItems.size()) {
                return;
            }
            ContentItem item = currentItems.get(position);
            String label = item.getLabel() != null ? item.getLabel().getText() : item.getId();
            if (isDoubleTap) {
                confirmReturnAction(item, label);
            } else {
                speakTextOnHandler(label);
            }
        } else if (state == ViewState.ANNOUNCEMENTS) {
            if (position < 0 || position >= currentAnnouncements.size()) {
                return;
            }
            Announcements.Announcement announcement = currentAnnouncements.get(position);
            if (isDoubleTap) {
                showAnnouncement(announcement);
            } else {
                speakTextOnHandler(previewOf(announcement));
            }
        }
    }

    /**
     * 一覧項目のアクション選択（ダウンロード）。
     * 閲覧リストからの削除(返却リクエスト)は閲覧リストからのみ行う。
     */
    private void confirmItemAction(final ContentItem item, final String label) {
        CharSequence[] actions = new CharSequence[]{
                getString(R.string.sapie_borrow)
        };
        ArrayAdapter<CharSequence> adapter = new ArrayAdapter<>(this,
                R.layout.sapie_dialog_item, R.id.dialogItemText, actions);
        new android.app.AlertDialog.Builder(this)
                .setTitle(label)
                .setAdapter(adapter, (dialog, which) -> {
                    if (which == 0) {
                        borrowAndDownload(item, label);
                    }
                })
                .setNegativeButton(R.string.cancel_bookmark, null)
                .show();
    }

    /**
     * 閲覧リスト項目の削除確認。サーバーへ返却リクエストを送るだけで、ダウンロード済みの本は削除しない。
     */
    private void confirmReturnAction(final ContentItem item, final String label) {
        new android.app.AlertDialog.Builder(this)
                .setTitle(label)
                .setPositiveButton(getString(R.string.sapie_return), (dialog, which) -> returnContent(item, label))
                .setNegativeButton(R.string.cancel_bookmark, null)
                .show();
    }

    // ------------------------------------------------------------------
    // 貸出（ダウンロード）
    // ------------------------------------------------------------------

    private void borrowAndDownload(final ContentItem item, final String label) {
        boolean isConnected = DaisyBookUtil.getConnectivityStatus(this)
                != Constants.CONNECT_TYPE_NOT_CONNECTED;
        if (!isConnected) {
            new org.androiddaisyreader.player.IntentController(this).pushToDialog(
                    getString(R.string.error_connect_internet),
                    getString(R.string.error_title), R.raw.error, false, false, null);
            return;
        }

        if (!downloading.compareAndSet(false, true)) {
            // すでにダウンロード中（二重実行を防ぐ）
            return;
        }
        showDownloadProgress();

        Toast.makeText(this, getString(R.string.message_downloading_file), Toast.LENGTH_SHORT).show();
        speakText(getString(R.string.message_downloading_file));

        final String contentId = item.getId();
        executor.execute(() -> {
            boolean issued = false;
            boolean stored = false;
            try {
                issued = client.issueContent(contentId);
                checkDownloadCancelled();
                if (!issued) {
                    runOnUiThread(() -> {
                        speakText(getString(R.string.sapie_limit_reached));
                        Toast.makeText(DaisyReaderSapieDodpActivity.this,
                                getString(R.string.sapie_limit_reached), Toast.LENGTH_LONG).show();
                    });
                    return;
                }

                ContentMetadata metadata = client.getContentMetadata(contentId);
                checkDownloadCancelled();
                String title = resolveTitle(metadata, label);

                Resources resources = client.getContentResources(contentId);
                checkDownloadCancelled();
                File downloadedFile = downloadResources(contentId, resources);
                // zip 作成後・保存前に、直前に押されたキャンセルを反映する。
                checkDownloadCancelled();
                if (downloadedFile == null) {
                    throw new java.io.IOException("No downloadable resource for " + contentId);
                }

                String safeTitle = title.replaceAll("[\\\\/:*?\"<>|]", "_");
                String fileName = safeTitle + fileExtensionOf(downloadedFile);
                String mimeType = fileName.endsWith(".zip") ? "application/zip" : "application/octet-stream";
                Uri savedUri = saveToDownloadsAndMediaStore(downloadedFile, fileName, mimeType);
                String savedPath = (savedUri != null) ? savedUri.toString() : downloadedFile.getAbsolutePath();

                // 図書IDとして Sapie の content ID を _id に採用する（ダウンロード済みの本を特定できるように）。
                DaisyBookInfo info = new DaisyBookInfo(
                        "sapie:" + contentId,
                        title,
                        savedPath,
                        resolveAuthor(metadata),
                        "",
                        "",
                        0);
                mSql.addOrReplaceDaisyBookWithId(info, Constants.TYPE_DOWNLOADED_BOOK);
                DaisyBookUtil.addRecentBookToSQLite(info,
                        Constants.NUMBER_OF_RECENTBOOK_DEFAULT, mSql);

                downloadedFile.delete();
                stored = true;

                // ダウンロード完了後に返却リクエストを送り、閲覧リストから外す。
                // 失敗してもダウンロード自体は成功として扱う（ログのみ）。
                requestReturnAfterDownload(contentId);

                showDownloadCompleteNotification(fileName, savedUri);

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) {
                        return;
                    }
                    Toast.makeText(DaisyReaderSapieDodpActivity.this,
                            getString(R.string.message_download_complete), Toast.LENGTH_SHORT).show();
                    speakText(getString(R.string.message_download_complete));
                    Intent downloaded = new Intent(DaisyReaderSapieDodpActivity.this,
                            DaisyReaderDownloadedBooks.class);
                    startActivity(downloaded);
                });
            } catch (Exception e) {
                if (downloadCancelled.get()) {
                    org.androiddaisyreader.utils.LogFile.d(TAG,
                            "Sapie DODP download cancelled: contentId=" + contentId);
                    if (!stored) {
                        cleanupPartialDownload(contentId);
                        if (issued) {
                            // 貸出済みの場合は返却して貸出枠を戻す。
                            requestReturnAfterDownload(contentId);
                        }
                    }
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        String message = getString(R.string.sapie_download_canceled);
                        Toast.makeText(DaisyReaderSapieDodpActivity.this,
                                message, Toast.LENGTH_LONG).show();
                        speakText(message);
                    });
                } else {
                    org.androiddaisyreader.utils.LogFile.e(TAG, "Sapie DODP download failed", e);
                    if (!stored) {
                        // 失敗時も部分ファイルを残さず、貸出済みなら返却する。
                        cleanupPartialDownload(contentId);
                        if (issued) {
                            requestReturnAfterDownload(contentId);
                        }
                    }
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        speakText(getString(R.string.error_cannot_dowload));
                        showErrorWithLogSend(R.string.error_cannot_dowload, e,
                                createDodpErrorExtras("borrow"));
                    });
                }
            } finally {
                downloading.set(false);
                runOnUiThread(this::hideDownloadProgress);
            }
        });
    }

    // ------------------------------------------------------------------
    // ダウンロード進捗表示
    // ------------------------------------------------------------------

    /** 進捗表示を開始する（最初は不確定表示）。UI スレッドから呼ぶ。 */
    private void showDownloadProgress() {
        lastProgressPostMillis = 0;
        lastProgressPercent = -1;
        lastProgressIndex = -1;
        downloadCancelled.set(false);
        currentDownloader = null;
        downloadProgressBar.setIndeterminate(true);
        downloadProgressBar.setVisibility(View.VISIBLE);
        downloadProgressText.setText(R.string.message_downloading_file);
        downloadProgressText.setVisibility(View.VISIBLE);
        downloadCancelButton.setEnabled(true);
        downloadCancelButton.setVisibility(View.VISIBLE);
    }

    private void hideDownloadProgress() {
        downloadProgressBar.setVisibility(View.GONE);
        downloadProgressText.setVisibility(View.GONE);
        downloadCancelButton.setEnabled(true);
        downloadCancelButton.setVisibility(View.GONE);
    }

    /** 保存処理など、進捗が分からない段階で不確定表示に戻す。任意のスレッドから呼べる。 */
    private void setDownloadProgressIndeterminate() {
        runOnUiThread(() -> {
            // 通信が終わった後（zip作成・保存）はキャンセル不可。
            downloadCancelButton.setVisibility(View.GONE);
            if (downloadCancelled.get()) {
                return;
            }
            downloadProgressBar.setIndeterminate(true);
            downloadProgressText.setText(R.string.message_downloading_file);
        });
    }

    /**
     * ダウンロードのキャンセル。実行中の通信を中断し、部分ファイルは呼び出し側で削除する。
     * UI スレッドから呼ぶ。
     */
    private void cancelDownload() {
        if (!downloading.get() || downloadCancelled.get()) {
            return;
        }
        downloadCancelled.set(true);
        downloadCancelButton.setEnabled(false);
        downloadProgressBar.setIndeterminate(true);
        downloadProgressText.setText(R.string.sapie_download_cancelling);
        speakText(getString(R.string.sapie_download_cancelling));

        ContentDownloader downloader = currentDownloader;
        if (downloader != null) {
            downloader.cancel();
        }
    }

    /**
     * 全体の進捗を更新する。ダウンロードスレッドから呼ぶ。
     * UI スレッドへの投稿は、%が変わったとき、またはファイルが切り替わったときに、
     * 一定間隔(200ms)以上空けて行う。
     */
    private void postDownloadProgress(int fileIndex, int fileCount, int percent) {
        if (downloadCancelled.get()) {
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        boolean changed = percent != lastProgressPercent || fileIndex != lastProgressIndex;
        if (!changed || now - lastProgressPostMillis < PROGRESS_POST_INTERVAL_MS) {
            return;
        }
        lastProgressPostMillis = now;
        lastProgressPercent = percent;
        lastProgressIndex = fileIndex;
        final String text = getString(R.string.sapie_download_progress, fileIndex, fileCount, percent);
        runOnUiThread(() -> {
            // キャンセル直前に投稿された進捗で「キャンセルしています…」を上書きしない。
            if (downloadCancelled.get()) {
                return;
            }
            downloadProgressBar.setIndeterminate(false);
            downloadProgressBar.setProgress(percent);
            downloadProgressText.setText(text);
        });
    }

    /**
     * リソース一覧からすべてのファイルをダウンロードし、localURI の相対パス構造を保って
     * 1 つの zip に圧縮して返す。1 件の場合も zip にまとめる。
     */
    private File downloadResources(String contentId, Resources resources) throws java.io.IOException {
        if (resources == null || resources.getResources() == null || resources.getResources().isEmpty()) {
            return null;
        }
        checkDownloadCancelled();

        org.androiddaisyreader.utils.LogFile.d(TAG, "Downloading " + resources.getResources().size()
                + " resource(s) for contentId=" + contentId);
        for (Resource r : resources.getResources()) {
            org.androiddaisyreader.utils.LogFile.d(TAG, "Resource: uri="
                    + org.androiddaisyreader.utils.LogFile.sanitizeUrl(r.getUri())
                    + " localURI=" + r.getLocalUri()
                    + " mimeType=" + r.getMimeType()
                    + " size=" + r.getSize());
        }

        File tempDir = new File(getCacheDir(), "sapie");
        if (!tempDir.exists()) {
            tempDir.mkdirs();
        }
        String safeContentId = sanitizeFileName(contentId);
        File contentDir = new File(tempDir, safeContentId);
        if (contentDir.exists()) {
            deleteDirectory(contentDir);
        }
        contentDir.mkdirs();

        ContentDownloader downloader = new ContentDownloader();
        currentDownloader = downloader;
        try {
            // 全体進捗の分母。全リソースのサイズが分かる場合はバイト基準、そうでなければファイル数基準。
            final int count = resources.getResources().size();
            long plannedSum = 0;
            boolean sizesKnown = true;
            for (Resource r : resources.getResources()) {
                if (r.getSize() > 0) {
                    plannedSum += r.getSize();
                } else {
                    sizesKnown = false;
                }
            }
            final long plannedTotal = plannedSum;
            final boolean bytesMode = sizesKnown;
            long doneBytes = 0;   // 完了済みファイルの実サイズ合計
            int fileIndex = 0;

            // 全リソースを localURI の相対パス構造を保ってダウンロード
            for (Resource resource : resources.getResources()) {
                checkDownloadCancelled();
                fileIndex++;
                final int index = fileIndex;
                final long base = doneBytes;
                String localName = resource.getLocalUri();
                if (localName == null || localName.isEmpty()) {
                    localName = fallbackResourceName(resource);
                }
                File dest = new File(contentDir, sanitizePath(localName));
                File parent = dest.getParentFile();
                if (parent != null && !parent.exists()) {
                    parent.mkdirs();
                }
                postDownloadProgress(index, count,
                        overallPercent(bytesMode, base, 0, 0, plannedTotal, index, count));
                String safeLabel = org.androiddaisyreader.utils.LogFile.sanitizeUrl(resource.getUri());
                java.nio.file.Path result = DownloadRetry.execute(
                        safeLabel,
                        () -> {
                            try {
                                return downloader.download(resource, dest.toPath(), true,
                                        new com.github.library.dodp.download.DownloadProgressListener() {
                                            @Override
                                            public void onProgress(long downloadedBytes, long totalBytes) {
                                                postDownloadProgress(index, count, overallPercent(
                                                        bytesMode, base, downloadedBytes, totalBytes,
                                                        plannedTotal, index, count));
                                            }
                                        });
                            } catch (java.io.IOException e) {
                                throw classifyHttpStatus(e);
                            }
                        },
                        downloadCancelled::get);
                if (result == null || !result.toFile().exists()) {
                    throw new java.io.IOException("Failed to download resource: "
                            + org.androiddaisyreader.utils.LogFile.sanitizeUrl(resource.getUri()));
                }
                doneBytes += result.toFile().length();
            }
            checkDownloadCancelled();

            // ここから先(zip 作成・保存)は進捗が分からないため不確定表示にする。
            // キャンセルボタンもここで隠す。
            setDownloadProgressIndeterminate();

            // ダウンロードしたファイルを 1 つの zip に圧縮
            File zipFile = new File(tempDir, safeContentId + ".zip");
            createZipFromDirectory(contentDir, zipFile);

            // 一時ディレクトリを削除
            deleteDirectory(contentDir);

            return zipFile;
        } finally {
            currentDownloader = null;
        }
    }

    /** ContentDownloaderがHTTPステータスをIOExceptionで返した場合、再試行可否を判定できる形にする。 */
    private static java.io.IOException classifyHttpStatus(java.io.IOException e) {
        String message = e.getMessage();
        if (message == null) {
            return e;
        }
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("HTTP status (\\d{3})").matcher(message);
        if (matcher.find()) {
            int status = Integer.parseInt(matcher.group(1));
            DownloadRetry.HttpStatusException mapped =
                    new DownloadRetry.HttpStatusException(status, message);
            return mapped.isRetryable() ? e : mapped;
        }
        return e;
    }

    /** キャンセル済みならダウンロード処理を中断する。 */
    private void checkDownloadCancelled() throws IOException {
        if (downloadCancelled.get()) {
            throw new IOException("Download cancelled");
        }
    }

    /** キャンセルされたダウンロードの部分ファイル（展開ディレクトリ・zip）を削除する。 */
    private void cleanupPartialDownload(String contentId) {
        File tempDir = new File(getCacheDir(), "sapie");
        String safeContentId = sanitizeFileName(contentId);
        File contentDir = new File(tempDir, safeContentId);
        if (contentDir.exists()) {
            deleteDirectory(contentDir);
        }
        File zipFile = new File(tempDir, safeContentId + ".zip");
        if (zipFile.exists() && !zipFile.delete()) {
            org.androiddaisyreader.utils.LogFile.d(TAG,
                    "Failed to delete partial download: " + zipFile.getAbsolutePath());
        }
    }

    /**
     * 全リソースに対する進捗(0〜99%)を返す。
     * バイト基準: (完了済みファイルの実サイズ + 現在ファイルの受信量) / 全体の予定サイズ。
     * ファイル数基準: (完了ファイル数 + 現在ファイル内の割合) / ファイル数。
     * zip 作成・保存が残るため 100% にはしない。
     */
    private static int overallPercent(boolean bytesMode, long baseBytes, long downloaded,
                                      long total, long plannedTotal, int fileIndex, int fileCount) {
        double ratio;
        if (bytesMode) {
            ratio = (double) (baseBytes + downloaded) / Math.max(plannedTotal, 1L);
        } else {
            double inFile = total > 0 ? (double) downloaded / total : 0;
            ratio = (fileIndex - 1 + inFile) / Math.max(fileCount, 1);
        }
        return (int) Math.max(0, Math.min(99, Math.floor(ratio * 100)));
    }

    private String fallbackResourceName(Resource resource) {
        String uri = resource.getUri();
        if (uri != null && !uri.isEmpty()) {
            int slash = Math.max(uri.lastIndexOf('/'), uri.lastIndexOf('\\'));
            String name = slash >= 0 ? uri.substring(slash + 1) : uri;
            if (!name.isEmpty()) {
                return sanitizeFileName(name);
            }
        }
        return "resource";
    }

    private String sanitizeFileName(String name) {
        String base = name.replaceAll("[\\\\/:*?\"<>|]", "_");
        int slash = Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'));
        return slash >= 0 ? base.substring(slash + 1) : base;
    }

    private String sanitizePath(String path) {
        if (path == null) {
            return "";
        }
        return path.replaceAll("[\\\\*?\"<>|]", "_");
    }

    /**
     * ディレクトリ内のファイルを再帰的に zip に圧縮する。
     */
    private void createZipFromDirectory(File sourceDir, File zipFile) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zipFile))) {
            zipDirectory(sourceDir, sourceDir, zos);
        }
    }

    private void zipDirectory(File rootDir, File currentDir, ZipOutputStream zos) throws IOException {
        File[] files = currentDir.listFiles();
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (file.isDirectory()) {
                zipDirectory(rootDir, file, zos);
            } else {
                String entryName = rootDir.toPath().relativize(file.toPath()).toString()
                        .replace("\\", "/");
                zos.putNextEntry(new ZipEntry(entryName));
                try (FileInputStream fis = new FileInputStream(file)) {
                    byte[] buffer = new byte[8192];
                    int bytesRead;
                    while ((bytesRead = fis.read(buffer)) != -1) {
                        zos.write(buffer, 0, bytesRead);
                    }
                }
                zos.closeEntry();
            }
        }
    }

    private void deleteDirectory(File dir) {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isDirectory()) {
                    deleteDirectory(file);
                } else {
                    file.delete();
                }
            }
        }
        dir.delete();
    }

    private String resolveTitle(ContentMetadata metadata, String fallback) {
        if (metadata != null && metadata.getMetadata() != null) {
            String title = metadata.getMetadata().getTitle();
            if (title != null && !title.isEmpty()) {
                return title;
            }
        }
        return fallback != null ? fallback : "sapie";
    }

    private String resolveAuthor(ContentMetadata metadata) {
        if (metadata != null && metadata.getMetadata() != null) {
            List<String> creators = metadata.getMetadata().getCreators();
            if (creators != null && !creators.isEmpty()) {
                return creators.get(0);
            }
        }
        return "";
    }

    private String fileExtensionOf(File file) {
        String name = file.getName();
        int idx = name.lastIndexOf('.');
        return idx >= 0 ? name.substring(idx) : ".zip";
    }

    // ------------------------------------------------------------------
    // 返却
    // ------------------------------------------------------------------

    /**
     * ダウンロード完了後の返却リクエスト。ローカルの本は削除しない。
     * バックグラウンドスレッドから呼ぶ。失敗は無視してログのみ残す。
     */
    private void requestReturnAfterDownload(String contentId) {
        try {
            boolean ok = client.returnContent(contentId);
            org.androiddaisyreader.utils.LogFile.d(TAG, "Return after download: contentId="
                    + contentId + " ok=" + ok);
        } catch (Exception e) {
            org.androiddaisyreader.utils.LogFile.e(TAG, "Return after download failed: contentId="
                    + contentId, e);
        }
    }

    private void returnContent(final ContentItem item, final String label) {
        executor.execute(() -> {
            try {
                boolean ok = client.returnContent(item.getId());
                // 返却(閲覧リストからの削除)はサーバー側のステータス更新のみ。
                // ダウンロード済みの本・ブックマーク等のローカルデータは削除しない。
                runOnUiThread(() -> {
                    String msg = ok ? getString(R.string.sapie_returned)
                            : getString(R.string.sapie_return_failure);
                    Toast.makeText(DaisyReaderSapieDodpActivity.this, msg, Toast.LENGTH_SHORT).show();
                    speakText(msg);
                    if (ok) {
                        refreshCurrentList();
                    }
                });
            } catch (Exception e) {
                org.androiddaisyreader.utils.LogFile.e(TAG, "Sapie DODP return failed", e);
                runOnUiThread(() -> {
                    Toast.makeText(DaisyReaderSapieDodpActivity.this,
                            getString(R.string.sapie_return_failure), Toast.LENGTH_LONG).show();
                    showErrorWithLogSend(R.string.sapie_return_failure, e,
                            createDodpErrorExtras("return"));
                });
            }
        });
    }

    /**
     * 返却成功後に現在表示中の一覧を再取得する。
     */
    private void refreshCurrentList() {
        if (state == ViewState.ISSUED_LIST) {
            loadIssuedList();
        } else if (state == ViewState.CONTENT_LIST && currentContentListRef != null) {
            loadContentList(currentContentListRef);
        }
    }

    // ------------------------------------------------------------------
    // ダウンロード保存・通知（既存 SapieBooks 版から流用）
    // ------------------------------------------------------------------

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
            resolver.delete(uri, null, null);
            return null;
        }
        return uri;
    }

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
        if (uri == null) {
            return 0;
        }
        try {
            String lastSegment = uri.getLastPathSegment();
            return lastSegment != null ? lastSegment.hashCode() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    // ------------------------------------------------------------------
    // UI ヘルパー
    // ------------------------------------------------------------------

    private void showLoading() {
        showHeader(getString(R.string.sapie_loading));
    }

    private void showHeader(String text) {
        headerText.setText(text != null ? text : "");
    }

    private Map<String, String> createDodpErrorExtras(String operation) {
        Map<String, String> extras = new HashMap<>();
        extras.put("operation", operation != null ? operation : "unknown");
        extras.put("state", state != null ? state.name() : "null");
        if (currentMenuQuestionId != null) {
            extras.put("questionId", currentMenuQuestionId);
        }
        if (currentInputQuestionId != null) {
            extras.put("inputQuestionId", currentInputQuestionId);
        }
        return extras;
    }

    private void setInputVisible(boolean visible) {
        inputField.setVisibility(visible ? View.VISIBLE : View.GONE);
        inputSubmit.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private LinearLayout.LayoutParams createButtonLayoutParams() {
        int height = getResources().getDimensionPixelSize(R.dimen.sapie_button_height);
        int margin = getResources().getDimensionPixelSize(R.dimen.sapie_button_margin);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height);
        params.setMargins(0, margin, 0, margin);
        return params;
    }

    private void reportError(Exception e) {
        org.androiddaisyreader.utils.LogFile.e(TAG, "Sapie DODP error", e);
        runOnUiThread(() -> {
            Toast.makeText(DaisyReaderSapieDodpActivity.this,
                    getString(R.string.error_cannot_dowload), Toast.LENGTH_LONG).show();
            showErrorWithLogSend(R.string.error_cannot_dowload, e, createDodpErrorExtras(null));
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 画面名の読み上げ。短時間に onResume が重ねて呼ばれても二重に読み上げない。
        long now = android.os.SystemClock.uptimeMillis();
        if (lastScreenNameSpokenAt == 0
                || now - lastScreenNameSpokenAt > SCREEN_NAME_REPEAT_GUARD_MS) {
            lastScreenNameSpokenAt = now;
            speakText(getString(R.string.sapie_books));
        }
    }

    /**
     * メニュー文の読み上げ。画面表示後の最初の1回は、画面名の読み上げを切らないよう
     * 追加(QUEUE_ADD)で読み上げる。2回目以降は通常どおり前の発話を切って読み上げる。
     */
    private void speakMenuText(String text) {
        if (text == null) {
            return;
        }
        if (!initialMenuSpoken) {
            initialMenuSpoken = true;
            speakText(text, android.speech.tts.TextToSpeech.QUEUE_ADD);
        } else {
            speakText(text);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();

        // 画面終了時もダウンロードを中断する。部分ファイル削除と返却は
        // バックグラウンド処理側で行うため、client は処理完了まで閉じない。
        downloadCancelled.set(true);
        ContentDownloader downloader = currentDownloader;
        if (downloader != null) {
            downloader.cancel();
        }

        final SapieDodpClient toClose = client;
        executor.shutdown();
        if (toClose == null) {
            return;
        }
        Thread closer = new Thread(() -> {
            try {
                if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            try {
                toClose.close();
            } catch (Exception ignored) {
                // クローズ失敗は無視（アプリ終了時のため）
            }
        }, "SapieDodpClient-close");
        closer.setDaemon(true);
        closer.start();
    }
}
