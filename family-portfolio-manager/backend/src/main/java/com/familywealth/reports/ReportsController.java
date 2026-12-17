package com.familywealth.reports;

import com.familywealth.common.csv.CsvWriter;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.family.service.FamilyMemberService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/v1/reports")
@Tag(name = "Reports", description = "Capital gains by financial year and the dividend/IDCW register")
public class ReportsController {
    private final ReportsService reports;
    private final AccessControlService access;
    private final FamilyMemberService members;

    public ReportsController(ReportsService reports, AccessControlService access, FamilyMemberService members) {
        this.reports = reports;
        this.access = access;
        this.members = members;
    }

    @Operation(summary = "Capital gains for a financial year (e.g. fy=FY 2025-26), classified short/long term")
    @GetMapping("/capital-gains")
    public ReportsService.CapitalGains capitalGains(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId,
                                                    @RequestParam(required = false) String fy) {
        return reports.capitalGains(scope(memberIds, groupId), validFy(fy));
    }

    @GetMapping(value = "/capital-gains.csv", produces = "text/csv")
    public ResponseEntity<byte[]> capitalGainsCsv(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId,
                                                  @RequestParam(required = false) String fy) {
        ReportsService.CapitalGains g = reports.capitalGains(scope(memberIds, groupId), validFy(fy));
        CsvWriter w = new CsvWriter().row("Financial year", "Member", "Investment", "Category", "Term", "Bought on", "Sold on", "Days held",
                "Quantity", "Cost", "Proceeds", "Gain", "Rule", "Check");
        for (var r : g.rows()) {
            w.row(r.financialYear(), r.memberName(), r.instrumentName(), r.category(), r.term(), r.acquiredOn(), r.soldOn(), r.holdingDays(),
                    r.quantity(), r.cost(), r.proceeds(), r.gain(), r.rule(), r.flag());
        }
        w.row().row("Totals");
        for (var t : g.totals()) w.row("", "", "", t.category(), t.term(), "", "", "", t.sales() + " sale(s)", t.cost(), t.proceeds(), t.gain());
        w.row();
        g.notes().forEach(n -> w.row("Note: " + n));
        return w.download("capital-gains-" + g.financialYear().replace(' ', '-') + ".csv");
    }

    @Operation(summary = "Dividend and IDCW income for a financial year, with TDS and yields")
    @GetMapping("/dividends")
    public ReportsService.Dividends dividends(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId,
                                              @RequestParam(required = false) String fy) {
        return reports.dividends(scope(memberIds, groupId), validFy(fy));
    }

    @GetMapping(value = "/dividends.csv", produces = "text/csv")
    public ResponseEntity<byte[]> dividendsCsv(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId,
                                               @RequestParam(required = false) String fy) {
        ReportsService.Dividends d = reports.dividends(scope(memberIds, groupId), validFy(fy));
        CsvWriter w = new CsvWriter().row("Date", "Financial year", "Member", "Account", "Investment", "Type", "Gross", "TDS", "Net", "Reinvested");
        for (var r : d.rows()) w.row(r.date(), r.financialYear(), r.memberName(), r.accountName(), r.instrumentName(), r.type(), r.gross(), r.tds(), r.net(), r.reinvested());
        w.row().row("Total", "", "", "", "", "", d.gross(), d.tds(), d.net());
        return w.download("dividends-" + d.financialYear().replace(' ', '-') + ".csv");
    }

    private Set<Long> scope(List<Long> memberIds, Long groupId) {
        return access.resolveScope(groupId != null ? members.groupMemberIds(groupId) : memberIds);
    }

    private static String validFy(String fy) {
        if (fy == null || fy.isBlank()) return null;
        fy = fy.replace('+', ' ').strip();                  // a '+' for the space when a client form-encodes it
        if (fy.matches("\\d{4}-\\d{2}")) fy = "FY " + fy;
        if (!fy.matches("FY \\d{4}-\\d{2}")) throw new com.familywealth.common.exception.BusinessRuleException("INVALID_YEAR", "Financial year must look like FY 2025-26");
        // The second year must follow the first (FY 2024-25), so "FY 2024-26" is not silently shown as an empty year.
        int start = Integer.parseInt(fy.substring(3, 7)), end = Integer.parseInt(fy.substring(8, 10));
        if ((start + 1) % 100 != end) {
            throw new com.familywealth.common.exception.BusinessRuleException("INVALID_YEAR",
                    "A financial year runs April to March, e.g. FY " + start + "-" + String.format("%02d", (start + 1) % 100));
        }
        return fy;
    }
}
