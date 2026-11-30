package vn.peercode.transfer;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import vn.peercode.storage.BlobStore;
import vn.peercode.storage.StoredBlob;

/** Retrieves a raw blob through a pinned TLS connection and verifies it before publishing locally. */
public final class BlobTransferClient {
    private final SSLContext tls;
    private final BlobStore blobStore;
    private final int attempts;
    private final ConcurrentHashMap<InetSocketAddress, PeerTransferMetrics> metrics = new ConcurrentHashMap<>();

    public BlobTransferClient(SSLContext tls, BlobStore blobStore) {
        this(tls, blobStore, ProtocolLimits.DEFAULT_RETRY_ATTEMPTS);
    }

    public BlobTransferClient(SSLContext tls, BlobStore blobStore, int attempts) {
        this.tls = Objects.requireNonNull(tls, "tls must not be null");
        this.blobStore = Objects.requireNonNull(blobStore, "blobStore must not be null");
        if (attempts < 1 || attempts > 5) {
            throw new IllegalArgumentException("Retry attempts must be between 1 and 5.");
        }
        this.attempts = attempts;
    }

    public TransferReceipt fetch(InetSocketAddress peer, TransferRequest request) throws IOException {
        PeerTransferMetrics peerMetrics = metrics.computeIfAbsent(peer, ignored -> new PeerTransferMetrics());
        long started = System.nanoTime();
        IOException lastFailure = null;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Transfer cancelled");
            try {
                StoredBlob blob = fetchOnce(peer, request);
                peerMetrics.completed(blob.size());
                return new TransferReceipt(blob, attempt, Duration.ofNanos(System.nanoTime() - started));
            } catch (PeerRejectedTransferException exception) {
                peerMetrics.failed();
                throw exception;
            } catch (IOException exception) {
                lastFailure = exception;
            }
        }
        peerMetrics.failed();
        throw new IOException("Blob transfer failed after " + attempts + " attempt(s).", lastFailure);
    }

    public PeerTransferMetrics metricsFor(InetSocketAddress peer) {
        return metrics.computeIfAbsent(peer, ignored -> new PeerTransferMetrics());
    }

    private StoredBlob fetchOnce(InetSocketAddress peer, TransferRequest request) throws IOException {
        try (SSLSocket socket = (SSLSocket) tls.getSocketFactory().createSocket()) {
            socket.connect(peer, ProtocolLimits.SOCKET_TIMEOUT_MILLIS);
            socket.setSoTimeout(ProtocolLimits.SOCKET_TIMEOUT_MILLIS);
            socket.setEnabledProtocols(new String[] {"TLSv1.3"});
            socket.startHandshake();
            DataOutputStream output = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            DataInputStream input = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            WireCodec.writeRequest(output, request);
            WireCodec.expectAccept(input);
            StoredBlob stored = blobStore.store(new ExactLengthInputStream(input, request.size()), request.size(), request.hash());
            WireCodec.writeComplete(output);
            return stored;
        }
    }
}
