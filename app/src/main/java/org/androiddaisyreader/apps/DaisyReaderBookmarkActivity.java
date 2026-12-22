package org.androiddaisyreader.apps;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.androiddaisyreader.adapter.BookmarkListAdapter;
import org.androiddaisyreader.base.DaisyEbookReaderBaseActivity;
import org.androiddaisyreader.model.Bookmark;
import org.androiddaisyreader.model.DaisyBook;
import org.androiddaisyreader.model.Navigator;
import org.androiddaisyreader.player.IntentController;
import org.androiddaisyreader.sqlite.SQLiteBookmarkHelper;
import org.androiddaisyreader.utils.Constants;
import org.androiddaisyreader.utils.DaisyBookUtil;

import android.annotation.SuppressLint;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.widget.ListView;
import android.widget.ProgressBar;

import com.github.naofum.androiddaisyreader.R;

/**
 * This activity is bookmark which control all things about save bookmarks and
 * load bookmarks.
 * 
 * @author LogiGear
 * @date 2013.03.05
 */
@SuppressLint("NewApi")
public class DaisyReaderBookmarkActivity extends DaisyEbookReaderBaseActivity {
    private ListView mListBookmark;
    private ProgressBar mProgressBar;
    private List<Bookmark> mListItems;
    private Bookmark mBookmark;
    private String mPath;
    private SharedPreferences mPreferences;
    private IntentController mIntentController;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean isFormat202 = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_daisy_reader_bookmark);
        mPreferences = PreferenceManager
                .getDefaultSharedPreferences(DaisyReaderBookmarkActivity.this);
        mIntentController = new IntentController(this);

        mListBookmark = (ListView) this.findViewById(R.id.listBookmark);
        mProgressBar = (ProgressBar) this.findViewById(R.id.progress_bar_bookmark);
        mPath = getIntent().getStringExtra(Constants.DAISY_PATH);
        isFormat202 = DaisyBookUtil.findDaisyFormat(mPath) == Constants.DAISY_202_FORMAT;
        createNewBookmark();
        SQLiteBookmarkHelper mSql = SQLiteBookmarkHelper.getInstance(DaisyReaderBookmarkActivity.this);
        mListItems = new ArrayList<Bookmark>();
        mListItems = mSql.getAllBookmark(mPath);
        loadData();

        getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        getSupportActionBar().setTitle(getBookTitle());
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        int order = 1;
        SubMenu subMenu = menu.addSubMenu(0, Constants.SUBMENU_MENU, order++, R.string.menu_title);

        subMenu.add(0, Constants.SUBMENU_LIBRARY, order++, R.string.submenu_library).setIcon(
                R.raw.library);

        subMenu.add(0, Constants.SUBMENU_TABLE_OF_CONTENTS, order++,
                R.string.submenu_table_of_contents).setIcon(R.raw.table_of_contents);

        subMenu.add(0, Constants.SUBMENU_SIMPLE_MODE, order++, R.string.submenu_simple_mode)
                .setIcon(R.raw.simple_mode);

        subMenu.add(0, Constants.SUBMENU_SETTINGS, order++, R.string.submenu_settings).setIcon(
                R.raw.settings);

        MenuItem subMenuItem = subMenu.getItem();
        subMenuItem.setIcon(R.raw.ic_menu_32x32);
        subMenuItem.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
        // go to table of contents
        case Constants.SUBMENU_TABLE_OF_CONTENTS:
            pushToTableOfContent();
            return true;
            // go to simple mode
        case Constants.SUBMENU_SIMPLE_MODE:
            mIntentController.pushToDaisyEbookReaderSimpleModeIntent(getIntent().getStringExtra(
                    Constants.DAISY_PATH));
            return true;
            // go to settings
        case Constants.SUBMENU_SETTINGS:
            mIntentController.pushToDaisyReaderSettingIntent();
            return true;
            // go to library
        case Constants.SUBMENU_LIBRARY:
            mIntentController.pushToLibraryIntent();
            return true;
            // back to previous screen
        case android.R.id.home:
            onBackPressed();
            return true;
        default:
            return super.onOptionsItemSelected(item);
        }
    }

    private String getBookTitle() {
        String titleOfBook = null;
        mPath = getIntent().getStringExtra(Constants.DAISY_PATH);
        try {
            titleOfBook = new DaisyBookUtil().getBookTitle(mPath, getApplicationContext());
        } catch (PrivateException e) {
            e.showDialogException(mIntentController);
        }
        return titleOfBook;
    }

    /**
     * Create new bookmark.
     */
    private void createNewBookmark() {
        // create a bookmark
        try {
            mBookmark = new Bookmark();
            String audioFileName = getIntent().getStringExtra(Constants.AUDIO_FILE_NAME);
            String sentence = getIntent().getStringExtra(Constants.SENTENCE);
            String section = getIntent().getStringExtra(Constants.SECTION);
            String time = getIntent().getStringExtra(Constants.TIME);
            mBookmark.setAudioFileName(audioFileName);
            mBookmark.setPath(mPath);
            mBookmark.setText(sentence);
            mBookmark.setTime(Integer.valueOf(time));
            mBookmark.setSection(Integer.valueOf(section));
            mBookmark.setId(UUID.randomUUID().toString());
        } catch (Exception e) {
            PrivateException ex = new PrivateException(e, DaisyReaderBookmarkActivity.this);
            ex.writeLogException();
        }
    }

    private void pushToTableOfContent() {
        Navigator navigator;
        try {
            try {
                DaisyBook daisyBook;
                if (isFormat202) {
                    daisyBook = DaisyBookUtil.getDaisy202Book(mPath, getApplicationContext());
                } else {
                    daisyBook = DaisyBookUtil.getDaisy30Book(mPath, getApplicationContext());
                }
                navigator = new Navigator(daisyBook);
                mIntentController.pushToTableOfContentsIntent(mPath, navigator,
                        getString(R.string.visual_mode));
                finish();
            } catch (Exception e) {
                PrivateException ex = new PrivateException(e, DaisyReaderBookmarkActivity.this,
                        mPath);
                throw ex;
            }
        } catch (PrivateException e) {
            e.showDialogException(mIntentController);
        }
    }

    /**
     * Show progress bar when data loading.
     */
    private void loadData() {
        mProgressBar.setVisibility(View.VISIBLE);

        final int numberOfBookmarks = mPreferences.getInt(Constants.NUMBER_OF_BOOKMARKS,
                Constants.NUMBER_OF_BOOKMARK_DEFAULT);

        executor.execute(() -> {
            ArrayList<Bookmark> result = new ArrayList<>();
            if (numberOfBookmarks < mListItems.size()) {
                for (int i = 0; i < numberOfBookmarks; i++) {
                    Bookmark bookmark = mListItems.get(i);
                    bookmark.setTextShow(bookmark.getText());
                    result.add(bookmark);
                }
            } else {
                for (int i = 0; i < mListItems.size(); i++) {
                    Bookmark bookmark = mListItems.get(i);
                    bookmark.setTextShow(bookmark.getText());
                    result.add(bookmark);
                }
                for (int i = 0; i < numberOfBookmarks - mListItems.size(); i++) {
                    Bookmark bookmark = new Bookmark();
                    bookmark.setTextShow(getString(R.string.empty_bookmark));
                    result.add(bookmark);
                }
            }

            mainHandler.post(() -> {
                if (!isFinishing()) {
                    BookmarkListAdapter mAdapter = new BookmarkListAdapter(
                            DaisyReaderBookmarkActivity.this, result, mBookmark,
                            mPath, mListItems.size());
                    mListBookmark.setAdapter(mAdapter);
                    mProgressBar.setVisibility(View.GONE);
                }
            });
        });
    }

    @Override
    protected boolean onBackPressedHandled() {
        executor.shutdownNow();
        finish();
        return true;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        speakUiText(getString(R.string.title_activity_daisy_reader_bookmark));
    }
}
