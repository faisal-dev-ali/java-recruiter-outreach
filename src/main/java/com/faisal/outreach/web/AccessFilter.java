package com.faisal.outreach.web;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import com.faisal.outreach.core.AccessPolicy;
import com.faisal.outreach.core.Accounts;

/**
 * Applies {@link AccessPolicy} to every request, records whose workspace it acts on and adds
 * security headers.
 */
@Component
public class AccessFilter extends OncePerRequestFilter {

    /** Request attribute holding the account id. Set only here, never from anything the client sends. */
    static final String ACCOUNT = "outreach.account";
    static final String SESSION_ID = "outreach.accountId";
    static final String SESSION_STAMP = "outreach.stamp";

    private static final String PAGE_POLICY = "default-src 'self'; style-src 'self' 'unsafe-inline'; "
            + "img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self'";

    private final AccessPolicy access;
    private final Accounts accounts;

    public AccessFilter(AccessPolicy access, Accounts accounts) {
        this.access = access;
        this.accounts = accounts;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = request.getServletPath()
                + (request.getPathInfo() == null ? "" : request.getPathInfo());
        if (path.isEmpty()) {
            path = "/";
        }

        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "no-referrer");
        if (path.startsWith("/api/")) {
            response.setHeader("Cache-Control", "no-store");
        } else if (path.equals("/") || path.equals("/index.html")) {
            response.setHeader("Content-Security-Policy", PAGE_POLICY);
        }

        Accounts.Account account = signedIn(request, accounts);
        AccessPolicy.Decision decision = access.check(new AccessPolicy.Request(
                path,
                request.getMethod(),
                request.getRemoteAddr(),
                request.getHeader("Host"),
                forwarded(request),
                account == null ? null : account.email(),
                request.getHeader("X-Outreach-Account"),
                request.getHeader("X-App-Password"),
                request.getHeader("X-Outreach-Client"),
                request.getContentType(),
                request.getContentLengthLong(),
                chunked(request)));

        if (!decision.allowed()) {
            response.setStatus(decision.status());
            response.setContentType("application/json;charset=UTF-8");
            // Messages are fixed strings from AccessPolicy, with no quotes to escape.
            response.getWriter().write("{\"message\":\"" + decision.message() + "\"}");
            return;
        }
        if (decision.asOwner()) {
            request.setAttribute(ACCOUNT, Accounts.OWNER_ID);
        } else if (account != null) {
            request.setAttribute(ACCOUNT, account.id());
        }
        chain.doFilter(request, response);
    }

    static Accounts.Account signedIn(HttpServletRequest request, Accounts accounts) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return null;
        }
        Object id = session.getAttribute(SESSION_ID);
        Object stamp = session.getAttribute(SESSION_STAMP);
        if (!(id instanceof String accountId) || !(stamp instanceof String accountStamp)) {
            return null;
        }
        return accounts.session(accountId, accountStamp).orElse(null);
    }

    static boolean forwarded(HttpServletRequest request) {
        return request.getHeader("X-Forwarded-For") != null
                || request.getHeader("Forwarded") != null
                || request.getHeader("X-Real-IP") != null;
    }

    private static boolean chunked(HttpServletRequest request) {
        String encoding = request.getHeader("Transfer-Encoding");
        return encoding != null && encoding.toLowerCase().contains("chunked");
    }
}
