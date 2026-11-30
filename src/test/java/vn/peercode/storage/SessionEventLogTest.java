package vn.peercode.storage;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SessionEventLogTest {
    @TempDir Path dir;

    @Test void survivesRestartFiltersAndCoalescesRepeatedEvents() throws Exception {
        Path file=dir.resolve("events.db");
        try(var log=new SessionEventLog(file)) {
            log.append("Chờ: peer chưa kết nối");log.append("Chờ: peer chưa kết nối");log.append("Run 7: CLEAN 2/2");
            log.append("Đã mở phiên Đắc Lắc");log.append("Lỗi kết nối mạng");
            log.append("Literal 100%_rule");
            assertEquals(1,log.search("PEER",20).size());assertEquals("CẦN CHÚ Ý",log.search("peer",20).getFirst().severity());
            assertEquals(2,log.search("peer",20).getFirst().occurrences());assertEquals(1,log.search("clean",20).size());
            assertTrue(log.search("peer",20).getFirst().display(java.time.ZoneId.of("UTC")).contains("lặp 2 lần"));
            assertEquals("Literal 100%_rule",log.search("100%_",20).getFirst().message());
            assertEquals(1,log.search("lỗi",20).size());
            assertEquals(1,log.search("LỖI",20).size());
            assertEquals(1,log.search("cần chú ý",20).size());
            assertEquals(1,log.search("CẦN CHÚ Ý",20).size());
            assertEquals(1,log.search("đã mở",20).size());
            assertEquals(1,log.search("Đắc Lắc",20).size());
            assertEquals(1,log.search("đắc lắc",20).size());
        }
        try(var reopened=new SessionEventLog(file)) {
            assertEquals(2,reopened.search("peer",20).getFirst().occurrences());
            assertEquals(5,reopened.search("",20).size());
        }
    }
}
