package com.familywealth.corporateaction;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/corporate-actions/demerger-review")
@Tag(name = "Demerger review", description = "Record demergers that broker reports imported as placeholder purchases")
public class DemergerReviewController {
    private final DemergerReviewService service;

    public DemergerReviewController(DemergerReviewService service) {
        this.service = service;
    }

    @Operation(summary = "Imported demerger shares that are not yet recorded as a demerger, grouped by parent company")
    @GetMapping
    public List<DemergerReviewService.Candidate> candidates() {
        return service.candidates();
    }

    @Operation(summary = "Show the result of recording the demerger without saving anything")
    @PostMapping("/preview")
    public DemergerReviewService.Result preview(@RequestBody DemergerReviewService.Request req) {
        return service.restate(req, true);
    }

    @Operation(summary = "Record the demerger: correct parent purchases, add the demerger, reverse the placeholders (one transaction)")
    @PostMapping
    public DemergerReviewService.Result record(@RequestBody DemergerReviewService.Request req) {
        return service.restate(req, false);
    }
}
