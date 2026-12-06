package com.acadelys.aia.ai.infrastructure;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * LLM configuration (phase P12), bound from {@code aia.llm.*} environment
 * variables. The layer is disabled by default; the API key comes from the
 * environment only and is never logged nor exposed through the API.
 *
 * @param enabled         master switch (default false)
 * @param apiKey          Groq API key (backend-side only)
 * @param model           Groq model identifier
 * @param baseUrl         OpenAI-compatible base URL
 * @param connectTimeoutMs connect timeout for upstream calls
 * @param readTimeoutMs   read timeout for upstream calls
 * @param maxTokens       completion token budget (bounded output)
 * @param temperature     low temperature for factual, stable phrasing
 */
@ConfigurationProperties(prefix = "aia.llm")
public record LlmProperties(
        boolean enabled,
        String apiKey,
        String model,
        String baseUrl,
        int connectTimeoutMs,
        int readTimeoutMs,
        int maxTokens,
        double temperature) {

    /** True only when the layer is enabled AND a key is configured. */
    public boolean usable() {
        return enabled && apiKey != null && !apiKey.isBlank();
    }
}
