package vn.peercode.transfer;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.SocketException;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import vn.peercode.storage.BlobStore;
import vn.peercode.storage.StoredBlob;

/** TLS server that serves only blobs already verified by the local blob store. */
public final class BlobTransferServer implements AutoCloseable {
    private final BlobStore blobStore;
    private final SSLServerSocket socket;
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final Thread acceptThread;
    private volatile boolean running = true;
    private final java.util.function.BiPredicate<String, vn.peercode.domain.model.ContentHash> authorize;
    private final java.util.concurrent.Semaphore slots = new java.util.concurrent.Semaphore(16);
    private final java.util.Set<SSLSocket> connections = java.util.concurrent.ConcurrentHashMap.newKeySet();

    public BlobTransferServer(SSLContext context, InetAddress bindAddress, int port, BlobStore blobStore) throws IOException {
        this(context, bindAddress, port, blobStore, null);
    }

    public BlobTransferServer(SSLContext context, InetAddress bindAddress, int port, BlobStore blobStore,
            java.util.function.BiPredicate<String, vn.peercode.domain.model.ContentHash> authorize) throws IOException {
        this.authorize = authorize;
        this.blobStore = Objects.requireNonNull(blobStore, "blobStore must not be null");
        this.socket = (SSLServerSocket) context.getServerSocketFactory().createServerSocket(port, 32, bindAddress);
        this.socket.setSoTimeout(1_000);
        this.socket.setNeedClientAuth(authorize != null);
        this.socket.setEnabledProtocols(new String[]{"TLSv1.3"});
        this.acceptThread = Thread.ofVirtual().name("peercode-blob-accept").start(this::acceptLoop);
    }

    public int port() {
        return socket.getLocalPort();
    }

    private void acceptLoop() {
        while (running) {
            try {
                SSLSocket peer = (SSLSocket) socket.accept();
                if (!slots.tryAcquire()) { peer.close(); continue; }
                connections.add(peer);
                workers.submit(() -> serve(peer));
            } catch (java.net.SocketTimeoutException ignored) {
                // Periodically observe close().
            } catch (SocketException exception) {
                if (running) {
                    running = false;
                }
            } catch (IOException exception) {
                if (running) {
                    running = false;
                }
            }
        }
    }

    private void serve(SSLSocket peer) {
        try (peer) {
            peer.setSoTimeout(ProtocolLimits.SOCKET_TIMEOUT_MILLIS);
            peer.setEnabledProtocols(new String[] {"TLSv1.3"});
            peer.startHandshake();
            DataInputStream input = new DataInputStream(new BufferedInputStream(peer.getInputStream()));
            DataOutputStream output = new DataOutputStream(new BufferedOutputStream(peer.getOutputStream()));
            TransferRequest request = WireCodec.readRequest(input);
            if (authorize != null) {
                String id = TlsPeerIdentity.from((java.security.cert.X509Certificate)peer.getSession().getPeerCertificates()[0]).certificateFingerprint();
                if (!authorize.test(id, request.hash())) {
                    WireCodec.writeReject(output, "Membership or blob access denied.");
                    return;
                }
            }
            StoredBlob blob = blobStore.find(request.hash()).orElse(null);
            if (blob == null || blob.size() != request.size()) {
                WireCodec.writeReject(output, "Requested blob is unavailable.");
                return;
            }
            WireCodec.writeAccept(output);
            try (InputStream bytes = blobStore.open(request.hash())) {
                bytes.transferTo(output);
                output.flush();
            }
            WireCodec.expectComplete(input);
        } catch (IOException | RuntimeException ignored) {
            // A failed or cancelled transfer leaves no remote state to repair.
        } finally { connections.remove(peer); slots.release(); }
    }

    @Override
    public void close() throws IOException {
        running = false;
        socket.close();
        for (SSLSocket peer : connections) try { peer.close(); } catch (IOException ignored) {}
        workers.close();
    }
}
