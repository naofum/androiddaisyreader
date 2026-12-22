package org.androiddaisyreader.apps;

import org.androiddaisyreader.base.DaisyEbookReaderBaseActivity;
import org.androiddaisyreader.model.CurrentInformation;
import org.androiddaisyreader.player.IntentController;
import org.androiddaisyreader.sqlite.SQLiteCurrentInformationHelper;
import org.androiddaisyreader.utils.Constants;
import org.androiddaisyreader.utils.DaisyBookUtil;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.view.View.OnClickListener;
import android.widget.RelativeLayout;

import com.github.naofum.androiddaisyreader.R;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * This activity contains two mode "simple mode" and "visual mode".
 * 
 * @author LogiGear
 * @date 2013.03.05
 */

public class DaisyEbookReaderModeChoiceActivity extends DaisyEbookReaderBaseActivity {
    private IntentController mIntentController;
    private String mPath;
    private SQLiteCurrentInformationHelper mSql;
    private RelativeLayout mSimpleMode;
    private RelativeLayout mVisualMode;
    private final ExecutorService titleExecutor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_daisy_ebook_reader);

        mSql = SQLiteCurrentInformationHelper.getInstance(getApplicationContext());
        mIntentController = new IntentController(this);

        mSimpleMode = (RelativeLayout) this.findViewById(R.id.simpleMode);
        mSimpleMode.setOnClickListener(modeClick);
        mVisualMode = (RelativeLayout) this.findViewById(R.id.visualMode);
        mVisualMode.setOnClickListener(modeClick);

        getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        getSupportActionBar().setTitle(R.string.app_name);
        loadBookTitleAsync();
    }

    /**
     * 書名取得（ZIPのキャッシュ作成を含む）はディスクI/Oと展開を伴うため、
     * メインスレッドでは行わず完了後にモード選択を有効化する。
     */
    private void loadBookTitleAsync() {
        mPath = getIntent().getStringExtra(Constants.DAISY_PATH);
        if (mPath == null || mPath.trim().isEmpty()) {
            return;
        }
        mSimpleMode.setEnabled(false);
        mVisualMode.setEnabled(false);

        final String path = mPath;
        titleExecutor.execute(() -> {
            String title = null;
            Exception error = null;
            try {
                title = new DaisyBookUtil().getBookTitle(path, getApplicationContext());
            } catch (Exception e) {
                error = e;
            }
            final String loadedTitle = title;
            final Exception loadError = error;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                mSimpleMode.setEnabled(true);
                mVisualMode.setEnabled(true);
                if (loadedTitle != null && !loadedTitle.isEmpty()) {
                    getSupportActionBar().setTitle(loadedTitle);
                }
                if (loadError != null) {
                    if (loadError instanceof PrivateException) {
                        ((PrivateException) loadError).showDialogException(mIntentController);
                    } else {
                        new PrivateException(loadError, getApplicationContext(), path)
                                .showDialogException(mIntentController);
                    }
                }
            });
        });
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        switch (item.getItemId()) {
        case android.R.id.home:
            backToTopScreen();
            break;
        default:
            return super.onOptionsItemSelected(item);
        }
        return false;
    }

    @Override
    protected void onRestart() {
        updateCurrentInformation();
        super.onRestart();
    }

    /**
     * Update current information.
     */
    private void updateCurrentInformation() {
        CurrentInformation current = mSql.getCurrentInformation();
        if (current != null) {
            current.setActivity(getString(R.string.title_activity_daisy_ebook_reader));
            mSql.updateCurrentInformation(current);
        }
    }

    private OnClickListener modeClick = new OnClickListener() {
        @SuppressLint("HandlerLeak")
        @Override
        public void onClick(final View v) {
            boolean isDoubleTap = handleClickItem(v.getId());
            if (isDoubleTap) {
                if (v.getId() == R.id.simpleMode) {
                    updateCurrentInformation();
                    mIntentController.pushToDaisyEbookReaderSimpleModeIntent(mPath);
                } else {
                    updateCurrentInformation();
                    mIntentController.pushToDaisyEbookReaderVisualModeIntent(mPath);
                }
            } else {
                if (v.getId() == R.id.simpleMode) {
                    speakTextOnHandler(getString(R.string.title_activity_daisy_ebook_reader_simple_mode));
                } else {
                    speakTextOnHandler(getString(R.string.title_activity_daisy_ebook_reader_visual_mode));
                }
            }
        }
    };

    @Override
    protected boolean onBackPressedHandled() {
        finish();
        return true;
    }

    @Override
    protected void onDestroy() {
        titleExecutor.shutdownNow();
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        speakUiText(getString(R.string.title_activity_daisy_ebook_reader));
    }

}