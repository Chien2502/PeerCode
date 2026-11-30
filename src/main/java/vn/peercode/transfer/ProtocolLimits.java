package vn.peercode.transfer;

/** Hard limits for the phase-3 wire protocol. */
public final class ProtocolLimits {
    public static final int PROTOCOL_VERSION = 1;
    public static final int MAX_CONTROL_FRAME_BYTES = 16 * 1024;
    public static final int MAX_ERROR_MESSAGE_BYTES = 512;
    public static final int SOCKET_TIMEOUT_MILLIS = 15_000;
    public static final int DEFAULT_RETRY_ATTEMPTS = 2;

    private ProtocolLimits() {
    }
}
