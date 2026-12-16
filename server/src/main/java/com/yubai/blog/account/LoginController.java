package com.yubai.blog.account;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;

@RestController
@Profile("mysql")
@RequestMapping("/api/auth")
public class LoginController {
    private static final String ACCOUNT_ID = "accountId";
    private static final Duration REMEMBER = Duration.ofDays(7);
    private final AccountService accounts;
    private final String cookieName;

    public LoginController(AccountService accounts, @Value("${server.servlet.session.cookie.name}") String cookieName) {
        this.accounts = accounts;
        this.cookieName = cookieName;
    }

    record Login(String username, String password, boolean remember) {
        @Override public String toString() { return "Login[redacted]"; }
    }

    record Identity(String nickname, AccountService.Role role) {}

    @PostMapping(value = "/login", consumes = MediaType.APPLICATION_JSON_VALUE, headers = "X-Blog-Request=1")
    public ResponseEntity<Identity> login(@RequestBody Login input, HttpServletRequest request,
                                          HttpServletResponse response) {
        var account = accounts.verify(input.username(), input.password());
        if (account.isEmpty()) return unauthorized();
        invalidate(request);
        HttpSession session = request.getSession(true);
        session.setAttribute(ACCOUNT_ID, account.get().id());
        if (input.remember()) {
            session.setMaxInactiveInterval(Math.toIntExact(REMEMBER.toSeconds()));
            setCookie(request, response, session.getId(), REMEMBER);
        }
        return identity(account.get());
    }

    @GetMapping("/me")
    public ResponseEntity<Identity> me(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute(ACCOUNT_ID) instanceof Long id)) return unauthorized();
        var account = accounts.activeAccount(id);
        if (account.isEmpty()) {
            session.invalidate();
            return unauthorized();
        }
        return identity(account.get());
    }

    @PostMapping(value = "/logout", headers = "X-Blog-Request=1")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        invalidate(request);
        setCookie(request, response, "", Duration.ZERO);
        return ResponseEntity.noContent().build();
    }

    private void setCookie(HttpServletRequest request, HttpServletResponse response, String id, Duration age) {
        var cookie = ResponseCookie.from(cookieName, id).httpOnly(true).secure(request.isSecure())
                .sameSite("Lax").path("/").maxAge(age).build();
        response.setHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private static void invalidate(HttpServletRequest request) {
        var previous = request.getSession(false);
        if (previous != null) previous.invalidate();
    }

    private static ResponseEntity<Identity> identity(AccountService.Account account) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new Identity(account.nickname(), account.role()));
    }

    private static ResponseEntity<Identity> unauthorized() {
        return ResponseEntity.status(401).cacheControl(CacheControl.noStore()).build();
    }
}
