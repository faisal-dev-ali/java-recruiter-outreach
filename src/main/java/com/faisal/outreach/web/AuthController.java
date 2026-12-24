package com.faisal.outreach.web;

import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.faisal.outreach.core.AccessPolicy;
import com.faisal.outreach.core.Accounts;
import com.faisal.outreach.core.Requests;
import com.faisal.outreach.core.Workspaces;

/** Sign up, sign in and account changes. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final Accounts accounts;
    private final Workspaces workspaces;

    public AuthController(Accounts accounts, Workspaces workspaces) {
        this.accounts = accounts;
        this.workspaces = workspaces;
    }

    @GetMapping("/status")
    public Map<String, Object> status(HttpServletRequest request) {
        Accounts.Account account = AccessFilter.signedIn(request, accounts);
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("signedIn", account != null);
        // Until the owner has an account, the server computer is told which address claims it.
        boolean offerOwner = !accounts.ownerExists() && !accounts.ownerEmail().isEmpty() && local(request);
        status.put("signupOpen", accounts.signupOpen() || offerOwner);
        status.put("codeRequired", accounts.codeRequired());
        status.put("firstRun", accounts.isEmpty());
        if (offerOwner) {
            status.put("ownerEmail", accounts.ownerEmail());
        }
        if (account != null) {
            status.put("user", user(account));
        }
        return status;
    }

    @PostMapping("/register")
    public Map<String, Object> register(@RequestBody Requests.Register body, HttpServletRequest request) {
        Accounts.Account account = accounts.register(
                body.name(), body.email(), body.password(), body.code(), local(request));
        signIn(request, account);
        return Map.of("user", user(account));
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody Requests.Login body, HttpServletRequest request) {
        Accounts.Account account = accounts.login(body.email(), body.password()).orElse(null);
        if (account == null) {
            return ResponseEntity.status(401).body(Map.of("message", "That email or password is not right."));
        }
        signIn(request, account);
        return ResponseEntity.ok(Map.of("user", user(account)));
    }

    @PostMapping("/logout")
    public Map<String, Boolean> logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        return Map.of("ok", true);
    }

    @PostMapping("/password")
    public Map<String, Boolean> password(@RequestBody Requests.PasswordChange body, HttpServletRequest request) {
        Accounts.Account updated = accounts.changePassword(
                (String) request.getAttribute(AccessFilter.ACCOUNT), body.current(), body.next());
        signIn(request, updated);
        return Map.of("ok", true);
    }

    @PostMapping("/account/delete")
    public Map<String, Boolean> delete(@RequestBody Requests.DeleteAccount body, HttpServletRequest request) {
        String id = (String) request.getAttribute(AccessFilter.ACCOUNT);
        accounts.delete(id, body.password());
        workspaces.remove(id);
        return logout(request);
    }

    private static boolean local(HttpServletRequest request) {
        return AccessPolicy.isLocal(
                request.getRemoteAddr(), request.getHeader("Host"), AccessFilter.forwarded(request));
    }

    private static void signIn(HttpServletRequest request, Accounts.Account account) {
        HttpSession session = request.getSession(true);
        request.changeSessionId();
        session.setAttribute(AccessFilter.SESSION_ID, account.id());
        session.setAttribute(AccessFilter.SESSION_STAMP, account.stamp());
    }

    private static Map<String, Object> user(Accounts.Account account) {
        return Map.of(
                "email", account.email(),
                "name", account.name(),
                "owner", account.owner(),
                "managed", account.managed());
    }
}
