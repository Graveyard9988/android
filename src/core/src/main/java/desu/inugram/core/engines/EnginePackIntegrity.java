package desu.inugram.core.engines;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.X509EncodedKeySpec;

public final class EnginePackIntegrity {
    public static final int MAX_CATALOG_BYTES = 64 * 1024;
    public static final long MAX_PACK_BYTES = 128L * 1024L * 1024L;

    private EnginePackIntegrity() {}

    public interface Progress {
        void onPercent(int percent);
    }

    public static void verifyCatalog(byte[] catalog, byte[] signature, byte[] trustedPublicKey)
            throws GeneralSecurityException {
        if (catalog.length == 0 || catalog.length > MAX_CATALOG_BYTES
                || signature.length == 0 || signature.length > 80
                || trustedPublicKey.length == 0 || trustedPublicKey.length > 160) {
            throw new GeneralSecurityException("Invalid engine catalog envelope");
        }
        ECPublicKey key = (ECPublicKey) KeyFactory.getInstance("EC")
                .generatePublic(new X509EncodedKeySpec(trustedPublicKey));
        if (!key.getParams().getOrder().toString(16).equals(
                "ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551")) {
            throw new GeneralSecurityException("Unexpected engine signing key");
        }
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(key);
        verifier.update(catalog);
        if (!verifier.verify(signature)) {
            throw new GeneralSecurityException("Invalid engine catalog signature");
        }
    }

    public static void copyVerified(InputStream network, OutputStream unexposedStaging,
                                    long expectedBytes, String expectedSha256)
            throws IOException, GeneralSecurityException {
        copyVerified(network, unexposedStaging, expectedBytes, expectedSha256, null);
    }

    public static void copyVerified(InputStream network, OutputStream unexposedStaging,
                                    long expectedBytes, String expectedSha256, Progress progress)
            throws IOException, GeneralSecurityException {
        if (expectedBytes <= 0 || expectedBytes > MAX_PACK_BYTES
                || !expectedSha256.matches("[0-9a-f]{64}")) {
            throw new GeneralSecurityException("Invalid signed engine artifact metadata");
        }
        byte[] expected = new byte[32];
        for (int i = 0; i < expected.length; i++) {
            expected[i] = (byte) Integer.parseInt(expectedSha256.substring(i * 2, i * 2 + 2), 16);
        }
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[32 * 1024];
        long count = 0;
        int last = 0;
        int read;
        while ((read = network.read(buffer)) != -1) {
            count += read;
            if (count > expectedBytes) {
                throw new GeneralSecurityException("Engine artifact exceeds signed size");
            }
            digest.update(buffer, 0, read);
            unexposedStaging.write(buffer, 0, read);
            int percent = (int) (count * 100 / expectedBytes);
            if (progress != null && (percent >= last + 5 || percent == 100)) {
                progress.onPercent(percent);
                last = percent;
            }
        }
        if (count != expectedBytes || !MessageDigest.isEqual(digest.digest(), expected)) {
            throw new GeneralSecurityException("Engine artifact does not match signed metadata");
        }
    }
}
