package vn.peercode.config;

/** Immutable application-wide defaults that do not contain credentials or network state. */
public final class AppConfiguration {
    public static final String APPLICATION_NAME = "PeerCode";
    public static final int PROTOCOL_VERSION = 1;
    public static final int DEFAULT_DISCOVERY_PORT = 45_454;
    public static final int DEFAULT_CONTROL_PORT = 45_455;
    public static final int DEFAULT_DATA_PORT = 45_456;

    private AppConfiguration() {
    }
}
