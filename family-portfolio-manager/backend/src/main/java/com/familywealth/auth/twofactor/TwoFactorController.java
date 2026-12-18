package com.familywealth.auth.twofactor;

import com.familywealth.auth.security.CurrentUser;
import com.familywealth.family.service.AccessControlService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

/** Two-step sign-in for the signed-in user, and the family's rules for it (family administrators). */
@RestController
public class TwoFactorController {
    private final TwoFactorService service;
    private final AccessControlService access;

    public TwoFactorController(TwoFactorService service, AccessControlService access) {
        this.service = service;
        this.access = access;
    }

    public record PasswordRequest(@NotBlank @Size(max = 200) String password) {}

    public record CodeRequest(@NotBlank @Size(max = 20) String code) {}

    public record PasswordAndCodeRequest(@NotBlank @Size(max = 200) String password, @NotBlank @Size(max = 20) String code) {}

    public record FamilyRule(boolean requireTwoFactor) {}

    @GetMapping("/api/v1/auth/2fa")
    public TwoFactorService.Status status() { return service.status(CurrentUser.get().userId()); }

    @PostMapping("/api/v1/auth/2fa/setup")
    public TwoFactorService.Setup setup(@Valid @RequestBody PasswordRequest r) { return service.begin(CurrentUser.get().userId(), r.password()); }

    @PostMapping("/api/v1/auth/2fa/enable")
    public TwoFactorService.RecoveryCodes enable(@Valid @RequestBody CodeRequest r) { return service.enable(CurrentUser.get().userId(), r.code()); }

    @PostMapping("/api/v1/auth/2fa/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disable(@Valid @RequestBody PasswordAndCodeRequest r) { service.disable(CurrentUser.get().userId(), r.password(), r.code()); }

    @PostMapping("/api/v1/auth/2fa/recovery-codes")
    public TwoFactorService.RecoveryCodes regenerate(@Valid @RequestBody PasswordAndCodeRequest r) {
        return service.regenerate(CurrentUser.get().userId(), r.password(), r.code());
    }

    /** A family administrator resets someone's two-step sign-in (lost phone): they set it up again when they next sign in. */
    @PostMapping("/api/v1/admin/users/{id}/two-factor/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reset(@PathVariable Long id) {
        access.assertAdmin();
        service.adminReset(id, CurrentUser.get().householdId(), CurrentUser.get().userId());
    }

    @GetMapping("/api/v1/household/security")
    public FamilyRule familyRule() {
        return new FamilyRule(service.familyRequires(CurrentUser.get().householdId()));
    }

    @PutMapping("/api/v1/household/security")
    public FamilyRule setFamilyRule(@RequestBody FamilyRule r) {
        access.assertAdmin();
        service.setFamilyRequirement(CurrentUser.get().householdId(), CurrentUser.get().userId(), r.requireTwoFactor());
        return new FamilyRule(service.familyRequires(CurrentUser.get().householdId()));
    }
}
