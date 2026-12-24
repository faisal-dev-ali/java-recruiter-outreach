package com.faisal.outreach.core;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

/** Sends one HTTP request to an AI provider. Replaced in tests. */
@FunctionalInterface
public interface AiTransport {

    record Reply(int status, String body) {
    }

    /** @param body JSON to POST, or null for a GET */
    Reply call(String url, Map<String, String> headers, String body) throws IOException, InterruptedException;

    /** The real network. Redirects are not followed, so a key can never be forwarded elsewhere. */
    static AiTransport http() {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        return (url, headers, body) -> {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(90));
            headers.forEach(request::header);
            if (body != null) {
                request.header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            }
            HttpResponse<String> response = client.send(request.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return new Reply(response.statusCode(), response.body());
        };
    }
}
