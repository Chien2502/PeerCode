package vn.peercode.session;
import java.util.*;
import vn.peercode.domain.model.*;
public record SessionHead(RelativeProjectPath path, FileHead head, long size, String author) {
    public SessionHead {
        Objects.requireNonNull(path);Objects.requireNonNull(head);Objects.requireNonNull(author);
        if(size<0||size>vn.peercode.storage.LocalBlobStore.MAX_BLOB_SIZE||(!head.exists()&&size!=0))throw new IllegalArgumentException("Invalid file head size");
    }
    public Map<String,String> fields() {
        Map<String,String> fields = new LinkedHashMap<>();
        fields.put("path", path.value()); fields.put("revision", Long.toString(head.revision().value()));
        fields.put("exists", Boolean.toString(head.exists())); fields.put("hash", head.exists() ? head.contentHash().value() : "");
        fields.put("size", Long.toString(size)); fields.put("author", author);
        return fields;
    }
    public static SessionHead from(Map<String,String> fields) {
        boolean exists = Boolean.parseBoolean(fields.get("exists"));
        return new SessionHead(new RelativeProjectPath(fields.get("path")),
            new FileHead(new FileRevision(Long.parseLong(fields.get("revision"))), exists,
                exists ? new ContentHash(fields.get("hash")) : null),
            Long.parseLong(fields.get("size")), fields.get("author"));
    }
}
