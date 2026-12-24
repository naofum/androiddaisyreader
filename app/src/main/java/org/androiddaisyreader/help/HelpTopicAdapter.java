package org.androiddaisyreader.help;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.TextView;

import androidx.annotation.NonNull;

import com.github.naofum.androiddaisyreader.R;

import java.util.List;

/**
 * ヘルプ目次用の2行リストアダプター。
 */
public class HelpTopicAdapter extends ArrayAdapter<HelpTopic> {

    private final LayoutInflater inflater;

    public HelpTopicAdapter(Context context, List<HelpTopic> topics) {
        super(context, 0, topics);
        inflater = LayoutInflater.from(context);
    }

    @NonNull
    @Override
    public View getView(int position, View convertView, @NonNull ViewGroup parent) {
        View view = convertView;
        if (view == null) {
            view = inflater.inflate(R.layout.item_help_topic, parent, false);
        }
        HelpTopic topic = getItem(position);
        TextView title = view.findViewById(R.id.help_topic_title);
        TextView summary = view.findViewById(R.id.help_topic_summary);
        if (topic != null) {
            String titleText = getContext().getString(topic.getTitleRes());
            String summaryText = getContext().getString(topic.getSummaryRes());
            title.setText(titleText);
            summary.setText(summaryText);
            view.setContentDescription(titleText + ", " + summaryText);
        }
        return view;
    }
}
