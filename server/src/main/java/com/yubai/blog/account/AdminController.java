package com.yubai.blog.account;

import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@Profile("mysql")
@RequestMapping("/api/admin")
class AdminController {
    private final AccountService accounts;

    AdminController(AccountService accounts) {
        this.accounts = accounts;
    }

    record Member(long id, String nickname, AccountService.Role role, boolean active, boolean reviewRequired) {}

    @Access(roles = AccountService.Role.ADMIN)
    @GetMapping("/accounts")
    public List<Member> members(@RequestAttribute("currentAccount") AccountService.Account operator) {
        return accounts.listAccounts(operator.id()).stream()
                .map(a -> new Member(a.id(), a.nickname(), a.role(), a.active(), a.reviewRequired()))
                .toList();
    }
}
