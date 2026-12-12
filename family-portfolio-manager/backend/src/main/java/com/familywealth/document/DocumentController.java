package com.familywealth.document;

import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.response.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

@RestController
@RequestMapping("/api/v1/documents")
@Tag(name = "Documents", description = "Encrypted family documents: statements, contract notes, CAS, tax papers")
public class DocumentController {
    private final DocumentService service;

    public DocumentController(DocumentService service) {
        this.service = service;
    }

    @Operation(summary = "Whether documents can be stored (encryption key set), size limit and allowed types")
    @GetMapping("/status")
    public DocumentService.Status status() { return service.status(); }

    @Operation(summary = "Search documents you can see: text in title, file name or notes, plus filters")
    @GetMapping
    public PageResponse<DocumentService.DocumentView> search(@RequestParam(required = false) String q, @RequestParam(required = false) Document.Category category,
                                                             @RequestParam(required = false) Long memberId, @RequestParam(required = false) Long accountId,
                                                             @RequestParam(required = false) Long instrumentId,
                                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                                             @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return service.search(q, category, memberId, accountId, instrumentId, from, to, page, size);
    }

    @Operation(summary = "Upload a PDF, Excel or CSV document (multipart: file + meta JSON)")
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<DocumentService.DocumentView> upload(@RequestPart("file") MultipartFile file, @Valid @RequestPart("meta") DocumentService.Meta meta) {
        byte[] content;
        try {
            content = file.getBytes();
        } catch (IOException e) {
            throw new BusinessRuleException("DOCUMENT_REJECTED", "The upload could not be read. Please try again.");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(service.upload(meta, file.getOriginalFilename(), content));
    }

    @GetMapping("/{id}")
    public DocumentService.DocumentView get(@PathVariable Long id) { return service.get(id); }

    @PutMapping("/{id}")
    public DocumentService.DocumentView update(@PathVariable Long id, @Valid @RequestBody DocumentService.Meta meta) { return service.update(id, meta); }

    @Operation(summary = "Delete (hide) a document; a reason is required and recorded")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id, @Valid @RequestBody DocumentService.DeleteRequest r) {
        service.delete(id, r.reason());
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Download the original file (always as an attachment)")
    @GetMapping("/{id}/download")
    public ResponseEntity<byte[]> download(@PathVariable Long id) {
        DocumentService.Download d = service.download(id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(d.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, attachment(d.filename()))
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .body(d.content());
    }

    /** Plain ASCII name for old clients plus the UTF-8 name (RFC 6266 / 5987) that browsers use. */
    static String attachment(String filename) {
        String ascii = filename.replaceAll("[^\\x20-\\x7E]", "_").replace("\"", "_").replace("\\", "_");
        String encoded = java.net.URLEncoder.encode(filename, StandardCharsets.UTF_8).replace("+", "%20");
        return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
    }
}
