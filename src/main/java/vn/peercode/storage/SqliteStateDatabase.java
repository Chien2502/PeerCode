package vn.peercode.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.Optional;
import vn.peercode.domain.model.ContentHash;

/** Local metadata database. The database is never replicated between peers. */
public final class SqliteStateDatabase implements AutoCloseable {
    private final Connection connection;

    public SqliteStateDatabase(Path stateRoot) throws IOException, SQLException {
        Files.createDirectories(stateRoot);
        Path database = stateRoot.resolve("state.db").toAbsolutePath();
        connection = DriverManager.getConnection("jdbc:sqlite:" + database);
        initialize();
    }

    public synchronized void recordBlob(StoredBlob blob) throws SQLException {
        String sql = """
                INSERT INTO local_blobs(hash, byte_size, relative_location, recorded_at)
                VALUES (?, ?, ?, ?)
                ON CONFLICT(hash) DO UPDATE SET
                  byte_size = excluded.byte_size,
                  relative_location = excluded.relative_location,
                  recorded_at = excluded.recorded_at
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, blob.hash().value());
            statement.setLong(2, blob.size());
            statement.setString(3, blob.location().toString());
            statement.setString(4, Instant.now().toString());
            statement.executeUpdate();
        }
    }

    public synchronized Optional<StoredBlob> findBlob(ContentHash hash) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT byte_size, relative_location FROM local_blobs WHERE hash = ?")) {
            statement.setString(1, hash.value());
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    return Optional.empty();
                }
                return Optional.of(new StoredBlob(hash, result.getLong("byte_size"),
                        Path.of(result.getString("relative_location"))));
            }
        }
    }

    private void initialize() throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("PRAGMA synchronous=FULL");
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS schema_migrations (
                        version INTEGER PRIMARY KEY,
                        applied_at TEXT NOT NULL
                    )
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS local_blobs (
                        hash TEXT PRIMARY KEY,
                        byte_size INTEGER NOT NULL CHECK(byte_size >= 0),
                        relative_location TEXT NOT NULL,
                        recorded_at TEXT NOT NULL
                    )
                    """);
            statement.execute("INSERT OR IGNORE INTO schema_migrations(version, applied_at) VALUES (1, datetime('now'))");
        }
    }

    @Override
    public synchronized void close() throws SQLException {
        connection.close();
    }
}
