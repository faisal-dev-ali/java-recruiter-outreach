package com.faisal.outreach.core;

import java.util.Map;

/**
 * Where this copy of the app is running.
 *
 * @param data       the shared database, or null to keep everything in this process's memory
 * @param serverless true where the host starts and stops copies on its own, as Vercel does
 */
public record Hosting(SharedData data, boolean serverless) {

    public boolean shared() {
        return data != null;
    }

    /**
     * Reads the environment. Vercel's database integration sets {@code KV_REST_API_URL} and
     * {@code KV_REST_API_TOKEN}, sometimes with a prefix chosen when connecting it; Upstash's own
     * names are accepted too.
     */
    public static Hosting from(Map<String, String> env) {
        boolean serverless = !Text.isBlank(env.get("VERCEL"));
        for (String name : new String[]{"KV_REST_API", "UPSTASH_REDIS_REST"}) {
            String urlName = env.keySet().stream()
                    .filter(k -> k.equals(name + "_URL") || k.endsWith("_" + name + "_URL"))
                    .sorted((a, b) -> a.length() != b.length() ? a.length() - b.length() : a.compareTo(b))
                    .findFirst()
                    .orElse(null);
            if (urlName == null) {
                continue;
            }
            String url = env.get(urlName);
            String token = env.get(urlName.substring(0, urlName.length() - "URL".length()) + "TOKEN");
            if (Text.isBlank(url) || Text.isBlank(token)) {
                continue;
            }
            String secret = Text.isBlank(env.get("DATA_KEY")) ? token : env.get("DATA_KEY");
            return new Hosting(new SharedData(new UpstashStore(url, token), secret), serverless);
        }
        return new Hosting(null, serverless);
    }
}
