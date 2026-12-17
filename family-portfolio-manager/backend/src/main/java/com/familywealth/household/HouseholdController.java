package com.familywealth.household;

import com.familywealth.household.HouseholdDtos.*;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

/** The signed-in user's own family space. */
@RestController
@RequestMapping("/api/v1/household")
public class HouseholdController {
    private final HouseholdService service;
    private final HouseholdDataService data;

    public HouseholdController(HouseholdService service, HouseholdDataService data) {
        this.service = service;
        this.data = data;
    }

    /** A ZIP with one CSV per kind of record plus the stored documents (family administrator only). */
    @GetMapping(value = "/export", produces = "application/zip")
    public org.springframework.http.ResponseEntity<byte[]> export() {
        var e = data.export();
        return org.springframework.http.ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + e.filename() + "\"")
                .contentType(org.springframework.http.MediaType.parseMediaType("application/zip"))
                .body(e.zip());
    }

    /** Deletes the family's space and everything in it, for good. */
    @PostMapping("/delete")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void delete(@jakarta.validation.Valid @RequestBody HouseholdDataService.DeleteRequest req) { data.delete(req); }

    @GetMapping
    public HouseholdView current() { return service.current(); }

    @PutMapping
    public HouseholdView rename(@Valid @RequestBody RenameRequest req) { return service.rename(req); }
}
