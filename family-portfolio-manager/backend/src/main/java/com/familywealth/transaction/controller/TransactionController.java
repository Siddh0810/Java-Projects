package com.familywealth.transaction.controller;

import com.familywealth.common.response.PageResponse;
import com.familywealth.transaction.domain.AssetType;
import com.familywealth.transaction.domain.TransactionStatus;
import com.familywealth.transaction.domain.TransactionType;
import com.familywealth.transaction.dto.TransactionDtos.*;
import com.familywealth.transaction.service.PostingContext;
import com.familywealth.transaction.service.TransactionProcessingService;
import com.familywealth.transaction.service.TransactionQueryService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

@RestController
@RequestMapping("/api/v1/transactions")
@Validated
public class TransactionController {
    private final TransactionProcessingService processing;
    private final TransactionQueryService query;

    public TransactionController(TransactionProcessingService processing, TransactionQueryService query) {
        this.processing = processing;
        this.query = query;
    }

    @GetMapping
    public PageResponse<TransactionView> search(@RequestParam(required = false) List<Long> memberIds,
                                                @RequestParam(required = false) Long accountId,
                                                @RequestParam(required = false) Long instrumentId,
                                                @RequestParam(required = false) AssetType assetType,
                                                @RequestParam(required = false) List<TransactionType> types,
                                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                @RequestParam(required = false) TransactionStatus status,
                                                @RequestParam(required = false) String q,
                                                @RequestParam(defaultValue = "0") int page,
                                                @RequestParam(defaultValue = "25") int size) {
        return query.search(new TransactionQueryService.Filter(memberIds, accountId, instrumentId, assetType, types, from, to, status, q), page, size);
    }

    @GetMapping(value = "/export", produces = "text/csv")
    public ResponseEntity<byte[]> exportCsv(@RequestParam(required = false) List<Long> memberIds,
                                            @RequestParam(required = false) Long accountId,
                                            @RequestParam(required = false) AssetType assetType,
                                            @RequestParam(required = false) List<TransactionType> types,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        var rows = query.export(new TransactionQueryService.Filter(memberIds, accountId, null, assetType, types, from, to, null, null));
        StringBuilder sb = new StringBuilder("id,trade_date,member_id,account_id,instrument,symbol,asset_type,type,quantity,price,gross_amount,charges,taxes,net_amount,currency,fx_rate,source,external_reference,notes\n");
        for (var t : rows) {
            sb.append(String.join(",", s(t.id()), s(t.tradeDate()), s(t.familyMemberId()), s(t.accountId()), csv(t.instrumentName()),
                    csv(t.instrumentSymbol()), s(t.assetType()), s(t.type()), plain(t.quantity()), plain(t.price()), plain(t.grossAmount()),
                    plain(t.charges()), plain(t.taxes()), plain(t.netAmount()), s(t.currency()), plain(t.fxRate()), s(t.source()),
                    csv(t.externalReference()), csv(t.notes()))).append('\n');
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"transactions-" + LocalDate.now() + ".csv\"")
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .body(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    @GetMapping("/{id:[0-9]+}")
    public TransactionView get(@PathVariable Long id) { return query.get(id); }

    @GetMapping("/{id}/history")
    public List<TransactionView> history(@PathVariable Long id) { return query.history(id); }

    /**
     * Supply an Idempotency-Key header to make retries safe: a repeated key returns the original
     * transaction (200) instead of creating a duplicate.
     */
    @PostMapping
    public ResponseEntity<TransactionView> create(@Valid @RequestBody TransactionRequest req,
                                                  @RequestHeader(name = "Idempotency-Key", required = false) @Size(max = 100) String idempotencyKey) {
        PostingResult r = processing.post(req, PostingContext.manual(idempotencyKey));
        return ResponseEntity.status(r.idempotentReplay() ? HttpStatus.OK : HttpStatus.CREATED).body(r.transaction());
    }

    @PutMapping("/{id}")
    public TransactionView correct(@PathVariable Long id, @Valid @RequestBody CorrectionRequest req) {
        return processing.correct(id, req);
    }

    @DeleteMapping("/{id}")
    public List<TransactionView> reverse(@PathVariable Long id, @Valid @RequestBody ReversalRequest req) {
        return processing.reverse(id, req.reason());
    }

    @PostMapping("/transfers")
    @ResponseStatus(HttpStatus.CREATED)
    public List<TransactionView> transfer(@Valid @RequestBody TransferRequest req) { return processing.transfer(req); }

    @PostMapping("/corporate-actions/merger")
    @ResponseStatus(HttpStatus.CREATED)
    public List<TransactionView> merger(@Valid @RequestBody MergerRequest req) { return processing.merger(req); }

    @PostMapping("/corporate-actions/demerger")
    @ResponseStatus(HttpStatus.CREATED)
    public List<TransactionView> demerger(@Valid @RequestBody DemergerRequest req) { return processing.demerger(req); }

    private static String s(Object o) { return o == null ? "" : o.toString(); }

    private static String plain(java.math.BigDecimal b) { return b == null ? "" : b.stripTrailingZeros().toPlainString(); }

    /** RFC 4180 quoting plus a guard against spreadsheet formula injection. */
    static String csv(String v) {
        return v == null ? "" : com.familywealth.common.csv.CsvWriter.escape(v);
    }
}
