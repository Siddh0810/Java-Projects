package com.familywealth.importer.parse;

import org.apache.poi.EncryptedDocumentException;
import org.apache.poi.ss.usermodel.*;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads one sheet of an .xlsx/.xls workbook into a {@link RawGrid}.
 * Date-formatted cells become ISO dates; numbers keep their exact shortest decimal form (never
 * scientific notation); formulas use the cached result. Password-protected workbooks are rejected:
 * the app never asks for or stores file passwords.
 */
public final class ExcelGridReader {
    private ExcelGridReader() {}

    public static List<String> sheetNames(byte[] bytes) {
        try (Workbook wb = open(bytes)) {
            List<String> names = new ArrayList<>();
            for (int i = 0; i < wb.getNumberOfSheets(); i++) names.add(wb.getSheetName(i));
            return names;
        } catch (ImportParseException e) {
            throw e;
        } catch (Exception e) {
            throw new ImportParseException("UNREADABLE_EXCEL", "The Excel file could not be read");
        }
    }

    public static RawGrid read(byte[] bytes, String sheetName, int maxRows) {
        try (Workbook wb = open(bytes)) {
            Sheet sheet = sheetName == null || sheetName.isBlank() ? firstVisibleSheet(wb) : wb.getSheet(sheetName);
            if (sheet == null) throw new ImportParseException("SHEET_NOT_FOUND", "Sheet '" + sheetName + "' was not found in the workbook");
            List<List<String>> rows = new ArrayList<>();
            List<Integer> lines = new ArrayList<>();
            for (Row row : sheet) {
                if (rows.size() >= maxRows + 50) {
                    throw new ImportParseException("TOO_MANY_ROWS", "The sheet has more than " + maxRows + " rows. Split it into smaller files.");
                }
                int last = Math.max(row.getLastCellNum(), 0);
                List<String> cells = new ArrayList<>(last);
                boolean any = false;
                for (int c = 0; c < last; c++) {
                    String v = cellText(row.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL));
                    if (!v.isBlank()) any = true;
                    cells.add(v);
                }
                if (!any) continue;
                rows.add(cells);
                lines.add(row.getRowNum() + 1);
            }
            return new RawGrid(rows, lines);
        } catch (ImportParseException e) {
            throw e;
        } catch (Exception e) {
            throw new ImportParseException("UNREADABLE_EXCEL", "The Excel file could not be read: " + e.getClass().getSimpleName());
        }
    }

    /*
     * An .xlsx is a zip. POI's default guard still lets each part expand 100x, so a 20 MB upload could unpack to
     * about 2 GB in memory and take the server down. Real broker sheets unpack to a few MB; 50 MB per part is ample.
     */
    static {
        org.apache.poi.openxml4j.util.ZipSecureFile.setMaxEntrySize(50L * 1024 * 1024);
        org.apache.poi.openxml4j.util.ZipSecureFile.setMinInflateRatio(0.01);
    }

    private static Workbook open(byte[] bytes) {
        try {
            return WorkbookFactory.create(new ByteArrayInputStream(bytes));
        } catch (EncryptedDocumentException e) {
            throw new ImportParseException("ENCRYPTED_FILE", "The workbook is password protected. Remove the password in Excel and upload it again.");
        } catch (Exception e) {
            throw new ImportParseException("UNREADABLE_EXCEL", "The Excel file could not be read. If it is very large or unusual, save it as CSV and retry.");
        }
    }

    private static Sheet firstVisibleSheet(Workbook wb) {
        for (int i = 0; i < wb.getNumberOfSheets(); i++) {
            if (!wb.isSheetHidden(i) && !wb.isSheetVeryHidden(i)) return wb.getSheetAt(i);
        }
        throw new ImportParseException("NO_SHEETS", "The workbook has no visible sheets");
    }

    static String cellText(Cell cell) {
        if (cell == null) return "";
        CellType type = cell.getCellType() == CellType.FORMULA ? cell.getCachedFormulaResultType() : cell.getCellType();
        return switch (type) {
            case STRING -> cell.getStringCellValue().strip();
            case BOOLEAN -> String.valueOf(cell.getBooleanCellValue());
            case NUMERIC -> {
                if (DateUtil.isCellDateFormatted(cell)) {
                    LocalDateTime dt = cell.getLocalDateTimeCellValue();
                    yield dt.toLocalTime().equals(java.time.LocalTime.MIDNIGHT) ? dt.toLocalDate().toString() : dt.toString();
                }
                yield BigDecimal.valueOf(cell.getNumericCellValue()).stripTrailingZeros().toPlainString();
            }
            default -> "";
        };
    }
}
