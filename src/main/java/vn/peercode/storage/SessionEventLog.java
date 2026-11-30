package vn.peercode.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Small, durable local session log. Repeated identical events are coalesced. */
public final class SessionEventLog implements AutoCloseable {
    public record Event(long firstAt, long lastAt, String severity, String message, int occurrences) {
        public String display(java.time.ZoneId zone) {
            var time = java.time.Instant.ofEpochMilli(firstAt).atZone(zone)
                .format(java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm:ss"));
            String last=java.time.Instant.ofEpochMilli(lastAt).atZone(zone).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"));
            return time + (occurrences>1?"–"+last:"") + "  " + severity + "  " + message + (occurrences > 1 ? "  (lặp " + occurrences + " lần)" : "");
        }
    }

    private static final int MAX_ROWS = 10_000;
    private static final long RETENTION_MILLIS = java.time.Duration.ofDays(30).toMillis();
    private final Connection database;

    public SessionEventLog(Path file) throws IOException {
        try {
            Path normalized=file.toAbsolutePath().normalize();
            Path parent=normalized.getParent();
            if(parent==null)throw new IOException("Session log path must have a parent");
            Files.createDirectories(parent);
            Path realParent=parent.toRealPath();
            if(Files.isSymbolicLink(parent)||!realParent.equals(parent))throw new IOException("Session log folder link blocked");
            if(Files.isSymbolicLink(normalized))throw new IOException("Session log file link blocked");
            if(Files.exists(normalized,LinkOption.NOFOLLOW_LINKS)&&!Files.isRegularFile(normalized,LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Session log path is not a regular file");
            database=DriverManager.getConnection("jdbc:sqlite:"+normalized);
            if(!normalized.equals(normalized.toRealPath())) {
                database.close();
                throw new IOException("Session log file resolved outside its expected path");
            }
            try(var statement=database.createStatement()) {
                statement.execute("PRAGMA journal_mode=WAL");statement.execute("PRAGMA synchronous=NORMAL");statement.execute("PRAGMA busy_timeout=5000");
                statement.execute("CREATE TABLE IF NOT EXISTS session_events(id INTEGER PRIMARY KEY AUTOINCREMENT,first_at INTEGER NOT NULL,last_at INTEGER NOT NULL,severity TEXT NOT NULL,message TEXT NOT NULL,occurrences INTEGER NOT NULL, fingerprint TEXT NOT NULL)");
                statement.execute("CREATE INDEX IF NOT EXISTS session_events_last ON session_events(last_at DESC)");
            }
            prune(System.currentTimeMillis());
        } catch(SQLException e) { throw new IOException("Không mở được nhật ký phiên",e); }
    }

    public synchronized void append(String raw) throws IOException {
        String message=Objects.toString(raw,"").replace('\u0000',' ').strip();
        if(message.length()>2048)message=message.substring(0,2048)+"…";
        if(message.isBlank())return;
        long now=System.currentTimeMillis();String severity=severity(message),fingerprint=severity+"\n"+message;
        try(var find=database.prepareStatement("SELECT id FROM session_events WHERE fingerprint=? AND last_at>=? ORDER BY id DESC LIMIT 1")) {
            find.setString(1,fingerprint);find.setLong(2,now-10_000);
            try(var row=find.executeQuery()) {
                if(row.next()) {
                    try(var update=database.prepareStatement("UPDATE session_events SET last_at=?,occurrences=occurrences+1 WHERE id=?")) {
                        update.setLong(1,now);update.setLong(2,row.getLong(1));update.executeUpdate();
                    }
                } else try(var insert=database.prepareStatement("INSERT INTO session_events(first_at,last_at,severity,message,occurrences,fingerprint) VALUES(?,?,?,?,1,?)")) {
                    insert.setLong(1,now);insert.setLong(2,now);insert.setString(3,severity);insert.setString(4,message);insert.setString(5,fingerprint);insert.executeUpdate();
                }
            }
            prune(now);
        } catch(SQLException e) { throw new IOException("Không ghi được nhật ký phiên",e); }
    }

    public synchronized List<Event> search(String text,int limit) throws IOException {
        String query=Objects.toString(text,"").strip().toLowerCase(Locale.ROOT);int bounded=Math.max(1,Math.min(limit,1000));
        try(var statement=database.prepareStatement("SELECT first_at,last_at,severity,message,occurrences FROM session_events ORDER BY last_at DESC,id DESC")) {
            try(var rows=statement.executeQuery()) {
                var result=new java.util.ArrayList<Event>();
                while(rows.next()) {
                    String severity=rows.getString(3),message=rows.getString(4);
                    if(query.isEmpty()||message.toLowerCase(Locale.ROOT).contains(query)||severity.toLowerCase(Locale.ROOT).contains(query)) {
                        result.add(new Event(rows.getLong(1),rows.getLong(2),severity,message,rows.getInt(5)));
                        if(result.size()>=bounded)break;
                    }
                }
                return List.copyOf(result);
            }
        } catch(SQLException e) { throw new IOException("Không đọc được nhật ký phiên",e); }
    }

    private void prune(long now)throws SQLException {
        try(var statement=database.prepareStatement("DELETE FROM session_events WHERE last_at<? OR id NOT IN (SELECT id FROM session_events ORDER BY last_at DESC,id DESC LIMIT ?)")) {
            statement.setLong(1,now-RETENTION_MILLIS);statement.setInt(2,MAX_ROWS);statement.executeUpdate();
        }
    }

    private static String severity(String message) {
        String lower=message.toLowerCase(Locale.ROOT);
        if(lower.contains("lỗi")||lower.contains("error")||lower.contains("fail")||lower.contains("không đóng"))return "LỖI";
        if(lower.startsWith("chờ")||lower.contains("thử lại")||lower.contains("offline")||lower.contains("blocked"))return "CẦN CHÚ Ý";
        return "THÔNG TIN";
    }

    @Override public synchronized void close() throws IOException { try { database.close(); } catch(SQLException e) { throw new IOException("Không đóng được nhật ký phiên",e); } }
}
