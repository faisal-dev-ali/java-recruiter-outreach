package com.faisal.outreach.core;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * Sign-in cookies that any copy of the app can check. The cookie says who signed in and until
 * when, and is signed so that it cannot be made up or altered. Nothing is kept on the server.
 */
public final class Sessions {

    public static final String COOKIE = "HP_SESSION";
    public static final Duration LIFE = Duration.ofHours(12);

    public record Claim(String accountId, String stamp, Instant expires) {
    }

    private final SecretKeySpec key;
    private final Clock clock;

    /** @param secret shared by all copies; null for a single server, where a restart signs everyone out */
    public Sessions(byte[] secret, Clock clock) {
        byte[] bytes = secret;
        if (bytes == null) {
            bytes = new byte[32];
            new SecureRandom().nextBytes(bytes);
        }
        this.key = new SecretKeySpec(bytes, "HmacSHA256");
        this.clock = clock;
    }

    public String issue(Accounts.Account account) {
        String claim = account.id() + "\n" + account.stamp() + "\n" + clock.instant().plus(LIFE).getEpochSecond();
        String payload = base64(claim.getBytes(StandardCharsets.UTF_8));
        return payload + "." + base64(sign(payload));
    }

    /** Empty when the token is missing, altered or expired. */
    public Optional<Claim> read(String token) {
        if (token == null || token.length() > 600 || token.indexOf('.') < 1) {
            return Optional.empty();
        }
        String payload = token.substring(0, token.indexOf('.'));
        byte[] given = token.substring(token.indexOf('.') + 1).getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(base64(sign(payload)).getBytes(StandardCharsets.UTF_8), given)) {
            return Optional.empty();
        }
        String[] claim = new String(Base64.getUrlDecoder().decode(payload), StandardCharsets.UTF_8).split("\n");
        Instant expires = Instant.ofEpochSecond(Long.parseLong(claim[2]));
        return expires.isAfter(clock.instant())
                ? Optional.of(new Claim(claim[0], claim[1], expires))
                : Optional.empty();
    }

    /** Worth replacing, so that someone who is using the app is not signed out in the middle. */
    public boolean ageing(Claim claim) {
        return Duration.between(clock.instant(), claim.expires()).compareTo(LIFE.dividedBy(2)) < 0;
    }

    /** The value of the session cookie in a Cookie header, or null. */
    public static String fromHeader(String cookies) {
        if (cookies == null) {
            return null;
        }
        for (String part : cookies.split(";")) {
            String pair = part.strip();
            if (pair.startsWith(COOKIE + "=")) {
                return pair.substring(COOKIE.length() + 1);
            }
        }
        return null;
    }

    /** A Set-Cookie header value; an empty token removes the cookie. */
    public static String cookie(String token, String contextPath, boolean secure) {
        return COOKIE + "=" + token
                + "; Path=" + (Text.isBlank(contextPath) ? "/" : contextPath)
                + "; Max-Age=" + (token.isEmpty() ? 0 : LIFE.toSeconds())
                + "; HttpOnly; SameSite=Strict" + (secure ? "; Secure" : "");
    }

    private byte[] sign(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String base64(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
