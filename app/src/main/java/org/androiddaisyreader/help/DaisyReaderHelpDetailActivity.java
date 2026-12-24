package org.androiddaisyreader.help;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.MenuItem;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.github.naofum.androiddaisyreader.R;

import org.androiddaisyreader.base.DaisyEbookReaderBaseActivity;

import java.util.ArrayList;
import java.util.List;

/**
 * ヘルプの詳細画面。前後の項目への移動とページ読み上げに対応する。
 */
public class DaisyReaderHelpDetailActivity extends DaisyEbookReaderBaseActivity {

    public static final String EXTRA_TOPIC_ID = "help_topic_id";

    private List<HelpTopic> mTopics;
    private int mCurrentIndex = -1;
    private ScrollView mScrollView;
    private TextView mTitleView;
    private LinearLayout mBodyContainer;
    private Button mReadButton;
    private Button mPreviousButton;
    private Button mNextButton;
    private Button mBackToTopicsButton;
    private String mReadAloudText = "";

    public static void open(Context context, String topicId) {
        Intent intent = new Intent(context, DaisyReaderHelpDetailActivity.class);
        intent.putExtra(EXTRA_TOPIC_ID, topicId);
        if (!(context instanceof Activity)) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_help_detail);

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }

        mScrollView = findViewById(R.id.help_detail_scroll);
        mTitleView = findViewById(R.id.help_detail_title);
        mBodyContainer = findViewById(R.id.help_detail_body_container);
        mReadButton = findViewById(R.id.help_read_aloud);
        mPreviousButton = findViewById(R.id.help_previous_topic);
        mNextButton = findViewById(R.id.help_next_topic);
        mBackToTopicsButton = findViewById(R.id.help_back_to_topics);

        mReadButton.setOnClickListener(v -> {
            if (mReadAloudText != null && !mReadAloudText.isEmpty()) {
                speakText(mReadAloudText);
            }
        });
        mPreviousButton.setOnClickListener(v -> {
            if (mCurrentIndex > 0) {
                showTopic(mCurrentIndex - 1);
            }
        });
        mNextButton.setOnClickListener(v -> {
            if (mCurrentIndex >= 0 && mCurrentIndex < mTopics.size() - 1) {
                showTopic(mCurrentIndex + 1);
            }
        });
        mBackToTopicsButton.setOnClickListener(v -> openHelpIndex());

        mTopics = new ArrayList<>(HelpContent.getTopics(this));
        String topicId = getIntent().getStringExtra(EXTRA_TOPIC_ID);
        int index = HelpContent.findIndexById(mTopics, topicId);
        if (index < 0) {
            finish();
            return;
        }
        showTopic(index);
    }

    private void showTopic(int index) {
        if (mTopics == null || index < 0 || index >= mTopics.size()) {
            return;
        }
        if (mTts != null && mTts.isSpeaking()) {
            mTts.stop();
        }
        mCurrentIndex = index;
        HelpTopic topic = mTopics.get(index);
        String title = getString(topic.getTitleRes());
        String body = getString(topic.getBodyRes());
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(title);
        }
        mTitleView.setText(title);

        mBodyContainer.removeAllViews();
        String[] paragraphs = body.split("\\n\\s*\\n");
        int bottomPadding = (int) (12 * getResources().getDisplayMetrics().density);
        for (String paragraph : paragraphs) {
            String text = paragraph.trim();
            if (text.isEmpty()) {
                continue;
            }
            TextView paragraphView = new TextView(this);
            paragraphView.setText(text);
            paragraphView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            paragraphView.setLineSpacing(0f, 1.2f);
            paragraphView.setPadding(0, 0, 0, bottomPadding);
            mBodyContainer.addView(paragraphView);
        }

        String speechBody = body.replaceAll("\\n+", "、");
        mReadAloudText = title + "。" + speechBody;
        mPreviousButton.setEnabled(index > 0);
        mNextButton.setEnabled(index < mTopics.size() - 1);
        mScrollView.post(() -> mScrollView.scrollTo(0, 0));
    }

    private void openHelpIndex() {
        Intent intent = new Intent(this, DaisyReaderHelpActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (mTts != null && mTts.isSpeaking()) {
            mTts.stop();
        }
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}
