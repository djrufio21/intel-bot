package my.raj.jarvis;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;

/**
 * The phone's private key lives in Samsung's secure hardware and can't be
 * copied off the phone. Jarvis only answers requests signed with it.
 */
final class DeviceKey {
    private static final String ALIAS = "jarvis-device";

    static synchronized String publicKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) create();
        return Base64.encodeToString(ks.getCertificate(ALIAS).getPublicKey().getEncoded(), Base64.NO_WRAP);
    }

    /** New key: used when pairing again, so an old pairing stops working. */
    static synchronized void create() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) ks.deleteEntry(ALIAS);
        try {
            generate(true);
        } catch (Exception noStrongBox) {
            generate(false);
        }
    }

    private static void generate(boolean strongBox) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
        g.initialize(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(new ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setIsStrongBoxBacked(strongBox)
                .build());
        g.generateKeyPair();
    }

    static String sign(String message) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign((PrivateKey) ks.getKey(ALIAS, null));
        s.update(message.getBytes("UTF-8"));
        return Base64.encodeToString(s.sign(), Base64.NO_WRAP);
    }
}
