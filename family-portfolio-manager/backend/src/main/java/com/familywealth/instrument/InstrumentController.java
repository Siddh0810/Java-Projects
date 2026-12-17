package com.familywealth.instrument;

import com.familywealth.common.response.PageResponse;
import com.familywealth.instrument.InstrumentDtos.*;
import com.familywealth.transaction.domain.AssetType;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/instruments")
public class InstrumentController {
    private final InstrumentService service;

    public InstrumentController(InstrumentService service) { this.service = service; }

    /** Instrument master data (names, symbols) is not personal financial data, so any signed-in user may search it. */
    @GetMapping
    public PageResponse<InstrumentView> search(@RequestParam(required = false) String q,
                                               @RequestParam(required = false) AssetType assetType,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "25") int size) {
        return service.search(q, assetType, page, size);
    }

    @GetMapping("/{id}")
    public InstrumentView get(@PathVariable Long id) { return service.get(id); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('ADMIN','FAMILY_MEMBER')")
    public InstrumentView create(@Valid @RequestBody InstrumentRequest req) { return service.create(req); }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('PLATFORM_ADMIN', 'ADMIN')")
    public InstrumentView update(@PathVariable Long id, @Valid @RequestBody InstrumentRequest req) { return service.update(id, req); }
}
