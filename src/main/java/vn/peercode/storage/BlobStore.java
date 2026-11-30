package vn.peercode.storage;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Optional;
import vn.peercode.domain.model.ContentHash;

/** Content-addressed local snapshot storage. Blob bytes never enter SQLite. */
public interface BlobStore {
    StoredBlob store(Path source) throws IOException;

    StoredBlob store(InputStream source, long expectedSize, ContentHash expectedHash) throws IOException;

    Optional<StoredBlob> find(ContentHash hash) throws IOException;

    InputStream open(ContentHash hash) throws IOException;
}
