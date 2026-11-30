package vn.peercode.transfer;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import vn.peercode.domain.model.ContentHash;

/** Length-prefixed, bounded control frames. Blob payloads never pass through this codec. */
final class WireCodec {
    static final byte REQUEST = 1;
    static final byte ACCEPT = 2;
    static final byte REJECT = 3;
    static final byte COMPLETE = 4;
    private static final int REQUEST_BYTES = Integer.BYTES + Long.BYTES + 32;

    private WireCodec() {
    }

    static void writeRequest(DataOutputStream output, TransferRequest request) throws IOException {
        byte[] payload = new byte[REQUEST_BYTES];
        java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(payload);
        buffer.putInt(ProtocolLimits.PROTOCOL_VERSION);
        buffer.putLong(request.size());
        buffer.put(hexToBytes(request.hash().value()));
        writeFrame(output, REQUEST, payload);
    }

    static TransferRequest readRequest(DataInputStream input) throws IOException {
        Frame frame = readFrame(input);
        if (frame.type != REQUEST || frame.payload.length != REQUEST_BYTES) {
            throw new IOException("Expected one valid blob request frame.");
        }
        java.nio.ByteBuffer buffer = java.nio.ByteBuffer.wrap(frame.payload);
        if (buffer.getInt() != ProtocolLimits.PROTOCOL_VERSION) {
            throw new IOException("Unsupported protocol version.");
        }
        long size = buffer.getLong();
        byte[] hash = new byte[32];
        buffer.get(hash);
        try {
            return new TransferRequest(new ContentHash(bytesToHex(hash)), size);
        } catch (IllegalArgumentException exception) {
            throw new IOException("Invalid blob request.", exception);
        }
    }

    static void writeAccept(DataOutputStream output) throws IOException {
        writeFrame(output, ACCEPT, new byte[0]);
    }

    static void writeComplete(DataOutputStream output) throws IOException {
        writeFrame(output, COMPLETE, new byte[0]);
    }

    static void writeReject(DataOutputStream output, String reason) throws IOException {
        byte[] payload = reason.getBytes(StandardCharsets.UTF_8);
        if (payload.length > ProtocolLimits.MAX_ERROR_MESSAGE_BYTES) {
            payload = Arrays.copyOf(payload, ProtocolLimits.MAX_ERROR_MESSAGE_BYTES);
        }
        writeFrame(output, REJECT, payload);
    }

    static void expectAccept(DataInputStream input) throws IOException {
        Frame frame = readFrame(input);
        if (frame.type == REJECT) {
            throw new PeerRejectedTransferException(new String(frame.payload, StandardCharsets.UTF_8));
        }
        if (frame.type != ACCEPT || frame.payload.length != 0) {
            throw new IOException("Peer returned an invalid transfer response.");
        }
    }

    static void expectComplete(DataInputStream input) throws IOException {
        Frame frame = readFrame(input);
        if (frame.type != COMPLETE || frame.payload.length != 0) {
            throw new IOException("Peer did not confirm transfer completion.");
        }
    }

    private static void writeFrame(DataOutputStream output, byte type, byte[] payload) throws IOException {
        int size = 1 + payload.length;
        if (size > ProtocolLimits.MAX_CONTROL_FRAME_BYTES) {
            throw new IOException("Control frame exceeds protocol limit.");
        }
        output.writeInt(size);
        output.writeByte(type);
        output.write(payload);
        output.flush();
    }

    private static Frame readFrame(DataInputStream input) throws IOException {
        int size;
        try {
            size = input.readInt();
        } catch (EOFException exception) {
            throw new IOException("Peer closed before completing a control frame.", exception);
        }
        if (size < 1 || size > ProtocolLimits.MAX_CONTROL_FRAME_BYTES) {
            throw new IOException("Invalid control frame length: " + size);
        }
        byte type = input.readByte();
        byte[] payload = input.readNBytes(size - 1);
        if (payload.length != size - 1) {
            throw new IOException("Truncated control frame.");
        }
        return new Frame(type, payload);
    }

    private static byte[] hexToBytes(String value) {
        return java.util.HexFormat.of().parseHex(value);
    }

    private static String bytesToHex(byte[] value) {
        return java.util.HexFormat.of().formatHex(value);
    }

    private record Frame(byte type, byte[] payload) {
    }
}
