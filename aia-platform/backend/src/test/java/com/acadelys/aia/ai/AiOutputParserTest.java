package com.acadelys.aia.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.acadelys.aia.ai.application.AiOutputParser;
import com.acadelys.aia.ai.application.AiOutputParser.QrocAssistDoc;
import com.acadelys.aia.ai.application.AiOutputParser.Similarity;
import com.acadelys.aia.ai.application.AiOutputParser.SummaryDoc;
import com.acadelys.aia.ai.application.AiOutputParser.VariantDoc;
import com.acadelys.aia.ai.application.LlmException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

/**
 * Output validation of the AI layer (P12): raw model text is untrusted and
 * must pass schema validation + sanitization before any use. Malformed
 * output is always rejected — never partially accepted.
 */
class AiOutputParserTest {

    private final AiOutputParser parser = new AiOutputParser(new ObjectMapper());
    @Test
    void parsesAValidSummaryDocument() {
        String raw = """
                {"strengths": ["Strong Java fundamentals"],
                 "weaknesses": ["SQL below threshold"],
                 "attentionAreas": ["One answer awaits review"],
                 "narrative": "Solid backend profile."}""";
        SummaryDoc doc = parser.parseSummary(raw);
        assertThat(doc.strengths()).containsExactly("Strong Java fundamentals");
        assertThat(doc.weaknesses()).containsExactly("SQL below threshold");
        assertThat(doc.attentionAreas()).containsExactly("One answer awaits review");
        assertThat(doc.narrative()).isEqualTo("Solid backend profile.");
    }

    @Test
    void rejectsNonJsonOutput() {
        assertThatThrownBy(() -> parser.parseSummary("Here is your summary:"))
                .isInstanceOf(LlmException.class)
                .extracting(e -> ((LlmException) e).kind())
                .isEqualTo(LlmException.Kind.INVALID_OUTPUT);
    }

    @Test
    void rejectsMissingFields() {
        assertThatThrownBy(() -> parser.parseSummary("{\"strengths\": []}"))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("weaknesses");
    }

    @Test
    void rejectsNonTextualArrayItems() {
        String raw = """
                {"strengths": [{"nested": true}], "weaknesses": [],
                 "attentionAreas": [], "narrative": "ok"}""";
        assertThatThrownBy(() -> parser.parseSummary(raw))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("non-text");
    }

    @Test
    void rejectsBlankNarrative() {
        String raw = """
                {"strengths": [], "weaknesses": [], "attentionAreas": [],
                 "narrative": "   "}""";
        assertThatThrownBy(() -> parser.parseSummary(raw))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("blank");
    }

    @Test
    void sanitizesAndCapsValues() {
        String longItem = "x".repeat(900);
        // The JSON unicode escape below decodes to a control character in the
        // parsed string; the parser must strip it.
        String raw = "{\"strengths\": [\"a\\u0007b\", \"" + longItem + "\"],"
                + " \"weaknesses\": [], \"attentionAreas\": [], \"narrative\": \"ok\"}";
        SummaryDoc doc = parser.parseSummary(raw);
        assertThat(doc.strengths().get(0)).isEqualTo("ab");
        assertThat(doc.strengths().get(1)).hasSize(500);
    }

    @Test
    void parsesAValidQrocAssistDocument() {
        String raw = """
                {"similarity": "likely_correct", "rationale": "Same meaning.",
                 "reviewerFocus": "Check the normalization detail."}""";
        QrocAssistDoc doc = parser.parseQrocAssist(raw);
        assertThat(doc.similarity()).isEqualTo(Similarity.LIKELY_CORRECT);
        assertThat(doc.rationale()).isEqualTo("Same meaning.");
        assertThat(doc.reviewerFocus()).isEqualTo("Check the normalization detail.");
    }

    @Test
    void rejectsAnUnknownSimilarityValue() {
        String raw = """
                {"similarity": "CORRECT", "rationale": "r", "reviewerFocus": "f"}""";
        assertThatThrownBy(() -> parser.parseQrocAssist(raw))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("similarity");
    }

    // ------------------------------------------------------------------
    // Question variants (B5)
    // ------------------------------------------------------------------

    @Test
    void parsesAValidQcmVariantDocument() {
        String raw = """
                {"title": "What runs the show?",
                 "statement": "Pick the IoC container.",
                 "difficulty": 2, "durationHintSec": 300, "points": 5,
                 "options": ["Spring", "Hibernate", "Kafka"],
                 "correctOptions": [0],
                 "explanation": "Spring is the container."}""";
        VariantDoc doc = parser.parseVariant(raw);
        assertThat(doc.title()).isEqualTo("What runs the show?");
        assertThat(doc.statement()).isEqualTo("Pick the IoC container.");
        assertThat(doc.difficulty()).isEqualTo(2);
        assertThat(doc.durationHintSec()).isEqualTo(300);
        assertThat(doc.points()).isEqualTo(5);
        assertThat(doc.newOptions()).containsExactly("Spring", "Hibernate", "Kafka");
        assertThat(doc.correctOptions()).containsExactly(0);
        assertThat(doc.explanation()).isEqualTo("Spring is the container.");
        // Non-matching blocks stay empty — no cross-type leakage.
        assertThat(doc.requirements()).isEmpty();
        assertThat(doc.starterCode()).isNull();
    }

    @Test
    void missingTitleIsAlwaysRejected() {
        assertThatThrownBy(() -> parser.parseVariant("{\"statement\": \"x\"}"))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("title");
    }

    @Test
    void blankOptionalBlocksNormalizeToNull() {
        VariantDoc doc = parser.parseVariant("""
                {"title": "Retry ORM", "statement": "   ",
                 "expectedAnswer": "  ", "explanation": null}""");
        assertThat(doc.statement()).isNull();
        assertThat(doc.expectedAnswer()).isNull();
        assertThat(doc.explanation()).isNull();
    }

    @Test
    void rejectsOutOfRangeDifficultyAndIndexes() {
        assertThatThrownBy(() -> parser.parseVariant("{\"title\": \"t\", \"difficulty\": 9}"))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("difficulty");
        assertThatThrownBy(() -> parser.parseVariant("""
                {"title": "t", "options": ["A", "B"], "correctOptions": [12]}"""))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("correctOptions");
    }

    @Test
    void rejectsNonArrayBlocksAndNonBooleanFlags() {
        assertThatThrownBy(() -> parser.parseVariant("{\"title\": \"t\", \"options\": \"A\"}"))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("options");
        assertThatThrownBy(() -> parser.parseVariant("{\"title\": \"t\", \"caseSensitive\": \"yes\"}"))
                .isInstanceOf(LlmException.class)
                .hasMessageContaining("caseSensitive");
    }

    @Test
    void capsRunawayListsAndLongTexts() {
        String longText = "y".repeat(6_000);
        StringBuilder options = new StringBuilder("[");
        for (int index = 0; index < 14; index++) {
            if (index > 0) {
                options.append(',');
            }
            options.append("\"opt-").append(index).append('"');
        }
        options.append(']');
        VariantDoc doc = parser.parseVariant("{\"title\": \"t\", \"options\": "
                + options + ", \"explanation\": \"" + longText + "\"}");
        assertThat(doc.newOptions()).hasSize(10);
        assertThat(doc.explanation()).hasSize(2_000);
    }
}
