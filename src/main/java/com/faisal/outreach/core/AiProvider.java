package com.faisal.outreach.core;

/**
 * The AI services a user can connect. Addresses are fixed here on purpose: letting someone type
 * one would let them make this server call anything on its own network.
 */
public enum AiProvider {

    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai",
            "gemini-3.8-flash", "https://aistudio.google.com/apikey"),
    GROQ("Groq", "https://api.groq.com/openai/v1", "openai/gpt-oss-120b", "https://console.groq.com/keys"),
    ANTHROPIC("Claude (Anthropic)", "https://api.anthropic.com/v1", "claude-sonnet-5-6",
            "https://console.anthropic.com/settings/keys"),
    OPENAI("OpenAI", "https://api.openai.com/v1", "", "https://platform.openai.com/api-keys"),
    /** Runs on the server computer itself, so only the owner may use it. */
    OLLAMA("Ollama (on this computer)", "http://localhost:11434/v1", "", "https://ollama.com");

    private final String label;
    private final String baseUrl;
    private final String defaultModel;
    private final String keyUrl;

    AiProvider(String label, String baseUrl, String defaultModel, String keyUrl) {
        this.label = label;
        this.baseUrl = baseUrl;
        this.defaultModel = defaultModel;
        this.keyUrl = keyUrl;
    }

    public String label() {
        return label;
    }

    String baseUrl() {
        return baseUrl;
    }

    public String defaultModel() {
        return defaultModel;
    }

    public String keyUrl() {
        return keyUrl;
    }

    public boolean needsKey() {
        return this != OLLAMA;
    }

    public static AiProvider parse(String value) {
        for (AiProvider p : values()) {
            if (p.name().equalsIgnoreCase(Text.isBlank(value) ? "" : value.trim())) {
                return p;
            }
        }
        return null;
    }
}
