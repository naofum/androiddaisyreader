package org.androiddaisyreader.help;

import androidx.annotation.StringRes;

/**
 * ヘルプの1項目分のメタデータ。
 */
public final class HelpTopic {
    private final String id;
    @StringRes
    private final int titleRes;
    @StringRes
    private final int summaryRes;
    @StringRes
    private final int bodyRes;

    public HelpTopic(String id, int titleRes, int summaryRes, int bodyRes) {
        this.id = id;
        this.titleRes = titleRes;
        this.summaryRes = summaryRes;
        this.bodyRes = bodyRes;
    }

    public String getId() {
        return id;
    }

    public int getTitleRes() {
        return titleRes;
    }

    public int getSummaryRes() {
        return summaryRes;
    }

    public int getBodyRes() {
        return bodyRes;
    }
}
