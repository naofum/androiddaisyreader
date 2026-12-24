package org.androiddaisyreader.help;

import android.content.Context;

import com.github.naofum.androiddaisyreader.R;

import org.androiddaisyreader.utils.SapiePreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * ヘルプ項目の一覧と、サピエID登録状態に応じた出し分けを管理する。
 */
public final class HelpContent {

    public static final String ID_BASIC = "basic";
    public static final String ID_OPEN_BOOKS = "open_books";
    public static final String ID_SCAN_BOOKS = "scan_books";
    public static final String ID_DOWNLOAD_BOOKS = "download_books";
    public static final String ID_SIMPLE_MODE = "simple_mode";
    public static final String ID_VISUAL_MODE = "visual_mode";
    public static final String ID_SAPIE_LIBRARY = "sapie_library";
    public static final String ID_SAPIE_DODP = "sapie_dodp";
    public static final String ID_SETTINGS_LOG = "settings_log";

    private HelpContent() {
    }

    /**
     * 表示するヘルプ項目を返す。サピエ（DODP）の項目は
     * サピエID・パスワードが登録されている場合だけ含める。
     */
    public static List<HelpTopic> getTopics(Context context) {
        return getTopics(SapiePreferences.hasCredentials(context));
    }

    /**
     * サピエ認証情報の有無を指定してヘルプ項目を構築する（テスト用にも利用）。
     */
    static List<HelpTopic> getTopics(boolean hasSapieCredentials) {
        List<HelpTopic> topics = new ArrayList<>();
        topics.add(new HelpTopic(ID_BASIC,
                R.string.help_topic_basic,
                R.string.help_topic_basic_summary,
                R.string.help_topic_basic_body));
        topics.add(new HelpTopic(ID_OPEN_BOOKS,
                R.string.help_topic_open_books,
                R.string.help_topic_open_books_summary,
                R.string.help_topic_open_books_body));
        topics.add(new HelpTopic(ID_SCAN_BOOKS,
                R.string.help_topic_scan_books,
                R.string.help_topic_scan_books_summary,
                R.string.help_topic_scan_books_body));
        topics.add(new HelpTopic(ID_DOWNLOAD_BOOKS,
                R.string.help_topic_download_books,
                R.string.help_topic_download_books_summary,
                R.string.help_topic_download_books_body));
        topics.add(new HelpTopic(ID_SIMPLE_MODE,
                R.string.help_topic_simple_mode,
                R.string.help_topic_simple_mode_summary,
                R.string.help_simple_mode));
        topics.add(new HelpTopic(ID_VISUAL_MODE,
                R.string.help_topic_visual_mode,
                R.string.help_topic_visual_mode_summary,
                R.string.help_topic_visual_mode_body));
        // サピエ図書館の検索・ダウンロード説明は、未登録時にも
        // 「登録が必要」であることを案内するため常に表示する。
        topics.add(new HelpTopic(ID_SAPIE_LIBRARY,
                R.string.help_topic_sapie_library,
                R.string.help_topic_sapie_library_summary,
                R.string.help_topic_sapie_library_body));
        if (hasSapieCredentials) {
            topics.add(new HelpTopic(ID_SAPIE_DODP,
                    R.string.help_topic_sapie_dodp,
                    R.string.help_topic_sapie_dodp_summary,
                    R.string.help_topic_sapie_dodp_body));
        }
        topics.add(new HelpTopic(ID_SETTINGS_LOG,
                R.string.help_topic_settings_log,
                R.string.help_topic_settings_log_summary,
                R.string.help_topic_settings_log_body));
        return topics;
    }

    /**
     * IDに対応する項目の位置を返す。見つからない場合は -1。
     */
    public static int findIndexById(List<HelpTopic> topics, String id) {
        if (topics == null || id == null) {
            return -1;
        }
        for (int i = 0; i < topics.size(); i++) {
            if (id.equals(topics.get(i).getId())) {
                return i;
            }
        }
        return -1;
    }
}
