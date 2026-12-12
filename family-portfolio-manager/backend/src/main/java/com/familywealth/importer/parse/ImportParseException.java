package com.familywealth.importer.parse;

/** The file as a whole cannot be read (wrong format, encrypted, too large, no header...). */
public class ImportParseException extends RuntimeException {
    private final String code;

    public ImportParseException(String code, String message) {
        super(message);
        this.code = code;
    }

    public String code() { return code; }
}
