package vn.peercode.transfer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.TrustManagerFactory;
import javax.net.ssl.X509TrustManager;

/** Loads explicit PKCS#12 material; callers never get a trust-all TLS context. */
public final class TlsContexts {
    public static SSLContext mutualClient(PeerIdentity self, TlsPeerIdentity remote) throws IOException {
        return mutual(self, id -> id.equals(remote.certificateFingerprint()));
    }

    public static SSLContext mutualServer(PeerIdentity self, java.util.function.Predicate<String> allowed) throws IOException {
        return mutual(self, allowed);
    }

    private static SSLContext mutual(PeerIdentity self, java.util.function.Predicate<String> allowed) throws IOException {
        try {
            KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keys.init(load(self.keyStore(), self.password()), self.password());
            X509TrustManager trust = new X509TrustManager() {
                private void verify(X509Certificate[] chain) throws java.security.cert.CertificateException {
                    if (chain == null || chain.length == 0) throw new java.security.cert.CertificateException("Missing identity");
                    chain[0].checkValidity();
                    if (!allowed.test(TlsPeerIdentity.from(chain[0]).certificateFingerprint()))
                        throw new java.security.cert.CertificateException("Unapproved identity");
                }
                public void checkClientTrusted(X509Certificate[] c, String a) throws java.security.cert.CertificateException { verify(c); }
                public void checkServerTrusted(X509Certificate[] c, String a) throws java.security.cert.CertificateException { verify(c); }
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            };
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(keys.getKeyManagers(), new TrustManager[]{trust}, new SecureRandom());
            return context;
        } catch (GeneralSecurityException e) { throw new IOException("Cannot initialize mutual TLS", e); }
    }

    private TlsContexts() {
    }

    public static SSLContext server(Path keyStoreFile, char[] password) throws IOException {
        try {
            KeyStore keys = load(keyStoreFile, password);
            KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            managers.init(keys, password);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(managers.getKeyManagers(), null, new SecureRandom());
            return context;
        } catch (GeneralSecurityException exception) {
            throw new IOException("Cannot initialize peer TLS identity.", exception);
        }
    }

    public static SSLContext client(Path trustStoreFile, char[] password, TlsPeerIdentity expectedPeer) throws IOException {
        try {
            KeyStore trustStore = load(trustStoreFile, password);
            TrustManagerFactory factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(trustStore);
            X509TrustManager delegate = Arrays.stream(factory.getTrustManagers())
                    .filter(X509TrustManager.class::isInstance)
                    .map(X509TrustManager.class::cast)
                    .findFirst()
                    .orElseThrow(() -> new GeneralSecurityException("No X509 trust manager is available."));
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, new TrustManager[] {new PinnedTrustManager(delegate, expectedPeer)}, new SecureRandom());
            return context;
        } catch (GeneralSecurityException exception) {
            throw new IOException("Cannot initialize pinned TLS client context.", exception);
        }
    }

    public static X509Certificate certificate(Path keyStoreFile, char[] password, String alias) throws IOException {
        try {
            return (X509Certificate) load(keyStoreFile, password).getCertificate(alias);
        } catch (GeneralSecurityException exception) {
            throw new IOException("Cannot read peer certificate.", exception);
        }
    }

    private static KeyStore load(Path file, char[] password) throws IOException, GeneralSecurityException {
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream input = Files.newInputStream(file)) {
            store.load(input, password);
        }
        return store;
    }

    private static final class PinnedTrustManager implements X509TrustManager {
        private final X509TrustManager delegate;
        private final TlsPeerIdentity expectedPeer;

        private PinnedTrustManager(X509TrustManager delegate, TlsPeerIdentity expectedPeer) {
            this.delegate = delegate;
            this.expectedPeer = expectedPeer;
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) throws java.security.cert.CertificateException {
            delegate.checkClientTrusted(chain, authType);
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) throws java.security.cert.CertificateException {
            delegate.checkServerTrusted(chain, authType);
            if (chain == null || chain.length == 0 || !TlsPeerIdentity.from(chain[0]).equals(expectedPeer)) {
                throw new java.security.cert.CertificateException("TLS peer certificate does not match the pinned identity.");
            }
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return delegate.getAcceptedIssuers();
        }
    }
}
