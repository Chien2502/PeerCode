package vn.peercode.transfer;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Presents exactly the promised number of raw bytes without closing the socket stream. */
final class ExactLengthInputStream extends FilterInputStream {
    private long remaining;

    ExactLengthInputStream(InputStream input, long size) {
        super(input);
        this.remaining = size;
    }

    @Override
    public int read() throws IOException {
        checkCancellation();
        if (remaining == 0) {
            return -1;
        }
        int value = in.read();
        if (value < 0) {
            throw new IOException("Peer sent fewer blob bytes than promised.");
        }
        remaining--;
        return value;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        java.util.Objects.checkFromIndexSize(offset, length, buffer.length);
        if (length == 0) return 0;
        checkCancellation();
        if (remaining == 0) {
            return -1;
        }
        int read = in.read(buffer, offset, (int) Math.min(length, remaining));
        if (read < 0) {
            throw new IOException("Peer sent fewer blob bytes than promised.");
        }
        remaining -= read;
        return read;
    }

    @Override
    public void close() {
        // Socket lifetime belongs to the transfer client.
    }

    private static void checkCancellation() throws IOException {
        if (Thread.currentThread().isInterrupted()) {
            throw new IOException("Blob transfer was cancelled.");
        }
    }
}
