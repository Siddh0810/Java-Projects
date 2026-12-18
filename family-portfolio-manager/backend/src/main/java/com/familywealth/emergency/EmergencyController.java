package com.familywealth.emergency;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** The family emergency file (family administrators only). */
@RestController
@RequestMapping("/api/v1/emergency")
public class EmergencyController {
    private final EmergencyService service;

    public EmergencyController(EmergencyService service) { this.service = service; }

    @GetMapping
    public EmergencyService.View view() { return service.view(); }

    @PutMapping("/nominees")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void nominees(@Valid @RequestBody EmergencyService.NomineesRequest r) { service.setNominees(r); }

    @PostMapping("/contacts")
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Long> addContact(@Valid @RequestBody EmergencyService.ContactRequest r) { return Map.of("id", service.addContact(r)); }

    @PutMapping("/contacts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateContact(@PathVariable Long id, @Valid @RequestBody EmergencyService.ContactRequest r) { service.updateContact(id, r); }

    @DeleteMapping("/contacts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteContact(@PathVariable Long id) { service.deleteContact(id); }

    @PutMapping("/info")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void info(@Valid @RequestBody EmergencyService.Info info) { service.setInfo(info); }
}
