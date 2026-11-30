package vn.peercode.session;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Bounded allowlisted string-map codec; never Java object deserialization. */
public final class MetadataWire {
    public static final int MAX_FRAME = 256 * 1024;
    private MetadataWire() {}
    public static byte[] encode(Map<String,String> fields) throws IOException {
        if (fields.size() > 4096) throw new IOException("Too many fields");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(1); out.writeInt(fields.size());
            for (var entry : new TreeMap<>(fields).entrySet()) {
                writeString(out, entry.getKey()); writeString(out, entry.getValue());
                if (bytes.size() > MAX_FRAME) throw new IOException("Metadata too large");
            }
        }
        return bytes.toByteArray();
    }
    public static Map<String,String> decode(byte[] bytes) throws IOException {
        if (bytes.length > MAX_FRAME) throw new IOException("Metadata too large");
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            if (in.readInt() != 1) throw new IOException("Unsupported protocol");
            int count = in.readInt();
            if (count < 0 || count > 4096) throw new IOException("Invalid field count");
            Map<String,String> result = new LinkedHashMap<>();
            for (int i = 0; i < count; i++) {
                if (result.put(readString(in), readString(in)) != null) throw new IOException("Duplicate field");
            }
            if (in.available() != 0) throw new IOException("Trailing metadata");
            return result;
        }
    }
    public static void send(OutputStream stream, Map<String,String> fields) throws IOException {
        byte[] bytes = encode(fields); DataOutputStream out = new DataOutputStream(stream);
        out.writeInt(bytes.length); out.write(bytes); out.flush();
    }
    public static Map<String,String> receive(InputStream stream) throws IOException {
        DataInputStream in = new DataInputStream(stream); int size = in.readInt();
        if (size < 8 || size > MAX_FRAME) throw new IOException("Invalid metadata frame length");
        byte[] bytes = in.readNBytes(size);
        if (bytes.length != size) throw new EOFException("Truncated metadata");
        return decode(bytes);
    }
    private static void writeString(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_FRAME) throw new IOException("Field too large");
        out.writeInt(bytes.length); out.write(bytes);
    }
    private static String readString(DataInputStream in) throws IOException {
        int size = in.readInt();
        if (size < 0 || size > in.available()) throw new IOException("Invalid string length");
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(in.readNBytes(size))).toString();
    }
    public static String required(Map<String,String> fields, String key) throws IOException {
        String value = fields.get(key);
        if (value == null) throw new IOException("Missing field: " + key);
        return value;
    }
}
