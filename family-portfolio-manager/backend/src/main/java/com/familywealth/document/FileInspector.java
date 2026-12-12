package com.familywealth.document;

import com.familywealth.common.exception.BusinessRuleException;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Checks an upload before it is stored: allowed extension, a size limit, and that the content really is
 * what the extension claims (by its signature, not the browser's MIME type, which the client controls).
 */
public final class FileInspector {
    private FileInspector() {}

    public enum FileType {
        PDF("application/pdf"), XLSX("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        XLS("application/vnd.ms-excel"), CSV("text/csv");
        public final String contentType;
        FileType(String contentType) { this.contentType = contentType; }
    }

    private static final byte[] PDF_MAGIC = "%PDF-".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ZIP_MAGIC = {0x50, 0x4B, 0x03, 0x04};
    private static final byte[] OLE_MAGIC = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
    private static final int MAX_ZIP_ENTRIES_SCANNED = 200;

    public static FileType inspect(String filename, byte[] content, long maxBytes) {
        if (content == null || content.length == 0) throw reject("The file is empty.");
        if (content.length > maxBytes) throw reject("The file is " + mb(content.length) + "; the limit is " + mb(maxBytes) + ".");
        String name = filename == null ? "" : filename.strip();
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        FileType type = switch (ext) {
            case "pdf" -> FileType.PDF;
            case "xlsx" -> FileType.XLSX;
            case "xls" -> FileType.XLS;
            case "csv" -> FileType.CSV;
            default -> throw reject("Only PDF, Excel (.xlsx, .xls) and CSV files can be uploaded.");
        };
        boolean ok = switch (type) {
            case PDF -> startsWith(content, PDF_MAGIC);
            case XLSX -> startsWith(content, ZIP_MAGIC) && isOfficeSpreadsheet(content);
            case XLS -> startsWith(content, OLE_MAGIC);
            case CSV -> isText(content);
        };
        if (!ok) throw reject("The file is named ." + ext + " but its content is not a " + type.name() + " file. It may be damaged or renamed.");
        return type;
    }

    /** A cleaned display name: no path parts or control characters, at most 255 characters. */
    public static String safeName(String filename) {
        String n = filename == null ? "document" : filename.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}\"<>|?*:]", "_").strip();
        if (n.isEmpty() || n.equals(".") || n.equals("..")) n = "document";
        return n.length() > 255 ? n.substring(n.length() - 255) : n;
    }

    private static boolean startsWith(byte[] b, byte[] magic) {
        if (b.length < magic.length) return false;
        for (int i = 0; i < magic.length; i++) if (b[i] != magic[i]) return false;
        return true;
    }

    /** An .xlsx is a zip whose entries include a workbook; only entry names are read, nothing is extracted. */
    private static boolean isOfficeSpreadsheet(byte[] content) {
        boolean types = false, workbook = false;
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry e;
            int n = 0;
            while ((e = z.getNextEntry()) != null && n++ < MAX_ZIP_ENTRIES_SCANNED) {
                if (e.getName().equals("[Content_Types].xml")) types = true;
                if (e.getName().startsWith("xl/workbook")) workbook = true;
                if (types && workbook) return true;
            }
        } catch (IOException | IllegalArgumentException e) {
            return false;
        }
        return false;
    }

    /** UTF-8 (with or without BOM) or plain single-byte text, with no NUL bytes. */
    private static boolean isText(byte[] content) {
        for (byte b : content) if (b == 0) return false;
        if (startsWith(content, PDF_MAGIC) || startsWith(content, ZIP_MAGIC) || startsWith(content, OLE_MAGIC)) return false;
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content));
            return true;
        } catch (CharacterCodingException e) {
            // e.g. Windows-1252 exports: accept when nearly all bytes are printable
            int control = 0;
            for (byte b : content) if ((b & 0xFF) < 0x20 && b != '\n' && b != '\r' && b != '\t') control++;
            return control * 100L <= content.length;
        }
    }

    private static String mb(long bytes) {
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static BusinessRuleException reject(String msg) {
        return new BusinessRuleException("DOCUMENT_REJECTED", msg);
    }
}
