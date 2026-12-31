package au.com.tablescribe.app;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Authenticated encryption (AES-256-GCM) for voice embeddings, which are biometric data.
 *
 * {@link #seal} gives the initialisation vector followed by the ciphertext and its tag. The label
 * says what the data is and must be given again to {@link #open}, so sealed data cannot be moved
 * to another session or window unnoticed. Changed data, another label or another key makes
 * {@link #open} throw GeneralSecurityException.
 */
final class VoiceCipher {
    private static final String STORE = "AndroidKeyStore", ALIAS = "voice-embeddings";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int IV_BYTES = 12, TAG_BITS = 128;

    private final SecretKey key;

    VoiceCipher(SecretKey key) {
        this.key = key;
    }

    /** Uses this installation's key, which Android Keystore creates and never reveals. */
    static synchronized VoiceCipher ofDevice() throws GeneralSecurityException {
        try {
            KeyStore store = KeyStore.getInstance(STORE);
            store.load(null);
            var existing = (SecretKey) store.getKey(ALIAS, null);
            if (existing != null) return new VoiceCipher(existing);
        } catch (java.io.IOException e) {
            throw new GeneralSecurityException("Android Keystore is unavailable", e);
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE);
        // No user authentication: transcription continues while the phone is locked.
        generator.init(new KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build());
        return new VoiceCipher(generator.generateKey());
    }

    byte[] seal(byte[] plain, String label) throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        // The provider picks a fresh random vector; Android Keystore rejects one chosen by the app.
        cipher.init(Cipher.ENCRYPT_MODE, key);
        cipher.updateAAD(label.getBytes(StandardCharsets.UTF_8));
        byte[] sealed = cipher.doFinal(plain), iv = cipher.getIV();
        if (iv.length != IV_BYTES) throw new GeneralSecurityException("Unexpected initialisation vector");
        byte[] out = Arrays.copyOf(iv, IV_BYTES + sealed.length);
        System.arraycopy(sealed, 0, out, IV_BYTES, sealed.length);
        return out;
    }

    byte[] open(byte[] sealed, String label) throws GeneralSecurityException {
        if (sealed.length < IV_BYTES) throw new GeneralSecurityException("Voice data is incomplete");
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES));
        cipher.updateAAD(label.getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal(sealed, IV_BYTES, sealed.length - IV_BYTES);
    }
}
