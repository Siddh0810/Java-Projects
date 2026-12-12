package com.familywealth.importer.controller;

import com.familywealth.common.response.PageResponse;
import com.familywealth.importer.dto.ImportDtos.*;
import com.familywealth.importer.entity.ImportRecord;
import com.familywealth.importer.parse.ImportField;
import com.familywealth.importer.parse.ImportPreset;
import com.familywealth.importer.service.ImportCommitService;
import com.familywealth.importer.service.ImportInstrumentService;
import com.familywealth.importer.service.ImportMappingService;
import com.familywealth.importer.service.ImportQueryService;
import com.familywealth.importer.service.ImportStagingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/v1/imports")
@Tag(name = "Imports", description = "Upload, preview, confirm and undo statement imports; holdings reconciliation")
public class ImportController {
    private final ImportStagingService staging;
    private final ImportCommitService commit;
    private final ImportQueryService query;
    private final ImportMappingService mappings;
    private final ImportInstrumentService missingInstruments;

    public ImportController(ImportStagingService staging, ImportCommitService commit, ImportQueryService query, ImportMappingService mappings,
                            ImportInstrumentService missingInstruments) {
        this.missingInstruments = missingInstruments;
        this.staging = staging;
        this.commit = commit;
        this.query = query;
        this.mappings = mappings;
    }

    @Operation(summary = "Upload a CSV/Excel file. It is parsed and validated; nothing is posted until confirmed.")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public JobView upload(@RequestPart("file") MultipartFile file, @Valid @RequestPart("settings") UploadRequest settings) {
        return query.get(staging.upload(file, settings).getId());
    }

    @GetMapping
    public PageResponse<JobView> list(@RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size) {
        return query.list(page, size);
    }

    @GetMapping("/{id}")
    public JobView get(@PathVariable Long id) {
        return query.get(id);
    }

    @GetMapping("/{id}/records")
    public PageResponse<RecordView> records(@PathVariable Long id, @RequestParam(required = false) Set<ImportRecord.Status> status,
                                            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "50") int size) {
        return query.records(id, status, page, size);
    }

    @Operation(summary = "Change column mapping / defaults / date format and validate again")
    @PutMapping("/{id}/settings")
    public JobView reconfigure(@PathVariable Long id, @Valid @RequestBody ReconfigureRequest req) {
        staging.reconfigure(id, req);
        return query.get(id);
    }

    @Operation(summary = "Validate again with the current settings (e.g. after adding instruments or mappings)")
    @PostMapping("/{id}/revalidate")
    public JobView revalidate(@PathVariable Long id) {
        staging.revalidate(id);
        return query.get(id);
    }

    @Operation(summary = "Import or skip rows (resolves possible duplicates)")
    @PostMapping("/{id}/decisions")
    public JobView decide(@PathVariable Long id, @Valid @RequestBody BulkDecisionRequest req) {
        staging.decide(id, req.recordIds(), req.decision());
        return query.get(id);
    }

    @Operation(summary = "Post every importable row to the ledger, all or nothing")
    @PostMapping("/{id}/commit")
    public JobView commit(@PathVariable Long id) {
        commit.commit(id);
        return query.get(id);
    }

    @PostMapping("/{id}/cancel")
    public JobView cancel(@PathVariable Long id) {
        staging.cancel(id);
        return query.get(id);
    }

    @Operation(summary = "Undo a completed import by reversing its transactions (never deleted)")
    @PostMapping("/{id}/reverse")
    public JobView reverse(@PathVariable Long id, @Valid @RequestBody ReverseImportRequest req) {
        commit.reverse(id, req.reason());
        return query.get(id);
    }

    @GetMapping("/{id}/reconciliation")
    public List<ReconciliationView> reconciliation(@PathVariable Long id) {
        return query.reconciliation(id);
    }

    @PostMapping("/{id}/reconciliation/{resultId}/acknowledge")
    public ResponseEntity<Void> acknowledge(@PathVariable Long id, @PathVariable Long resultId, @Valid @RequestBody AcknowledgeRequest req) {
        mappings.acknowledge(id, resultId, req.note());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Remember what a value in the file means (instrument, member, account or transaction type)")
    @PostMapping("/{id}/mappings")
    public ValueMappingView mapValue(@PathVariable Long id, @Valid @RequestBody ValueMappingRequest req) {
        return mappings.save(id, req);
    }

    @Operation(summary = "Investments in this import that are not in the instrument list, with NSE listings proposed by ISIN")
    @GetMapping("/{id}/missing-instruments")
    public ImportInstrumentService.MissingView missingInstruments(@PathVariable Long id) {
        return missingInstruments.missing(id);
    }

    @Operation(summary = "Create the confirmed instruments, then validate the import again")
    @PostMapping("/{id}/missing-instruments")
    public ImportInstrumentService.CreateResult createInstruments(@PathVariable Long id, @Valid @RequestBody ImportInstrumentService.CreateRequest req) {
        return missingInstruments.create(id, req);
    }

    @GetMapping("/mappings")
    public List<ValueMappingView> mappings() {
        return mappings.list();
    }

    @DeleteMapping("/mappings/{mappingId}")
    public ResponseEntity<Void> deleteMapping(@PathVariable Long mappingId) {
        mappings.delete(mappingId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Download the CSV template (headers only)")
    @GetMapping(value = "/templates/{kind}", produces = "text/csv")
    public ResponseEntity<byte[]> template(@PathVariable String kind) {
        List<ImportField> fields = "holdings".equalsIgnoreCase(kind) ? ImportField.HOLDINGS_TEMPLATE : ImportField.TRANSACTION_TEMPLATE;
        String csv = fields.stream().map(ImportField::templateHeader).collect(Collectors.joining(",")) + "\r\n";
        String name = "holdings".equalsIgnoreCase(kind) ? "holdings-template.csv" : "transactions-template.csv";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(csv.getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/presets")
    public List<PresetView> presets() {
        return List.of(ImportPreset.values()).stream()
                .map(p -> new PresetView(p, p.kind(), p.fields().stream().map(f -> new FieldInfo(f, f.templateHeader(), p.requiredColumns().contains(f))).toList()))
                .toList();
    }

    public record PresetView(ImportPreset preset, ImportPreset.Kind kind, List<FieldInfo> fields) {}
}
