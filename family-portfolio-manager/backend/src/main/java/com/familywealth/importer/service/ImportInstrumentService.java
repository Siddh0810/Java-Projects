package com.familywealth.importer.service;

import com.familywealth.common.exception.ApiException;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.importer.entity.ImportError;
import com.familywealth.importer.entity.ImportJob;
import com.familywealth.importer.entity.ImportRecord;
import com.familywealth.importer.parse.ImportField;
import com.familywealth.importer.repository.ImportErrorRepository;
import com.familywealth.importer.repository.ImportRecordRepository;
import com.familywealth.instrument.InstrumentDtos.InstrumentRequest;
import com.familywealth.instrument.InstrumentRepository;
import com.familywealth.instrument.InstrumentService;
import com.familywealth.marketdata.master.NseListParser.Listing;
import com.familywealth.marketdata.master.SecurityMasterService;
import com.familywealth.marketdata.provider.ProviderException;
import com.familywealth.transaction.domain.AssetType;
import com.fasterxml.jackson.core.type.TypeReference;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Finds the investments an import refers to that are not yet in the instrument list, proposes them
 * from NSE's public listings (by ISIN), and creates the ones the user confirms. Nothing is created
 * without that confirmation, and proposals that NSE does not list are left for the user to fill in.
 */
@Service
public class ImportInstrumentService {
    private static final Set<String> UNKNOWN = Set.of("UNKNOWN_INSTRUMENT");

    private final ImportStagingService staging;
    private final ImportRecordRepository records;
    private final ImportErrorRepository errors;
    private final InstrumentRepository instruments;
    private final InstrumentService instrumentService;
    private final SecurityMasterService master;

    public ImportInstrumentService(ImportStagingService staging, ImportRecordRepository records, ImportErrorRepository errors,
                                   InstrumentRepository instruments, InstrumentService instrumentService, SecurityMasterService master) {
        this.staging = staging;
        this.records = records;
        this.errors = errors;
        this.instruments = instruments;
        this.instrumentService = instrumentService;
        this.master = master;
    }

    /** One investment missing from the instrument list, with NSE's matching listing when found. */
    public record MissingInstrument(String isin, String nameInFile, String symbolInFile, int rows,
                                    String proposedSymbol, String proposedExchange, String proposedName, AssetType proposedType,
                                    boolean listedOnNse) {}

    public record MissingView(List<MissingInstrument> instruments, String lookupProblem) {}

    public record CreateItem(
            @NotBlank @Pattern(regexp = "^[A-Z]{2}[A-Z0-9]{9}[0-9]$", message = "Invalid ISIN") String isin,
            @NotBlank @Size(max = 40) String symbol,
            @NotBlank @Pattern(regexp = "^(NSE|BSE)$", message = "NSE or BSE") String exchange,
            @NotBlank @Size(max = 250) String name,
            @NotNull AssetType assetType) {}

    public record CreateRequest(@NotEmpty @Size(max = 500) List<@Valid CreateItem> instruments) {}

    public record CreateResult(int created, List<String> problems) {}

    @Transactional(readOnly = true)
    public MissingView missing(Long jobId) {
        ImportJob job = staging.loadVisible(jobId);
        Map<ImportField, String> mapping = staging.columnMapping(job);
        if (mapping == null) return new MissingView(List.of(), null);
        List<ImportRecord> invalid = records.findByImportJobIdOrderByRowNumberAsc(jobId).stream()
                .filter(r -> r.getStatus() == ImportRecord.Status.INVALID).toList();
        Set<Long> unknownIds = new HashSet<>();
        for (ImportError e : errors.findByImportRecordIdIn(invalid.stream().map(ImportRecord::getId).toList())) {
            if (UNKNOWN.contains(e.getCode())) unknownIds.add(e.getImportRecordId());
        }
        Map<String, String[]> byIsin = new LinkedHashMap<>();   // isin -> [name, symbol]
        Map<String, Integer> counts = new HashMap<>();
        for (ImportRecord r : invalid) {
            if (!unknownIds.contains(r.getId())) continue;
            Map<String, String> raw = staging.read(r.getRawData(), new TypeReference<LinkedHashMap<String, String>>() {});
            String isin = value(raw, mapping.get(ImportField.ISIN));
            if (isin == null) continue;
            isin = isin.toUpperCase(Locale.ROOT);
            byIsin.putIfAbsent(isin, new String[]{value(raw, mapping.get(ImportField.INSTRUMENT_NAME)), value(raw, mapping.get(ImportField.SYMBOL))});
            counts.merge(isin, 1, Integer::sum);
        }
        if (byIsin.isEmpty()) return new MissingView(List.of(), null);

        Map<String, Listing> nse = Map.of();
        String problem = null;
        try {
            nse = master.byIsin();
        } catch (ProviderException e) {
            problem = "NSE's listing files could not be downloaded (" + e.getMessage() + "). Enter the symbols yourself.";
        }
        List<MissingInstrument> out = new ArrayList<>();
        for (var e : byIsin.entrySet()) {
            Listing l = nse.get(e.getKey());
            String fileName = e.getValue()[0];
            boolean fund = e.getKey().startsWith("INF");
            AssetType type = l != null ? l.assetType() : fund ? AssetType.ETF : AssetType.STOCK;
            String name = l == null ? fileName : type == AssetType.ETF && fileName != null ? fileName : l.name();
            out.add(new MissingInstrument(e.getKey(), fileName, e.getValue()[1], counts.get(e.getKey()),
                    l != null ? l.symbol() : e.getValue()[1], l != null ? "NSE" : null, name, type, l != null));
        }
        return new MissingView(out, problem);
    }

    /** Creates the confirmed instruments (each audited), then validates the import again. */
    public CreateResult create(Long jobId, CreateRequest req) {
        staging.loadEditable(jobId);
        int created = 0;
        List<String> problems = new ArrayList<>();
        for (CreateItem item : req.instruments()) {
            if (item.assetType() != AssetType.STOCK && item.assetType() != AssetType.ETF) {
                problems.add(item.isin() + ": only stocks and ETFs can be added here");
                continue;
            }
            if (!instruments.findByIsin(item.isin()).isEmpty()) continue;   // added meanwhile
            try {
                instrumentService.create(new InstrumentRequest(item.assetType(), item.name().strip(), item.symbol().strip().toUpperCase(Locale.ROOT),
                        item.exchange(), item.isin(), null, null, null, null, null, null, null, "INR", null));
                created++;
            } catch (ApiException e) {
                problems.add(item.symbol() + " (" + item.isin() + "): " + e.getMessage());
            }
        }
        if (created > 0) {
            try {
                staging.revalidate(jobId);
            } catch (BusinessRuleException e) {
                problems.add("Instruments were added, but the import could not be re-checked: " + e.getMessage());
            }
        }
        return new CreateResult(created, problems);
    }

    private static String value(Map<String, String> raw, String header) {
        if (header == null) return null;
        String v = raw.get(header);
        return v == null || v.isBlank() ? null : v.strip();
    }
}
