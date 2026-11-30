package vn.peercode.transfer;

import java.security.MessageDigest;
import java.security.cert.CertificateEncodingException;
import java.security.cert.X509Certificate;
import java.util.HexFormat;
import java.util.Objects;

/** SHA-256 fingerprint of the leaf certificate used to pin one peer identity. */
public record TlsPeerIdentity(String certificateFingerprint) {
    public TlsPeerIdentity {
        Objects.requireNonNull(certificateFingerprint, "certificateFingerprint must not be null");
        certificateFingerprint = certificateFingerprint.toLowerCase(java.util.Locale.ROOT);
        if (!certificateFingerprint.matches("[0-9a-f]{64}")) {
            throw new IllegalArgumentException("Certificate fingerprint must be a SHA-256 hex value.");
        }
    }

    public static TlsPeerIdentity from(X509Certificate certificate) {
        try {
            return new TlsPeerIdentity(HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(certificate.getEncoded())));
        } catch (CertificateEncodingException exception) {
            throw new IllegalArgumentException("Cannot encode peer certificate.", exception);
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Java runtime does not provide SHA-256.", exception);
        }
    }
}
