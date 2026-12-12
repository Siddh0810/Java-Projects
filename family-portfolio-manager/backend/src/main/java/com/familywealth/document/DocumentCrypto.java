package com.familywealth.document;

import com.familywealth.common.exception.BusinessRuleException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * AES-256-GCM encryption of stored documents. Each file gets a random 96-bit IV, stored in front of the
 * ciphertext; the storage key is bound in as associated data, so a file cannot be swapped for another.
 * Without a configured key nothing is stored: uploads are refused with a message naming the setting.
 */
@Component
public class DocumentCrypto {
    /** Bumped if the key is ever rotated; stored with each document. */
    public static final int KEY_VERSION = 1;
    private static final int IV_BYTES = 12, TAG_BITS = 128;
    private static final String MISSING = "Document storage is not set up: DOCUMENT_ENCRYPTION_KEY is missing. An administrator must set it "
            + "(base64 of 32 random bytes, e.g. openssl rand -base64 32) before documents can be uploaded or opened.";

    private final SecretKeySpec key;
    private final String problem;
    private final SecureRandom random = new SecureRandom();

    public DocumentCrypto(@Value("${app.documents.encryption-key:}") String base64Key) {
        SecretKeySpec k = null;
        String p = null;
        if (base64Key == null || base64Key.isBlank()) {
            p = MISSING;
        } else {
            try {
                byte[] raw = Base64.getDecoder().decode(base64Key.strip());
                if (raw.length != 32) p = "DOCUMENT_ENCRYPTION_KEY must be 32 bytes (base64 of 32 random bytes); it is " + raw.length + " bytes.";
                else k = new SecretKeySpec(raw, "AES");
                Arrays.fill(raw, (byte) 0);
            } catch (IllegalArgumentException e) {
                p = "DOCUMENT_ENCRYPTION_KEY is not valid base64.";
            }
        }
        this.key = k;
        this.problem = p;
    }

    public boolean isConfigured() { return key != null; }

    /** Why documents are unavailable, or null when they are. */
    public String problem() { return problem; }

    public byte[] encrypt(byte[] plain, String storageKey) {
        require();
        try {
            byte[] iv = new byte[IV_BYTES];
            random.nextBytes(iv);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            c.updateAAD(storageKey.getBytes(StandardCharsets.UTF_8));
            byte[] ct = c.doFinal(plain);
            byte[] out = new byte[IV_BYTES + ct.length];
            System.arraycopy(iv, 0, out, 0, IV_BYTES);
            System.arraycopy(ct, 0, out, IV_BYTES, ct.length);
            return out;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    /** Fails loudly if the file was altered, swapped or encrypted with another key. */
    public byte[] decrypt(byte[] stored, String storageKey) {
        require();
        if (stored.length <= IV_BYTES) throw new IllegalStateException("Stored document " + storageKey + " is damaged");
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, stored, 0, IV_BYTES));
            c.updateAAD(storageKey.getBytes(StandardCharsets.UTF_8));
            return c.doFinal(stored, IV_BYTES, stored.length - IV_BYTES);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Stored document " + storageKey + " could not be decrypted (damaged, or a different DOCUMENT_ENCRYPTION_KEY)", e);
        }
    }

    private void require() {
        if (key == null) throw new BusinessRuleException("DOCUMENTS_NOT_CONFIGURED", problem);
    }
}
