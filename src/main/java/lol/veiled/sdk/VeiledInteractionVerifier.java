package lol.veiled.sdk;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.HexFormat;
import java.util.Objects;

public final class VeiledInteractionVerifier {

    private static final byte[] ED25519_X509_PREFIX = new byte[] {
            0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00
    };

    private static final HexFormat HEX = HexFormat.of();

    private final PublicKey publicKey;

    public VeiledInteractionVerifier(String publicKeyHex) {
        this(decodePublicKey(publicKeyHex));
    }

    public VeiledInteractionVerifier(PublicKey publicKey) {
        this.publicKey = Objects.requireNonNull(publicKey, "publicKey must not be null");
    }

    public boolean verify(String signatureHex, String timestamp, String rawBody) {
        if (rawBody == null) {
            return false;
        }
        return verify(signatureHex, timestamp, rawBody.getBytes(StandardCharsets.UTF_8));
    }

    public boolean verify(String signatureHex, String timestamp, byte[] rawBody) {
        if (signatureHex == null || timestamp == null || rawBody == null) {
            return false;
        }
        byte[] signatureBytes;
        try {
            signatureBytes = HEX.parseHex(signatureHex.trim());
        } catch (IllegalArgumentException e) {
            return false;
        }
        if (signatureBytes.length != 64) {
            return false;
        }
        try {
            Signature sig = Signature.getInstance("Ed25519");
            sig.initVerify(publicKey);
            sig.update(timestamp.getBytes(StandardCharsets.UTF_8));
            sig.update(rawBody);
            return sig.verify(signatureBytes);
        } catch (GeneralSecurityException e) {
            return false;
        }
    }

    public static boolean verify(String publicKeyHex, String signatureHex, String timestamp, String rawBody) {
        try {
            return new VeiledInteractionVerifier(publicKeyHex).verify(signatureHex, timestamp, rawBody);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static KeyPair generateKeyPair() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("Ed25519");
            return kpg.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ed25519 KeyPairGenerator unavailable in this JDK", e);
        }
    }

    public static String toRawPublicKeyHex(PublicKey publicKey) {
        byte[] encoded = Objects.requireNonNull(publicKey, "publicKey must not be null").getEncoded();
        if (encoded.length < 32) {
            throw new IllegalArgumentException("Invalid Ed25519 public key encoding");
        }
        byte[] raw = new byte[32];
        System.arraycopy(encoded, encoded.length - 32, raw, 0, 32);
        return HEX.formatHex(raw);
    }

    public static String sign(PrivateKey privateKey, String timestamp, String rawBody) {
        Objects.requireNonNull(privateKey, "privateKey must not be null");
        Objects.requireNonNull(timestamp, "timestamp must not be null");
        Objects.requireNonNull(rawBody, "rawBody must not be null");
        try {
            Signature sig = Signature.getInstance("Ed25519");
            sig.initSign(privateKey);
            sig.update(timestamp.getBytes(StandardCharsets.UTF_8));
            sig.update(rawBody.getBytes(StandardCharsets.UTF_8));
            return HEX.formatHex(sig.sign());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to sign Ed25519 payload", e);
        }
    }

    public static PublicKey decodePublicKey(String publicKeyHex) {
        Objects.requireNonNull(publicKeyHex, "publicKeyHex must not be null");
        byte[] raw = HEX.parseHex(publicKeyHex.trim());
        if (raw.length != 32) {
            throw new IllegalArgumentException("Ed25519 public key must be 32 bytes (64 hex chars), got " + raw.length);
        }
        byte[] x509 = new byte[ED25519_X509_PREFIX.length + 32];
        System.arraycopy(ED25519_X509_PREFIX, 0, x509, 0, ED25519_X509_PREFIX.length);
        System.arraycopy(raw, 0, x509, ED25519_X509_PREFIX.length, 32);
        try {
            KeyFactory kf = KeyFactory.getInstance("Ed25519");
            return kf.generatePublic(new X509EncodedKeySpec(x509));
        } catch (GeneralSecurityException e) {
            throw new IllegalArgumentException("Failed to decode Ed25519 public key", e);
        }
    }
}
