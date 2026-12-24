package org.androiddaisyreader.help;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.widget.ListView;

import androidx.appcompat.app.AppCompatActivity;

import com.github.naofum.androiddaisyreader.R;

import org.androiddaisyreader.utils.SapiePreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * 使い方（ヘルプ）の目次画面。
 */
public class DaisyReaderHelpActivity extends AppCompatActivity {

    private ListView mTopicList;
    private HelpTopicAdapter mAdapter;
    private List<HelpTopic> mTopics;
    private boolean mHasSapieCredentials;

    public static void open(Context context) {
        Intent intent = new Intent(context, DaisyReaderHelpActivity.class);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_help);

        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            getSupportActionBar().setTitle(R.string.help_title);
        }

        mTopicList = findViewById(R.id.help_topic_list);
        mHasSapieCredentials = SapiePreferences.hasCredentials(this);
        mTopics = new ArrayList<>(HelpContent.getTopics(this));
        mAdapter = new HelpTopicAdapter(this, mTopics);
        mTopicList.setAdapter(mAdapter);
        mTopicList.setOnItemClickListener((parent, view, position, id) -> {
            HelpTopic topic = mTopics.get(position);
            DaisyReaderHelpDetailActivity.open(this, topic.getId());
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 設定画面で認証情報が変わった後に戻ってきた場合、DODP項目を更新する。
        boolean hasCredentials = SapiePreferences.hasCredentials(this);
        if (hasCredentials != mHasSapieCredentials) {
            mHasSapieCredentials = hasCredentials;
            mTopics.clear();
            mTopics.addAll(HelpContent.getTopics(this));
            mAdapter.notifyDataSetChanged();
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
