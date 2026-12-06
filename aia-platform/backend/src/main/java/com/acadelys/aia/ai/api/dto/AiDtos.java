package com.acadelys.aia.ai.api.dto;

import com.acadelys.aia.question.api.dto.QuestionDtos;
import java.time.LocalDateTime;
import java.util.List;

/**
 * API contracts of the AI assistance layer (phase P12). Every AI response
 * carries its provenance (feature, model, timestamp) so the UI can label it
 * unambiguously as AI-generated, distinct from SOURCE EVIDENCE and
 * DETERMINISTIC RESULTS.
 */
public final class AiDtos {

    /** Whether the layer is usable, and which model serves it. Never the key. */
    public record AiStatusView(boolean enabled, String model) {
    }

    /** Provenance metadata attached to every AI-generated artifact. */
    public record ProvenanceView(String feature, String model, LocalDateTime generatedAt) {
    }

    /** AI-assisted structured summary of one application's deterministic results. */
    public record AiSummaryView(
            ProvenanceView provenance,
            List<String> strengths,
            List<String> weaknesses,
            List<String> attentionAreas,
            String narrative) {
        public AiSummaryView {
            strengths = List.copyOf(strengths);
            weaknesses = List.copyOf(weaknesses);
            attentionAreas = List.copyOf(attentionAreas);
        }
    }

    /** AI-assisted semantic suggestion for one QROC answer awaiting review. */
    public record QrocAssistView(
            ProvenanceView provenance,
            String similarity,
            String rationale,
            String reviewerFocus) {
    }

    /**
     * AI-generated question variant (B5): provenance of the generation plus
     * the full detail of the persisted standalone draft — the recruiter
     * reviews, edits and publishes it exactly like a hand-written question.
     * The link to the parent question is visible in the variant's metadata
     * (variantOfQuestionId).
     */
    public record QuestionVariantView(
            ProvenanceView provenance,
            QuestionDtos.QuestionDetailResponse variant) {
    }

    private AiDtos() {
    }
}
