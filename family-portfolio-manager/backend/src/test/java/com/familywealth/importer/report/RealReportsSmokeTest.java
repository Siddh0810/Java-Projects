package com.familywealth.importer.report;

import com.familywealth.importer.parse.TableExtractor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.nio.file.*;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the adapters over real broker reports on the developer's machine. Opt-in only: set
 * FW_REAL_REPORTS_DIR to a folder with Nuvama "*_PnL_Report_*.xlsx" / Groww "Stocks_PnL_Report_*.xlsx"
 * files. Prints counts and row types only; real files are never part of the repository.
 */
@EnabledIfEnvironmentVariable(named = "FW_REAL_REPORTS_DIR", matches = ".+")
class RealReportsSmokeTest {

    @Test
    void adaptersReadRealReports() throws IOException {
        Path dir = Path.of(System.getenv("FW_REAL_REPORTS_DIR"));
        try (Stream<Path> files = Files.list(dir)) {
            for (Path f : files.filter(p -> p.toString().endsWith(".xlsx")).toList()) {
                String name = f.getFileName().toString();
                ReportAdapter adapter = name.startsWith("Stocks_PnL_Report") ? new GrowwPnlAdapter()
                        : name.contains("_PnL_Report_") ? new NuvamaPnlAdapter() : null;
                if (adapter == null) continue;
                ReportAdapter.Result r = adapter.read(Files.readAllBytes(f), 20_000);
                Map<String, Integer> types = new TreeMap<>();
                for (TableExtractor.DataRow row : r.table().rows()) types.merge(row.values().get("type"), 1, Integer::sum);
                System.out.println("== " + adapter.preset() + ": " + r.table().rows().size() + " rows " + types);
                r.notices().forEach(n -> System.out.println("   notice: " + n));
                assertThat(r.table().rows()).isNotEmpty();
            }
        }
    }
}
