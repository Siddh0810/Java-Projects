package com.familywealth.snapshot;

import com.familywealth.family.service.AccessControlService;
import com.familywealth.family.service.FamilyMemberService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Portfolio history", description = "Daily portfolio values and day change")
public class SnapshotController {
    private final SnapshotService snapshots;
    private final SnapshotInvalidator invalidator;
    private final AccessControlService access;
    private final FamilyMemberService members;

    public SnapshotController(SnapshotService snapshots, SnapshotInvalidator invalidator, AccessControlService access, FamilyMemberService members) {
        this.snapshots = snapshots;
        this.invalidator = invalidator;
        this.access = access;
        this.members = members;
    }

    @Operation(summary = "Daily portfolio value, invested amount and total P&L (weekdays) for the scope")
    @GetMapping("/portfolio/history")
    public SnapshotService.History history(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        LocalDate end = to != null ? to : snapshots.today();
        LocalDate start = from != null ? from : LocalDate.of(1990, 1, 1);
        return snapshots.history(scope(memberIds, groupId), start, end);
    }

    @Operation(summary = "Change in total P&L since the previous weekday, at current prices")
    @GetMapping("/portfolio/day-change")
    public SnapshotService.DayChange dayChange(@RequestParam(required = false) List<Long> memberIds, @RequestParam(required = false) Long groupId) {
        return snapshots.dayChange(scope(memberIds, groupId));
    }

    public record RebuildRequest(@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from) {}

    @Operation(summary = "Recompute stored daily values from a date (default: from each member's first transaction)")
    @PostMapping("/admin/snapshots/rebuild")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    public SnapshotService.RebuildResult rebuild(@RequestBody(required = false) RebuildRequest req) {
        invalidator.everyone(req != null && req.from() != null ? req.from() : LocalDate.of(1990, 1, 1));
        return snapshots.processDirty();
    }

    private Set<Long> scope(List<Long> memberIds, Long groupId) {
        return access.resolveScope(groupId != null ? members.groupMemberIds(groupId) : memberIds);
    }
}
