package com.familywealth.watchlist;

import com.familywealth.auth.security.CurrentUser;
import com.familywealth.config.AppProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/watchlists")
@Tag(name = "Watchlists", description = "Your own watchlists of stocks and funds, with price and move alerts. Alerts never trade.")
public class WatchlistController {
    private final WatchlistService service;
    private final Clock clock;

    public WatchlistController(WatchlistService service, AppProperties props) {
        this.service = service;
        this.clock = Clock.system(ZoneId.of(props.marketData().zone()));
    }

    @Operation(summary = "Your watchlists with latest prices, day and period changes, and alerts")
    @GetMapping
    public WatchlistService.Overview overview() { return service.overview(user(), today()); }

    @PostMapping
    public ResponseEntity<WatchlistService.WatchlistView> create(@Valid @RequestBody WatchlistService.ListRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.createList(user(), r));
    }

    @PutMapping("/{id}")
    public ResponseEntity<Void> update(@PathVariable Long id, @Valid @RequestBody WatchlistService.ListRequest r) {
        service.updateList(user(), id, r);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        service.deleteList(user(), id);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Fetch the latest prices for this watchlist now and check alerts")
    @PostMapping("/{id}/refresh")
    public WatchlistService.RefreshResult refresh(@PathVariable Long id) { return service.refresh(user(), id); }

    @PostMapping("/{id}/items")
    public ResponseEntity<Map<String, Long>> addItem(@PathVariable Long id, @Valid @RequestBody WatchlistService.ItemRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of("id", service.addItem(user(), id, r, today())));
    }

    @PutMapping("/items/{itemId}")
    public ResponseEntity<Void> updateItem(@PathVariable Long itemId, @Valid @RequestBody WatchlistService.NotesRequest r) {
        service.updateItem(user(), itemId, r);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/items/{itemId}")
    public ResponseEntity<Void> removeItem(@PathVariable Long itemId) {
        service.removeItem(user(), itemId);
        return ResponseEntity.noContent().build();
    }

    @Operation(summary = "Price history of a watched investment (one point per day)")
    @GetMapping("/items/{itemId}/history")
    public List<WatchlistService.Point> history(@PathVariable Long itemId,
                                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from) {
        return service.itemHistory(user(), itemId, from != null ? from : today().minusYears(1));
    }

    @PostMapping("/items/{itemId}/alerts")
    public ResponseEntity<WatchlistService.AlertView> addAlert(@PathVariable Long itemId, @Valid @RequestBody WatchlistService.AlertRequest r) {
        return ResponseEntity.status(HttpStatus.CREATED).body(service.addAlert(user(), itemId, r));
    }

    @Operation(summary = "Edit an alert; send active=true to re-arm a price alert that has fired")
    @PutMapping("/alerts/{alertId}")
    public WatchlistService.AlertView updateAlert(@PathVariable Long alertId, @Valid @RequestBody WatchlistService.AlertRequest r) {
        return service.updateAlert(user(), alertId, r);
    }

    @DeleteMapping("/alerts/{alertId}")
    public ResponseEntity<Void> deleteAlert(@PathVariable Long alertId) {
        service.deleteAlert(user(), alertId);
        return ResponseEntity.noContent().build();
    }

    private static Long user() { return CurrentUser.get().userId(); }

    private LocalDate today() { return LocalDate.now(clock); }
}
