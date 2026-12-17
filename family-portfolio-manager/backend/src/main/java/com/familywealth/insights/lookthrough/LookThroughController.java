package com.familywealth.insights.lookthrough;

import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.insights.InsightsSupport;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;

/** Look-through exposure and fund overlap, from fund portfolio disclosures the family uploads. */
@RestController
@RequestMapping("/api/v1/insights/lookthrough")
public class LookThroughController {
    private final LookThroughService service;
    private final InsightsSupport support;

    public LookThroughController(LookThroughService service, InsightsSupport support) {
        this.service = service;
        this.support = support;
    }

    @GetMapping("/disclosures")
    public List<LookThroughService.DisclosureView> disclosures() { return service.disclosures(); }

    /** The sheets of an Excel workbook, so the user can pick the fund's sheet (fund houses often put every scheme in one file). */
    @PostMapping(value = "/disclosures/sheets", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public List<String> sheets(@RequestPart("file") MultipartFile file) { return service.sheets(file.getOriginalFilename(), bytes(file)); }

    @PostMapping(value = "/disclosures", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public LookThroughService.UploadResult upload(@RequestPart("file") MultipartFile file, @RequestParam Long instrumentId,
                                                  @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf,
                                                  @RequestParam(required = false) String sheet) {
        return service.upload(instrumentId, asOf, file.getOriginalFilename(), sheet, bytes(file));
    }

    @DeleteMapping("/disclosures/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) { service.delete(id); }

    @GetMapping("/exposure")
    public LookThroughService.ExposureView exposure(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId) {
        return service.exposure(support.scope(memberIds, groupId));
    }

    @GetMapping("/overlap")
    public LookThroughService.OverlapView overlap(@RequestParam(required = false) List<Long> fundIds) { return service.overlap(fundIds); }

    private static byte[] bytes(MultipartFile f) {
        try {
            if (f.isEmpty()) throw new BusinessRuleException("EMPTY_FILE", "The file is empty");
            return f.getBytes();
        } catch (IOException e) {
            throw new BusinessRuleException("UPLOAD_FAILED", "The upload could not be read. Please try again.");
        }
    }
}
