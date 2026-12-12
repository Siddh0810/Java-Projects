package com.familywealth.auth.controller;

import com.familywealth.auth.dto.AuthDtos.UserView;
import com.familywealth.auth.dto.UserAdminDtos.*;
import com.familywealth.auth.service.UserAdminService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/admin/users")
@PreAuthorize("hasRole('ADMIN')")
public class UserAdminController {
    private final UserAdminService service;

    public UserAdminController(UserAdminService service) { this.service = service; }

    @GetMapping
    public List<UserView> list() { return service.list(); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserView create(@Valid @RequestBody CreateUserRequest req) { return service.create(req); }

    @PutMapping("/{id}")
    public UserView update(@PathVariable Long id, @Valid @RequestBody UpdateUserRequest req) { return service.update(id, req); }

    @GetMapping("/{id}/permissions")
    public List<MemberPermission> permissions(@PathVariable Long id) { return service.permissions(id); }

    @PutMapping("/{id}/permissions")
    public List<MemberPermission> setPermissions(@PathVariable Long id, @Valid @RequestBody PermissionsRequest req) {
        return service.setPermissions(id, req);
    }
}
