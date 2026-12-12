package com.familywealth.account;

import com.familywealth.account.AccountDtos.*;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {
    private final AccountService service;

    public AccountController(AccountService service) { this.service = service; }

    @GetMapping
    public List<AccountView> list(@RequestParam(required = false) Long memberId) { return service.list(memberId); }

    @GetMapping("/{id}")
    public AccountView get(@PathVariable Long id) { return service.get(id); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AccountView create(@Valid @RequestBody AccountRequest req) { return service.create(req); }

    @PutMapping("/{id}")
    public AccountView update(@PathVariable Long id, @Valid @RequestBody AccountRequest req) { return service.update(id, req); }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) { service.delete(id); }
}
