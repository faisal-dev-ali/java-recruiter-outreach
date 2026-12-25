package com.faisal.outreach.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.util.Locale;

/**
 * Which requests get through, and whose workspace they act on. The app can send mail, so
 * everything except the page itself and the sign-in calls needs a signed-in user.
 */
public final class AccessPolicy {

    private static final int MAX_FAILURES = 5;
    private static final long LOCK_SECONDS = 60;
    private static final long MAX_BODY = 1024 * 1024;
    private static final long MAX_UPLOAD = 6 * 1024 * 1024;
    private static final long MAX_BACKUP = 80L * 1024 * 1024;

    /**
     * A status of 0 lets the request through.
     *
     * @param asOwner act on the owner's workspace without a session (the original script endpoint)
     */
    public record Decision(int status, String message, boolean asOwner) {
        public boolean allowed() {
            return status == 0;
        }
    }

    /**
     * @param account        email of the signed-in user, or null
     * @param claimedAccount email the page making the request believes is signed in, or null
     * @param contentLength  -1 when not declared
     */
    public record Request(
            String path,
            String method,
            String remoteAddress,
            String hostHeader,
            boolean forwarded,
            String account,
            String claimedAccount,
            String passwordHeader,
            String clientHeader,
            String contentType,
            long contentLength,
            boolean chunked) {
    }

    private static final Decision ALLOW = new Decision(0, "", false);
    private static final Decision ALLOW_AS_OWNER = new Decision(0, "", true);

    private final byte[] expected;
    private final Clock clock;
    private int failures;
    private Instant lockedUntil;

    public AccessPolicy(String appPassword, Clock clock) {
        this.expected = Text.isBlank(appPassword) ? null : digest(appPassword);
        this.clock = clock;
    }

    public boolean passwordConfigured() {
        return expected != null;
    }

    /** Checks APP_PASSWORD as sent by scripts in the X-App-Password header. */
    public synchronized boolean tryPassword(String candidate) {
        if (expected == null) {
            return false;
        }
        Instant now = clock.instant();
        if (lockedUntil != null && now.isBefore(lockedUntil)) {
            throw new OutreachException(OutreachException.Kind.LIMIT, "Too many attempts. Wait a minute.");
        }
        if (candidate != null && MessageDigest.isEqual(expected, digest(candidate))) {
            failures = 0;
            return true;
        }
        if (++failures >= MAX_FAILURES) {
            failures = 0;
            lockedUntil = now.plusSeconds(LOCK_SECONDS);
        }
        return false;
    }

    public Decision check(Request r) {
        String path = r.path();
        if (isPage(path)) {
            return ALLOW;
        }
        boolean reading = "GET".equals(r.method()) || "HEAD".equals(r.method()) || "OPTIONS".equals(r.method());
        if (!reading) {
            long limit = path.equals("/api/backup/restore") && r.account() != null ? MAX_BACKUP
                    : path.equals("/api/resumes") && r.account() != null ? MAX_UPLOAD : MAX_BODY;
            if (r.chunked()) {
                return deny(411, "Send the request with a Content-Length.");
            }
            if (r.contentLength() > limit) {
                return deny(413, "That request is too large.");
            }
        }
        boolean legacy = "/api/outreach/send".equals(path);
        boolean jsonScript = legacy && r.contentType() != null
                && r.contentType().toLowerCase(Locale.ROOT).startsWith("application/json");
        // Cross-site pages cannot set a custom header, so this blocks forged requests.
        if (!reading && !"web".equals(r.clientHeader()) && !jsonScript
                && !(legacy && r.passwordHeader() != null)) {
            return deny(403, "Request blocked: missing app header.");
        }
        // Called by the host's scheduler, which has no session; the controller checks it.
        if (path.equals("/api/tick") && reading) {
            return ALLOW;
        }
        if (path.equals("/api/auth/status") || path.equals("/api/auth/login")
                || path.equals("/api/auth/register") || path.equals("/api/auth/logout")) {
            return ALLOW;
        }
        if (r.account() != null) {
            // Someone else signed in from another tab: this page must not act on their data.
            if (r.claimedAccount() != null && !r.claimedAccount().equalsIgnoreCase(r.account())) {
                return deny(401, "A different account is signed in now. Reload the page.");
            }
            return ALLOW;
        }
        if (legacy) {
            try {
                if (r.passwordHeader() != null && tryPassword(r.passwordHeader())) {
                    return ALLOW_AS_OWNER;
                }
            } catch (OutreachException e) {
                return deny(429, e.getMessage());
            }
            if (expected == null && isLocal(r.remoteAddress(), r.hostHeader(), r.forwarded())) {
                return ALLOW_AS_OWNER;
            }
        }
        return deny(401, "Sign in first.");
    }

    private static Decision deny(int status, String message) {
        return new Decision(status, message, false);
    }

    private static boolean isPage(String path) {
        return path.equals("/") || path.equals("/index.html") || path.equals("/ui") || path.equals("/favicon.ico")
                || path.startsWith("/assets/");
    }

    /** Also checks the Host header, which defeats DNS rebinding, and rejects proxied requests. */
    public static boolean isLocal(String remoteAddress, String hostHeader, boolean forwarded) {
        if (forwarded || remoteAddress == null || hostHeader == null) {
            return false;
        }
        boolean loopback = remoteAddress.startsWith("127.") || remoteAddress.equals("::1")
                || remoteAddress.equals("0:0:0:0:0:0:0:1") || remoteAddress.equals("[0:0:0:0:0:0:0:1]");
        String host = hostHeader.toLowerCase(Locale.ROOT).replaceFirst(":\\d+$", "");
        return loopback && (host.equals("localhost") || host.equals("127.0.0.1") || host.equals("[::1]"));
    }

    private static byte[] digest(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
