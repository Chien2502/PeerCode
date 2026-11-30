package vn.peercode.transfer;

import java.io.IOException;

/** The remote peer understood a request but declined to serve it. */
public final class PeerRejectedTransferException extends IOException {
    public PeerRejectedTransferException(String message) {
        super(message);
    }
}
