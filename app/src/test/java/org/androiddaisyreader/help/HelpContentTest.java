package org.androiddaisyreader.help;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class HelpContentTest {

    @Test
    public void topicsWithoutSapieCredentialsHideDodpButShowNoteTopic() {
        List<HelpTopic> topics = HelpContent.getTopics(false);
        assertTrue(contains(topics, HelpContent.ID_SAPIE_LIBRARY));
        assertFalse(contains(topics, HelpContent.ID_SAPIE_DODP));
        assertFalse(HelpContent.findIndexById(topics, HelpContent.ID_SAPIE_DODP) >= 0);
    }

    @Test
    public void topicsWithSapieCredentialsIncludeDodp() {
        List<HelpTopic> topics = HelpContent.getTopics(true);
        assertTrue(contains(topics, HelpContent.ID_SAPIE_LIBRARY));
        assertTrue(contains(topics, HelpContent.ID_SAPIE_DODP));
        int index = HelpContent.findIndexById(topics, HelpContent.ID_SAPIE_DODP);
        assertTrue(index >= 0);
        assertEquals(HelpContent.ID_SAPIE_DODP, topics.get(index).getId());
    }

    private boolean contains(List<HelpTopic> topics, String id) {
        for (HelpTopic topic : topics) {
            if (id.equals(topic.getId())) {
                return true;
            }
        }
        return false;
    }
}
