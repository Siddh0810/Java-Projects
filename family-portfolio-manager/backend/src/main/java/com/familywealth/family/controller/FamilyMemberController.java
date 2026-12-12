package com.familywealth.family.controller;

import com.familywealth.family.dto.FamilyDtos.*;
import com.familywealth.family.service.FamilyMemberService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1")
public class FamilyMemberController {
    private final FamilyMemberService service;

    public FamilyMemberController(FamilyMemberService service) { this.service = service; }

    @GetMapping("/family-members")
    public List<FamilyMemberView> list() { return service.list(); }

    @GetMapping("/family-members/{id}")
    public FamilyMemberView get(@PathVariable Long id) { return service.get(id); }

    @PostMapping("/family-members")
    @ResponseStatus(HttpStatus.CREATED)
    public FamilyMemberView create(@Valid @RequestBody FamilyMemberRequest req) { return service.create(req); }

    @PutMapping("/family-members/{id}")
    public FamilyMemberView update(@PathVariable Long id, @Valid @RequestBody FamilyMemberRequest req) { return service.update(id, req); }

    @DeleteMapping("/family-members/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) { service.delete(id); }

    @GetMapping("/family-groups")
    public List<FamilyGroupView> groups() { return service.listGroups(); }

    @PostMapping("/family-groups")
    @ResponseStatus(HttpStatus.CREATED)
    public FamilyGroupView createGroup(@Valid @RequestBody FamilyGroupRequest req) { return service.saveGroup(null, req); }

    @PutMapping("/family-groups/{id}")
    public FamilyGroupView updateGroup(@PathVariable Long id, @Valid @RequestBody FamilyGroupRequest req) { return service.saveGroup(id, req); }

    @DeleteMapping("/family-groups/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteGroup(@PathVariable Long id) { service.deleteGroup(id); }
}
