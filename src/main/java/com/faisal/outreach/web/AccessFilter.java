package com.faisal.outreach.web;

import com.faisal.outreach.core.AccessPolicy;
import com.faisal.outreach.core.Accounts;
import com.faisal.outreach.core.OutreachException;
import com.faisal.outreach.core.Sessions;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

/**
 * Applies {@link AccessPolicy} to every request, records whose workspace it acts on and adds
 * security headers.
 */
@Component
public class AccessFilter extends OncePerRequestFilter {

    /** Request attribute holding the account id. Set only here, never from anything the client sends. */
    static final String ACCOUNT = "outreach.account";

    private static final String PAGE_POLICY = "default-src 'self'; style-src 'self' 'unsafe-inline'; "
            + "img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'self'";

    private final AccessPolicy access;
    private final Accounts accounts;
    private final Sessions sessions;

    public AccessFilter(AccessPolicy access, Accounts accounts, Sessions sessions) {
        this.access = access;
        this.accounts = accounts;
        this.sessions = sessions;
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

        Accounts.Account account = null;
        boolean page = path.equals("/") || path.equals("/index.html") || path.startsWith("/assets/");
        if (!page) {
            try {
                account = signedIn(request, accounts, sessions);
            } catch (OutreachException e) {
                refuse(response, 503, e.getMessage());
                return;
            }
            // Someone who is using the app stays signed in.
            Sessions.Claim claim = claim(request, sessions);
            if (account != null && claim != null && sessions.ageing(claim)) {
                setSession(request, response, sessions.issue(account));
            }
        }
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
            refuse(response, decision.status(), decision.message());
            return;
        }
        if (decision.asOwner()) {
            request.setAttribute(ACCOUNT, Accounts.OWNER_ID);
        } else if (account != null) {
            request.setAttribute(ACCOUNT, account.id());
        }
        chain.doFilter(request, response);
    }

    /** Messages are fixed strings with no quotes to escape. */
    private static void refuse(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }

    static Accounts.Account signedIn(HttpServletRequest request, Accounts accounts, Sessions sessions) {
        Sessions.Claim claim = claim(request, sessions);
        return claim == null ? null : accounts.session(claim.accountId(), claim.stamp()).orElse(null);
    }

    private static Sessions.Claim claim(HttpServletRequest request, Sessions sessions) {
        return sessions.read(Sessions.fromHeader(request.getHeader("Cookie"))).orElse(null);
    }

    /** An empty token signs the browser out. */
    static void setSession(HttpServletRequest request, HttpServletResponse response, String token) {
        boolean secure = request.isSecure() || "https".equalsIgnoreCase(request.getHeader("X-Forwarded-Proto"));
        response.addHeader("Set-Cookie", Sessions.cookie(token, request.getContextPath(), secure));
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
