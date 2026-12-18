package com.familywealth.importer;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/**
 * A made-up CAS in the layout of the CAMS / KFintech "detailed" statement. Every name, folio and number is invented.
 * Fund A: SIPs, a partial redemption and stamp duty (balance 150.000). Fund B: units carried in from earlier, a reversal
 * that must be left out, a switch out and a full redemption (balance 0). Fund C: switch in, IDCW reinvested and paid.
 */
public final class CasSamples {
    private CasSamples() {}

    public static final String PASSWORD = "ABCDE1234F";

    public static final String TEXT = String.join("\n",
            "Consolidated Account Statement",
            "01-Apr-2025 To 30-Nov-2026",
            "Folio No: 1234567 / 89   KYC: OK   PAN: OK",
            "QA Investor",
            "B205RG-QA Flexi Cap Fund - Regular Growth - ISIN: INF000QA0011 (Advisor: ARN-000000) Registrar : CAMS",
            "Opening Unit Balance: 0.000",
            "05-May-2025 Purchase - Systematic Investment 5,000.00 100.000 50.0000 100.000",
            "05-May-2025 *** Stamp Duty *** 0.25",
            "05-Jun-2025 Purchase - Systematic Investment 5,000.00 100.000 50.0000 200.000",
            "05-Jun-2025 *** Stamp Duty *** 0.25",
            "10-Jan-2026 Redemption (2,750.00) (50.000) 55.0000 150.000",
            "Closing Unit Balance: 150.000 NAV on 28-Nov-2026: INR 60.0000 Total Cost Value: 7,500.00 Market Value on 28-Nov-2026: INR 9,000.00",
            "Folio No: 7654321   KYC: OK   PAN: OK",
            "QA Investor",
            "P8042-QA Liquid Fund Direct Growth - ISIN: INF000QB0029 Registrar : KFINTECH",
            "Opening Unit Balance: 10.000",
            "01-Jul-2025 Purchase 20,000.00 20.000 1,000.0000 30.000",
            "02-Jul-2025 Purchase - Reversal (20,000.00) (20.000) 1,000.0000 10.000",
            "15-Aug-2025 Switch Out - To QA Hybrid Fund (5,050.00) (5.000) 1,010.0000 5.000",
            "20-Sep-2025 Redemption (5,100.00) (5.000) 1,020.0000 0.000",
            "Closing Unit Balance: 0.000 NAV on 28-Nov-2026: INR 1,050.0000",
            "QA Hybrid Fund - Direct IDCW - ISIN: INF000QC0037 Registrar : KFINTECH",
            "Opening Unit Balance: 0.000",
            "15-Aug-2025 Switch In - From QA Liquid Fund 5,050.00 202.000 25.0000 202.000",
            "30-Sep-2025 IDCW Reinvestment 101.00 4.000 25.2500 206.000",
            "31-Dec-2025 IDCW Paid 50.00",
            "31-Mar-2026 Address Updated",
            "Closing Unit Balance: 206.000 NAV on 28-Nov-2026: INR 26.0000");

    /** The statement as a password-protected PDF, one line of text per line, like the registrars' files. */
    public static byte[] pdf(String text, String password) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            var font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            String[] lines = text.split("\n");
            int perPage = 45;
            for (int p = 0; p * perPage < lines.length; p++) {
                PDPage page = new PDPage(PDRectangle.A4);
                doc.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                    cs.beginText();
                    cs.setFont(font, 8);
                    cs.setLeading(14);
                    cs.newLineAtOffset(30, 800);
                    for (int i = p * perPage; i < Math.min(lines.length, (p + 1) * perPage); i++) {
                        cs.showText(lines[i]);
                        cs.newLine();
                    }
                    cs.endText();
                }
            }
            if (password != null) {
                StandardProtectionPolicy policy = new StandardProtectionPolicy("owner-" + password, password, new AccessPermission());
                policy.setEncryptionKeyLength(128);
                doc.protect(policy);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }

    /** A "decompression bomb": a small file whose one page unpacks into {@code bytes} of content. */
    public static byte[] bomb(long bytes) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage();
            var stream = new org.apache.pdfbox.pdmodel.common.PDStream(doc);
            byte[] chunk = "0 ".repeat(500_000).getBytes(java.nio.charset.StandardCharsets.US_ASCII);
            try (var os = stream.createOutputStream(org.apache.pdfbox.cos.COSName.FLATE_DECODE)) {
                for (long w = 0; w < bytes; w += chunk.length) os.write(chunk);
            }
            page.setContents(stream);
            doc.addPage(page);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }
}
