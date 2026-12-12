package com.familywealth.document;

import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.document.FileInspector.FileType;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.*;

class DocumentSecurityTest {
    static final long MAX = 1024 * 1024;
    static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    static final String KEY = "AQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE=";

    @Test
    void acceptsRealFilesByContent() throws Exception {
        assertThat(FileInspector.inspect("statement.PDF", PDF, MAX)).isEqualTo(FileType.PDF);
        assertThat(FileInspector.inspect("trades.csv", "﻿Date,Symbol,Qty\n2026-12-01,ABC,10\n".getBytes(StandardCharsets.UTF_8), MAX)).isEqualTo(FileType.CSV);
        assertThat(FileInspector.inspect("pnl.xlsx", xlsx(), MAX)).isEqualTo(FileType.XLSX);
        assertThat(FileInspector.inspect("old.xls", xls(), MAX)).isEqualTo(FileType.XLS);
    }

    @Test
    void rejectsRenamedOrUnsupportedFiles() throws Exception {
        assertThatThrownBy(() -> FileInspector.inspect("statement.pdf", xlsx(), MAX)).isInstanceOf(BusinessRuleException.class).hasMessageContaining("not a PDF");
        assertThatThrownBy(() -> FileInspector.inspect("data.xlsx", plainZip(), MAX)).hasMessageContaining("not a XLSX");     // a zip that is not a workbook
        assertThatThrownBy(() -> FileInspector.inspect("data.csv", new byte[]{'a', 0, 'b'}, MAX)).hasMessageContaining("not a CSV");
        assertThatThrownBy(() -> FileInspector.inspect("data.csv", PDF, MAX)).hasMessageContaining("not a CSV");
        assertThatThrownBy(() -> FileInspector.inspect("setup.exe", new byte[]{'M', 'Z'}, MAX)).hasMessageContaining("Only PDF");
        assertThatThrownBy(() -> FileInspector.inspect("noext", PDF, MAX)).hasMessageContaining("Only PDF");
        assertThatThrownBy(() -> FileInspector.inspect("big.pdf", PDF, 10)).hasMessageContaining("limit");
        assertThatThrownBy(() -> FileInspector.inspect("empty.pdf", new byte[0], MAX)).hasMessageContaining("empty");
    }

    @Test
    void displayNamesCannotCarryPaths() {
        assertThat(FileInspector.safeName("..\\..\\windows\\evil.pdf")).isEqualTo("evil.pdf");
        assertThat(FileInspector.safeName("/etc/passwd")).isEqualTo("passwd");
        assertThat(FileInspector.safeName("a\"b<c>\n.pdf")).isEqualTo("a_b_c__.pdf");
        assertThat(FileInspector.safeName("..")).isEqualTo("document");
    }

    @Test
    void encryptionRoundTripsAndDetectsTampering() {
        DocumentCrypto c = new DocumentCrypto(KEY);
        byte[] enc = c.encrypt(PDF, "documents/2026/a");
        assertThat(new String(enc, StandardCharsets.ISO_8859_1)).doesNotContain("%PDF");
        assertThat(c.decrypt(enc, "documents/2026/a")).isEqualTo(PDF);
        assertThat(c.encrypt(PDF, "documents/2026/a")).isNotEqualTo(enc);                       // fresh IV each time
        assertThatThrownBy(() -> c.decrypt(enc, "documents/2026/b")).hasMessageContaining("could not be decrypted");   // file swapped
        byte[] tampered = enc.clone();
        tampered[tampered.length - 1] ^= 1;
        assertThatThrownBy(() -> c.decrypt(tampered, "documents/2026/a")).hasMessageContaining("could not be decrypted");
        DocumentCrypto other = new DocumentCrypto("AgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI=");
        assertThatThrownBy(() -> other.decrypt(enc, "documents/2026/a")).hasMessageContaining("different DOCUMENT_ENCRYPTION_KEY");
    }

    @Test
    void missingOrBadKeyIsNamed() {
        DocumentCrypto none = new DocumentCrypto("");
        assertThat(none.isConfigured()).isFalse();
        assertThat(none.problem()).contains("DOCUMENT_ENCRYPTION_KEY");
        assertThatThrownBy(() -> none.encrypt(PDF, "k")).isInstanceOf(BusinessRuleException.class).hasMessageContaining("DOCUMENT_ENCRYPTION_KEY");
        assertThat(new DocumentCrypto("c2hvcnQ=").problem()).contains("32 bytes");
        assertThat(new DocumentCrypto("not base64!").problem()).contains("not valid base64");
    }

    @Test
    void checksumIsHexSha256() {
        assertThat(DocumentService.sha256("abc".getBytes(StandardCharsets.UTF_8)))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    static byte[] xlsx() throws Exception {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.createSheet("P&L").createRow(0).createCell(0).setCellValue("Symbol");
            wb.write(out);
            return out.toByteArray();
        }
    }

    static byte[] xls() throws Exception {
        try (HSSFWorkbook wb = new HSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            wb.createSheet("P&L").createRow(0).createCell(0).setCellValue("Symbol");
            wb.write(out);
            return out.toByteArray();
        }
    }

    static byte[] plainZip() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(out)) {
            z.putNextEntry(new ZipEntry("readme.txt"));
            z.write("hello".getBytes(StandardCharsets.UTF_8));
        }
        return out.toByteArray();
    }
}
