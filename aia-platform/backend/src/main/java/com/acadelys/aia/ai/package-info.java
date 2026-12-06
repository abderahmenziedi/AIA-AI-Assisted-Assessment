/**
 * Optional AI assistance layer (phase P12).
 *
 * <p>An LLM (Groq, OpenAI-compatible API) provides interpretation aids on top
 * of the deterministic pipeline — never inside it. The deterministic scoring
 * engine remains the single source of truth for scores, verdicts, skill
 * aggregation, thresholds and penalties. AI output is ephemeral derived data:
 * generated on demand, validated against a strict schema, clearly labeled,
 * audited (metadata only) and never persisted next to authoritative tables.
 * Every feature degrades gracefully — when the LLM is disabled, unreachable,
 * rate-limited or returns malformed output, the deterministic workflow is
 * unaffected.</p>
 */
package com.acadelys.aia.ai;
