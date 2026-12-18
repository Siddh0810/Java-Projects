package com.familywealth.importer.service;

import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.document.DocumentCrypto;
import com.familywealth.importer.entity.ImportFile;
import com.familywealth.storage.FileStorage;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Keeps uploaded import files. When DOCUMENT_ENCRYPTION_KEY is set they are stored encrypted (AES-GCM, bound to their import
 * job), so statements with PANs, client ids and holdings are not readable on disk. Files stored before this, or on a server
 * without the key, are plain and still read.
 */
@Component
public class ImportFileVault {
    /** Marks an encrypted file; plain uploads (CSV, Excel, PDF) never start with it. */
    static final byte[] MAGIC = "FWIMPENC1:".getBytes(StandardCharsets.US_ASCII);

    private final FileStorage storage;
    private final DocumentCrypto crypto;

    public ImportFileVault(FileStorage storage, DocumentCrypto crypto) {
        this.storage = storage;
        this.crypto = crypto;
    }

    public boolean encrypts() { return crypto.isConfigured(); }

    /** For statements that must not be kept readable (a CAS carries the PAN): refuse rather than store them in the clear. */
    public void requireEncryption(String what) {
        if (!crypto.isConfigured()) {
            throw new BusinessRuleException("IMPORT_NOT_CONFIGURED", what + " can only be imported when DOCUMENT_ENCRYPTION_KEY is set on the server, "
                    + "because the file contains personal details (such as the PAN) and is kept encrypted.");
        }
    }

    public String store(Long jobId, byte[] plain) {
        if (!crypto.isConfigured()) return storage.store("imports", plain);
        byte[] sealed = crypto.encrypt(plain, aad(jobId));
        byte[] out = Arrays.copyOf(MAGIC, MAGIC.length + sealed.length);
        System.arraycopy(sealed, 0, out, MAGIC.length, sealed.length);
        return storage.store("imports", out);
    }

    public byte[] read(ImportFile f) {
        byte[] stored = storage.read(f.getStorageKey());
        if (stored.length < MAGIC.length || !Arrays.equals(Arrays.copyOf(stored, MAGIC.length), MAGIC)) return stored;   // plain (older) file
        return crypto.decrypt(Arrays.copyOfRange(stored, MAGIC.length, stored.length), aad(f.getImportJobId()));
    }

    private static String aad(Long jobId) { return "import:" + jobId; }
}
