package com.familywealth.household;

import com.familywealth.household.HouseholdDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Running the installation: families overview, invite links and the sign-up setting. No financial data. */
@RestController
@RequestMapping("/api/v1/platform")
@PreAuthorize("hasRole('PLATFORM_ADMIN')")
public class PlatformController {
    private final PlatformService service;

    public PlatformController(PlatformService service) { this.service = service; }

    @GetMapping("/households")
    public List<HouseholdSummary> households() { return service.households(); }

    @GetMapping("/invites")
    public List<InviteView> invites() { return service.invites(); }

    @PostMapping("/invites")
    @ResponseStatus(HttpStatus.CREATED)
    public CreatedInvite createInvite(@Valid @RequestBody(required = false) CreateInviteRequest req) { return service.createInvite(req); }

    @DeleteMapping("/invites/{id}")
    public InviteView revoke(@PathVariable Long id) { return service.revoke(id); }

    @GetMapping("/signup")
    public SignupSetting signup() { return service.signup(); }

    @PutMapping("/signup")
    public SignupSetting setSignup(@Valid @RequestBody SignupSettingRequest req) { return service.setSignup(req); }
}
