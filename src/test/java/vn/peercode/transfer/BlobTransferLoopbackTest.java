package vn.peercode.transfer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import vn.peercode.storage.LocalBlobStore;
import vn.peercode.storage.StoredBlob;

class BlobTransferLoopbackTest {
    private static final char[] PASSWORD = "changeit".toCharArray();

    @TempDir
    Path temporaryDirectory;

    @Test
    void transfersVerifiedRawBytesOverPinnedTls() throws Exception {
        TlsMaterial tls = createTlsMaterial();
        LocalBlobStore senderStore = new LocalBlobStore(temporaryDirectory.resolve("sender"));
        byte[] expected = "class TransferTest { String name = \"PeerCode\"; }".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        StoredBlob source = senderStore.store(new java.io.ByteArrayInputStream(expected), expected.length,
                new vn.peercode.domain.model.ContentHash(java.util.HexFormat.of().formatHex(
                        java.security.MessageDigest.getInstance("SHA-256").digest(expected))));
        LocalBlobStore receiverStore = new LocalBlobStore(temporaryDirectory.resolve("receiver"));

        try (BlobTransferServer server = new BlobTransferServer(TlsContexts.server(tls.keyStore, PASSWORD),
                InetAddress.getLoopbackAddress(), 0, senderStore)) {
            BlobTransferClient client = new BlobTransferClient(TlsContexts.client(tls.trustStore, PASSWORD, tls.identity), receiverStore, 1);
            TransferReceipt receipt = client.fetch(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.port()),
                    new TransferRequest(source.hash(), source.size()));

            assertEquals(1, receipt.attempts());
            assertEquals(source.hash(), receipt.blob().hash());
            assertEquals(source.size(), client.metricsFor(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.port())).receivedBytes());
            assertEquals(1, client.metricsFor(new InetSocketAddress(InetAddress.getLoopbackAddress(), server.port())).completedTransfers());
            try (var bytes = receiverStore.open(source.hash())) {
                assertArrayEquals(expected, bytes.readAllBytes());
            }
        }
    }

    @Test
    void rejectsPeerWhenCertificateDoesNotMatchPin() throws Exception {
        TlsMaterial tls = createTlsMaterial();
        LocalBlobStore senderStore = new LocalBlobStore(temporaryDirectory.resolve("sender"));
        LocalBlobStore receiverStore = new LocalBlobStore(temporaryDirectory.resolve("receiver"));
        try (BlobTransferServer server = new BlobTransferServer(TlsContexts.server(tls.keyStore, PASSWORD),
                InetAddress.getLoopbackAddress(), 0, senderStore)) {
            BlobTransferClient client = new BlobTransferClient(TlsContexts.client(tls.trustStore, PASSWORD,
                    new TlsPeerIdentity("0".repeat(64))), receiverStore, 1);
            assertThrows(IOException.class, () -> client.fetch(
                    new InetSocketAddress(InetAddress.getLoopbackAddress(), server.port()),
                    new TransferRequest(new vn.peercode.domain.model.ContentHash("0".repeat(64)), 0)));
            assertFalse(receiverStore.find(new vn.peercode.domain.model.ContentHash("0".repeat(64))).isPresent());
        }
    }

    private TlsMaterial createTlsMaterial() throws Exception {
        Path keys = temporaryDirectory.resolve("peer.p12");
        Path certificate = temporaryDirectory.resolve("peer.pem");
        Path trust = temporaryDirectory.resolve("trust.p12");
        runKeytool("-genkeypair", "-alias", "peer", "-keyalg", "EC", "-groupname", "secp256r1", "-dname", "CN=PeerCode",
                "-ext", "SAN=IP:127.0.0.1", "-validity", "2", "-storetype", "PKCS12", "-keystore", keys.toString(),
                "-storepass", String.valueOf(PASSWORD), "-keypass", String.valueOf(PASSWORD), "-noprompt");
        runKeytool("-exportcert", "-rfc", "-alias", "peer", "-keystore", keys.toString(), "-storepass", String.valueOf(PASSWORD),
                "-file", certificate.toString());
        runKeytool("-importcert", "-noprompt", "-alias", "peer", "-file", certificate.toString(), "-storetype", "PKCS12",
                "-keystore", trust.toString(), "-storepass", String.valueOf(PASSWORD));
        return new TlsMaterial(keys, trust, TlsPeerIdentity.from(TlsContexts.certificate(keys, PASSWORD, "peer")));
    }

    @Test
    void corruptPeerBytesAreRejectedWithoutPublishingOrLeavingParts() throws Exception {
        TlsMaterial tls = createTlsMaterial();
        byte[] promised = "original".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var hash = vn.peercode.sync.WorkspaceEngine.hash(promised);
        var receiver = new LocalBlobStore(temporaryDirectory.resolve("receiver"));
        try (var listener = (javax.net.ssl.SSLServerSocket)TlsContexts.server(tls.keyStore, PASSWORD)
                .getServerSocketFactory().createServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            Thread sender = Thread.ofVirtual().start(() -> {
                try (var socket = (javax.net.ssl.SSLSocket)listener.accept()) {
                    socket.setSoTimeout(5000);socket.startHandshake();
                    var input = new java.io.DataInputStream(socket.getInputStream());
                    var output = new java.io.DataOutputStream(socket.getOutputStream());
                    WireCodec.readRequest(input);WireCodec.writeAccept(output);
                    output.write("tampered".getBytes(java.nio.charset.StandardCharsets.UTF_8));output.flush();
                } catch (IOException ignored) {}
            });
            var client = new BlobTransferClient(TlsContexts.client(tls.trustStore, PASSWORD, tls.identity), receiver, 1);
            assertThrows(IOException.class, () -> client.fetch(
                new InetSocketAddress(InetAddress.getLoopbackAddress(), listener.getLocalPort()), new TransferRequest(hash, promised.length)));
            sender.join(5000);
            assertFalse(receiver.find(hash).isPresent());
            try (var parts = java.nio.file.Files.list(temporaryDirectory.resolve("receiver/blobs/incoming"))) {
                assertEquals(0, parts.count());
            }
        }
    }

    private static void runKeytool(String... arguments) throws Exception {
        Path executable = Path.of(System.getProperty("java.home"), "bin", "keytool.exe");
        if (!java.nio.file.Files.isRegularFile(executable)) {
            executable = Path.of(System.getProperty("java.home"), "bin", "keytool");
        }
        List<String> command = new java.util.ArrayList<>();
        command.add(executable.toString());
        command.addAll(List.of(arguments));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new IOException("keytool could not prepare temporary TLS material: " + output);
        }
    }

    private record TlsMaterial(Path keyStore, Path trustStore, TlsPeerIdentity identity) {
    }
}
