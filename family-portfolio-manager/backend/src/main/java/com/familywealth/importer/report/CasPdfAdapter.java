package com.familywealth.importer.report;

import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.importer.parse.ImportParseException;
import com.familywealth.importer.parse.ImportPreset;
import com.familywealth.importer.parse.TableExtractor;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.familywealth.importer.parse.ImportField.*;

/**
 * CAMS / KFintech Consolidated Account Statement (PDF). The registrars protect it with a password (usually the PAN in
 * capitals); the upload unlocks it once with the password the user types, which is never stored or logged, and keeps
 * the unlocked statement like any other import file.
 */
@Component
public class CasPdfAdapter implements ReportAdapter {
    static final int MAX_PAGES = 400;
    /** Unpacked page contents allowed in total. A real 50-page CAS is about 2 MB; a "decompression bomb" is hundreds. */
    static final long MAX_CONTENT_BYTES = 40L * 1024 * 1024;
    /** Text allowed out of one statement (characters). */
    static final int MAX_TEXT_CHARS = 8_000_000;

    /**
     * Refuses PDFs whose pages unpack into far more than any statement could, without unpacking more than the limit: a tiny
     * file that expands to gigabytes would otherwise keep the server busy for minutes and fill its memory.
     */
    static void guardSize(PDDocument doc) throws IOException {
        long total = 0;
        byte[] buf = new byte[64 * 1024];
        for (var page : doc.getPages()) {
            try (var in = page.getContents()) {
                if (in == null) continue;
                int n;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > MAX_CONTENT_BYTES) {
                        throw new BusinessRuleException("PDF_TOO_COMPLEX", "This PDF is far larger inside than any statement, so it was not read. Download the CAS again from CAMS or KFintech.");
                    }
                }
            }
        }
    }

    /** Stops text extraction once it passes the limit. */
    private static final class CappedWriter extends java.io.StringWriter {
        @Override public void write(String str, int off, int len) {
            if (getBuffer().length() + len > MAX_TEXT_CHARS) throw new BusinessRuleException("PDF_TOO_COMPLEX", "This PDF holds far more text than any statement, so it was not read.");
            super.write(str, off, len);
        }
        @Override public void write(char[] cbuf, int off, int len) { write(new String(cbuf, off, len), 0, len); }
    }

    @Override
    public ImportPreset preset() { return ImportPreset.CAS_PDF; }

    /** Opens a (possibly password-protected) PDF and returns it without protection. The password is used only here. */
    public static byte[] unlock(byte[] pdf, String password) {
        try (PDDocument doc = Loader.loadPDF(pdf, password == null ? "" : password)) {
            if (doc.getNumberOfPages() > MAX_PAGES) {
                throw new BusinessRuleException("PDF_TOO_LONG", "This PDF has " + doc.getNumberOfPages() + " pages; statements up to " + MAX_PAGES + " pages are accepted.");
            }
            guardSize(doc);
            if (!doc.isEncrypted()) return pdf;
            doc.setAllSecurityToBeRemoved(true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        } catch (InvalidPasswordException e) {
            throw new BusinessRuleException("PDF_PASSWORD", password == null || password.isBlank()
                    ? "This statement is password-protected. Enter its password (for a CAS it is usually your PAN in capital letters)."
                    : "That password did not open the statement. For a CAS it is usually your PAN in capital letters.");
        } catch (IOException e) {
            throw new BusinessRuleException("PDF_UNREADABLE", "This PDF could not be read. Download the statement again.");
        }
    }

    @Override
    public Result read(byte[] pdf, int maxRows) {
        String text;
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            if (doc.getNumberOfPages() > MAX_PAGES) throw new ImportParseException("PDF_TOO_LONG", "This PDF has more than " + MAX_PAGES + " pages.");
            guardSize(doc);
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            CappedWriter out = new CappedWriter();
            stripper.writeText(doc, out);
            text = out.toString();
        } catch (BusinessRuleException e) {
            throw new ImportParseException(e.getCode(), e.getMessage());
        } catch (IOException e) {
            throw new ImportParseException("PDF_UNREADABLE", "This PDF could not be read. Download the statement again.");
        }
        CasParser.Result cas = CasParser.parse(text);
        List<TableExtractor.DataRow> rows = new ArrayList<>();
        for (CasParser.Txn t : cas.transactions()) {
            String units = t.units() == null ? null : t.units().setScale(3, RoundingMode.HALF_EVEN).toPlainString();
            Map<String, String> row = ReportAdapter.row(TYPE, t.kind().name(), TRADE_DATE, t.date(), ISIN, t.isin(), INSTRUMENT_NAME, t.scheme(),
                    QUANTITY, units, PRICE, t.nav() == null ? null : t.nav().toPlainString(),
                    GROSS_AMOUNT, t.amount().setScale(2, RoundingMode.HALF_EVEN).toPlainString(),
                    EXTERNAL_REFERENCE, "CAS:" + t.folio() + ":" + t.isin() + ":" + t.date() + ":" + t.kind() + ":" + (units == null ? t.amount().toPlainString() : units),
                    NOTES, "Folio " + t.folio() + ": " + t.description());
            row.put(ReportAdapter.SOURCE, "CAS folio " + t.folio() + ", " + t.date());
            rows.add(new TableExtractor.DataRow(rows.size() + 1, row));
        }
        List<String> notices = new ArrayList<>();
        long balanced = cas.schemes().stream().filter(CasParser.SchemeSummary::balances).count();
        notices.add("Read " + cas.transactions().size() + " transaction(s) in " + cas.schemes().size() + " scheme(s); "
                + balanced + " of them add up to the statement's closing units.");
        notices.addAll(cas.notices());
        BigDecimal stamp = cas.transactions().stream().filter(t -> t.kind() == CasParser.Kind.STAMP_DUTY).map(CasParser.Txn::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (stamp.signum() > 0) notices.add("Stamp duty of ₹" + stamp.setScale(2, RoundingMode.HALF_EVEN).toPlainString() + " is recorded as its own lines.");
        return new Result(new TableExtractor.Table(ReportAdapter.headers(), 1, rows, List.of()), notices);
    }
}
