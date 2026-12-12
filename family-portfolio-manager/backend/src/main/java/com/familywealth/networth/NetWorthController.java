package com.familywealth.networth;

import com.familywealth.config.AppProperties;
import com.familywealth.family.service.AccessControlService;
import com.familywealth.family.service.FamilyMemberService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

@RestController
@RequestMapping("/api/v1/net-worth")
@Tag(name = "Net worth", description = "Assets outside the investment ledger, liabilities, and family net worth")
public class NetWorthController {
    private final NetWorthService service;
    private final AccessControlService access;
    private final FamilyMemberService members;
    private final Clock clock;

    public NetWorthController(NetWorthService service, AccessControlService access, FamilyMemberService members, AppProperties props) {
        this.service = service;
        this.access = access;
        this.members = members;
        this.clock = Clock.system(ZoneId.of(props.marketData().zone()));
    }

    @Operation(summary = "Net worth today: investments + other assets − liabilities, by category and member, with monthly history")
    @GetMapping
    public NetWorthService.Overview overview(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId) {
        return service.overview(access.resolveScope(groupId != null ? members.groupMemberIds(groupId) : memberIds), today());
    }

    @PostMapping("/items")
    public ResponseEntity<NetWorthService.ItemView> create(@Valid @RequestBody NetWorthService.ItemRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.create(r, today()));
    }

    @PutMapping("/items/{id}")
    public NetWorthService.ItemView update(@PathVariable Long id, @Valid @RequestBody NetWorthService.ItemRequest r) {
        return service.update(id, r, today());
    }

    @Operation(summary = "Mark an asset sold/matured or a loan repaid; it counts as zero from that date")
    @PostMapping("/items/{id}/close")
    public NetWorthService.ItemView close(@PathVariable Long id, @Valid @RequestBody NetWorthService.CloseRequest r) {
        return service.close(id, r, today());
    }

    @PostMapping("/items/{id}/reopen")
    public NetWorthService.ItemView reopen(@PathVariable Long id) { return service.reopen(id, today()); }

    @DeleteMapping("/items/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Value history of an item (newest first)")
    @GetMapping("/items/{id}/values")
    public List<NetWorthService.ValueView> values(@PathVariable Long id) { return service.values(id); }

    @Operation(summary = "Record the value (asset) or outstanding balance (loan) on a date")
    @PostMapping("/items/{id}/values")
    public ResponseEntity<NetWorthService.ValueView> addValue(@PathVariable Long id, @Valid @RequestBody NetWorthService.ValueRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.addValue(id, r));
    }

    @DeleteMapping("/items/{id}/values/{valueId}")
    public ResponseEntity<Void> deleteValue(@PathVariable Long id, @PathVariable Long valueId) {
        service.deleteValue(id, valueId);
        return ResponseEntity.noContent().build();
    }

    private LocalDate today() { return LocalDate.now(clock); }
}
