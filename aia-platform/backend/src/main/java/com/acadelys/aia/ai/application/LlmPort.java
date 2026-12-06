package com.acadelys.aia.ai.application;

/**
 * Abstraction over the LLM provider (phase P12). Business services depend on
 * this port, never on the Groq API directly — the provider adapter lives in
 * the infrastructure layer and can be swapped without touching call sites.
 */
public interface LlmPort {

    /**
     * Runs a constrained chat completion expected to return a JSON object.
     *
     * @param feature      stable feature name for logs/audit
     *                     (e.g. {@code ai-summary})
     * @param systemPrompt constraining system instructions
     * @param userPrompt   the minimized evidence payload
     * @return the raw message content (a JSON document, still untrusted —
     *         callers must parse and validate it)
     * @throws LlmException on any failure (disabled, upstream error, timeout,
     *                      malformed envelope)
     */
    String completeJson(String feature, String systemPrompt, String userPrompt);
}
