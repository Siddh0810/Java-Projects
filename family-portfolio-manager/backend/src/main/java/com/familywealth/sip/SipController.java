package com.familywealth.sip;

import com.familywealth.family.service.AccessControlService;
import com.familywealth.family.service.FamilyMemberService;
import com.familywealth.transaction.dto.TransactionDtos.PostingResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/v1/sips")
@Tag(name = "SIP manager", description = "Track systematic investment plans against the ledger. Never places orders.")
public class SipController {
    private final SipService sips;
    private final AccessControlService access;
    private final FamilyMemberService members;
    private final Clock clock;

    public SipController(SipService sips, AccessControlService access, FamilyMemberService members, com.familywealth.config.AppProperties props) {
        this.sips = sips;
        this.access = access;
        this.members = members;
        this.clock = Clock.system(java.time.ZoneId.of(props.marketData().zone()));
    }

    @Operation(summary = "All SIP plans with instalment status, monthly commitment, what is due, and SIPs spotted in purchase history")
    @GetMapping
    public SipService.Overview overview(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId) {
        return sips.overview(access.resolveScope(groupId != null ? members.groupMemberIds(groupId) : memberIds), today());
    }

    @GetMapping("/{id}")
    public SipService.PlanView get(@PathVariable Long id) {
        return sips.get(id, today());
    }

    @Operation(summary = "Every instalment since the plan started, matched to ledger purchases")
    @GetMapping("/{id}/instalments")
    public List<SipService.InstalmentView> instalments(@PathVariable Long id) {
        return sips.history(id, today());
    }

    @PostMapping
    public ResponseEntity<SipService.PlanView> create(@Valid @RequestBody SipService.PlanRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(sips.create(r, today()));
    }

    @PutMapping("/{id}")
    public SipService.PlanView update(@PathVariable Long id, @Valid @RequestBody SipService.PlanRequest r) {
        return sips.update(id, r, today());
    }

    @PostMapping("/{id}/pause")
    public SipService.PlanView pause(@PathVariable Long id) { return sips.pause(id, today()); }

    @PostMapping("/{id}/resume")
    public SipService.PlanView resume(@PathVariable Long id) { return sips.resume(id, today()); }

    @PostMapping("/{id}/stop")
    public SipService.PlanView stop(@PathVariable Long id) { return sips.stop(id, today()); }

    @Operation(summary = "Remove the plan (purchases already in the ledger are kept)")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        sips.delete(id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Record an instalment you already paid, as a purchase in the ledger")
    @PostMapping("/{id}/record")
    public ResponseEntity<PostingResult> record(@PathVariable Long id, @Valid @RequestBody SipService.RecordRequest r) {
        PostingResult res = sips.record(id, r);
        return ResponseEntity.status(res.idempotentReplay() ? HttpStatus.OK : HttpStatus.CREATED).body(res);
    }

    private LocalDate today() { return LocalDate.now(clock); }
}
