package com.faisal.outreach.web;

import com.faisal.outreach.core.AccessPolicy;
import com.faisal.outreach.core.Accounts;
import com.faisal.outreach.core.Hosting;
import com.faisal.outreach.core.Requests;
import com.faisal.outreach.core.Sessions;
import com.faisal.outreach.core.Workspaces;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

/** Sign up, sign in and account changes. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final Accounts accounts;
    private final Workspaces workspaces;
    private final Sessions sessions;
    private final Hosting hosting;

    public AuthController(Accounts accounts, Workspaces workspaces, Sessions sessions, Hosting hosting) {
        this.accounts = accounts;
        this.workspaces = workspaces;
        this.sessions = sessions;
        this.hosting = hosting;
    }

    @GetMapping("/status")
    public Map<String, Object> status(HttpServletRequest request) {
        Accounts.Account account = AccessFilter.signedIn(request, accounts, sessions);
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("signedIn", account != null);
        status.put("persistent", hosting.shared());
        status.put("serverless", hosting.serverless());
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
    public Map<String, Object> register(@RequestBody Requests.Register body, HttpServletRequest request,
                                        HttpServletResponse response) {
        Accounts.Account account = accounts.register(
                body.name(), body.email(), body.password(), body.code(), local(request));
        signIn(request, response, account);
        return Map.of("user", user(account));
    }

    @PostMapping("/login")
    public ResponseEntity<Map<String, Object>> login(@RequestBody Requests.Login body, HttpServletRequest request,
                                                     HttpServletResponse response) {
        Accounts.Account account = accounts.login(body.email(), body.password()).orElse(null);
        if (account == null) {
            return ResponseEntity.status(401).body(Map.of("message", "That email or password is not right."));
        }
        signIn(request, response, account);
        return ResponseEntity.ok(Map.of("user", user(account)));
    }

    @PostMapping("/logout")
    public Map<String, Boolean> logout(HttpServletRequest request, HttpServletResponse response) {
        AccessFilter.setSession(request, response, "");
        return Map.of("ok", true);
    }

    @PostMapping("/password")
    public Map<String, Boolean> password(@RequestBody Requests.PasswordChange body, HttpServletRequest request,
                                         HttpServletResponse response) {
        Accounts.Account updated = accounts.changePassword(
                (String) request.getAttribute(AccessFilter.ACCOUNT), body.current(), body.next());
        signIn(request, response, updated);
        return Map.of("ok", true);
    }

    @PostMapping("/account/delete")
    public Map<String, Boolean> delete(@RequestBody Requests.DeleteAccount body, HttpServletRequest request,
                                       HttpServletResponse response) {
        String id = (String) request.getAttribute(AccessFilter.ACCOUNT);
        accounts.delete(id, body.password());
        workspaces.remove(id);
        return logout(request, response);
    }

    private static boolean local(HttpServletRequest request) {
        return AccessPolicy.isLocal(
                request.getRemoteAddr(), request.getHeader("Host"), AccessFilter.forwarded(request));
    }

    private void signIn(HttpServletRequest request, HttpServletResponse response, Accounts.Account account) {
        AccessFilter.setSession(request, response, sessions.issue(account));
    }

    private static Map<String, Object> user(Accounts.Account account) {
        return Map.of(
                "email", account.email(),
                "name", account.name(),
                "owner", account.owner(),
                "managed", account.managed());
    }
}
