package com.faisal.outreach.core;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/** Upstash Redis through its REST API, which needs nothing beyond the JDK's own HTTP client. */
public final class UpstashStore implements KvStore {

    /** Safe to send again if the first attempt got no answer. */
    private static final Set<String> REPEATABLE = Set.of("GET", "MSET", "DEL", "EVAL");

    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final URI url;
    private final String token;

    public UpstashStore(String url, String token) {
        this.url = URI.create(url.trim());
        this.token = token.trim();
    }

    @Override
    public Object command(String... parts) {
        HttpRequest request = HttpRequest.newBuilder(url)
                .timeout(Duration.ofSeconds(20))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(Arrays.asList(parts)), StandardCharsets.UTF_8))
                .build();
        try {
            HttpResponse<String> response;
            try {
                response = send(request);
            } catch (IOException first) {
                if (!REPEATABLE.contains(parts[0])) {
                    throw first;
                }
                response = send(request);
            }
            Object reply = Json.read(response.body());
            if (response.statusCode() != 200 || Json.path(reply, "error") != null) {
                throw unavailable("status " + response.statusCode() + ": " + Json.path(reply, "error"), null);
            }
            return plain(Json.path(reply, "result"));
        } catch (IOException | IllegalArgumentException e) {
            throw unavailable(e.toString(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable("interrupted", e);
        }
    }

    private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    /** The log gets the reason, never the token; the user gets a sentence they can act on. */
    private static OutreachException unavailable(String reason, Exception cause) {
        System.getLogger(UpstashStore.class.getName())
                .log(System.Logger.Level.ERROR, "Database call failed: " + reason);
        return new OutreachException(OutreachException.Kind.UNAVAILABLE,
                "Could not reach the database. Try again in a moment.");
    }

    private static Object plain(Object value) {
        if (value instanceof Double number) {
            return number.longValue();
        }
        if (value instanceof List<?> list) {
            return list.stream().map(UpstashStore::plain).toList();
        }
        return value;
    }
}
