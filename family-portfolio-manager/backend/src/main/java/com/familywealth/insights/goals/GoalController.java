package com.familywealth.insights.goals;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/insights/goals")
public class GoalController {
    private final GoalService service;

    public GoalController(GoalService service) { this.service = service; }

    @GetMapping
    public GoalService.GoalsOverview goals() { return service.goals(); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> create(@Valid @RequestBody GoalService.GoalRequest req) { return Map.of("id", service.create(req)); }

    @PutMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void update(@PathVariable Long id, @Valid @RequestBody GoalService.GoalRequest req) { service.update(id, req); }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) { service.delete(id); }

    @PutMapping("/{id}/links")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void links(@PathVariable Long id, @Valid @RequestBody GoalService.LinksRequest req) { service.setLinks(id, req); }
}
