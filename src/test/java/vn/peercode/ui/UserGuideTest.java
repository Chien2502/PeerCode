package vn.peercode.ui;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class UserGuideTest {
    @Test void searchSupportsVietnameseAccentsAndUnaccentedQueries() {
        assertEquals(UserGuide.search("mất kết nối"), UserGuide.search("MAT KET NOI"));
        assertTrue(UserGuide.search("dong bo workspace").stream().anyMatch(t -> t.id().equals("workspace")));
        assertTrue(UserGuide.search("xuat nhanh").stream().anyMatch(t -> t.id().equals("results")));
        assertTrue(UserGuide.search("zzzz-no-such-topic-987").isEmpty());
        assertEquals(UserGuide.topics(), UserGuide.search("  "));
    }
    @Test void quickstartAndContextualHelpHaveUsableStepsAndSafeNavigation() {
        assertEquals(4, UserGuide.topic("start").sections().size());
        for (var topic : UserGuide.topics()) {
            assertFalse(topic.sections().isEmpty());
            assertFalse(topic.summary().isBlank());
            assertNotNull(topic.destination());
        }
        assertTrue(UserGuide.topic("conflicts").sections().stream().anyMatch(s -> s.text().contains("ĐÃ GHÉP")));
        assertTrue(UserGuide.topic("results").sections().stream().anyMatch(s -> s.text().contains("không chuyển bạn sang nhánh")));
        assertSame(UserGuide.topic("start"), UserGuide.topic("missing"));
        assertEquals(UserGuide.topics().size(), UserGuide.topics().stream().map(UserGuide.Topic::id).distinct().count());
    }
}
