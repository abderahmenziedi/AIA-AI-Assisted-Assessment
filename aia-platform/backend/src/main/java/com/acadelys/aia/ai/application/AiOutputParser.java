package com.acadelys.aia.ai.application;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/**
 * Parser/validator for LLM JSON output (phase P12). Raw model text is
 * untrusted: every document is parsed, checked against the expected schema
 * (required fields, types, enum values, bounded sizes) and sanitized
 * (control characters stripped, trimmed, length-capped) before it reaches
 * the API. Any violation raises {@link LlmException.Kind#INVALID_OUTPUT}.
 */
@Component
public class AiOutputParser {

    private static final int MAX_LIST_ITEMS = 8;
    private static final int MAX_ITEM_LENGTH = 500;
    private static final int MAX_NARRATIVE_LENGTH = 2000;

    /** Validated AI summary document. Lists are immutable snapshots. */
    public record SummaryDoc(List<String> strengths, List<String> weaknesses,
            List<String> attentionAreas, String narrative) {
        public SummaryDoc {
            strengths = List.copyOf(strengths);
            weaknesses = List.copyOf(weaknesses);
            attentionAreas = List.copyOf(attentionAreas);
        }
    }

    /** Validated QROC assistance document. */
    public record QrocAssistDoc(Similarity similarity, String rationale, String reviewerFocus) {
    }

    /**
     * Validated question-variant payload (B5). Every type-specific block is
     * required for its type only — the caller asks for exactly one variant
     * of the SOURCE question's type, and the extra blocks stay null. All
     * lists are immutable snapshots.
     */
    public record VariantDoc(
            String title,
            String statement,
            Integer difficulty,
            Integer durationHintSec,
            Integer points,
            List<Integer> correctOptions,
            List<String> newOptions,
            String explanation,
            String expectedAnswer,
            List<String> acceptedAnswers,
            Boolean caseSensitive,
            String starterCode,
            String testBundleRef,
            List<String> requirements,
            List<String> constraints,
            String deliverable) {
        public VariantDoc {
            correctOptions = correctOptions == null ? List.of() : List.copyOf(correctOptions);
            newOptions = newOptions == null ? List.of() : List.copyOf(newOptions);
            acceptedAnswers = acceptedAnswers == null ? List.of() : List.copyOf(acceptedAnswers);
            requirements = requirements == null ? List.of() : List.copyOf(requirements);
            constraints = constraints == null ? List.of() : List.copyOf(constraints);
        }
    }

    /** Semantic similarity suggestion — advisory only, never a score. */
    public enum Similarity {
        LIKELY_CORRECT,
        LIKELY_INCORRECT,
        UNCERTAIN
    }

    private final ObjectMapper objectMapper;

    public AiOutputParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /** Parses and validates the AI summary document. */
    public SummaryDoc parseSummary(String raw) {
        JsonNode root = parseObject(raw);
        return new SummaryDoc(
                stringList(root, "strengths"),
                stringList(root, "weaknesses"),
                stringList(root, "attentionAreas"),
                text(root, "narrative", MAX_NARRATIVE_LENGTH));
    }

    /** Parses and validates the QROC assistance document. */
    public QrocAssistDoc parseQrocAssist(String raw) {
        JsonNode root = parseObject(raw);
        String similarity = text(root, "similarity", 40)
                .toUpperCase(Locale.ROOT);
        Similarity parsed;
        try {
            parsed = Similarity.valueOf(similarity);
        } catch (IllegalArgumentException exception) {
            throw new LlmException(LlmException.Kind.INVALID_OUTPUT,
                    "LLM output field 'similarity' is not a known value.");
        }
        return new QrocAssistDoc(parsed,
                text(root, "rationale", MAX_NARRATIVE_LENGTH),
                text(root, "reviewerFocus", MAX_NARRATIVE_LENGTH));
    }

    /**
     * Parses and validates the question-variant document (B5). Top-level
     * metadata is required; type-specific lists/blocks are OPTIONAL —
     * missing or null fields read as empty/null and fail later in the strict
     * domain mapping if the source type needs them. Optional narrative
     * blocks that come back blank are normalized to null.
     */
    public VariantDoc parseVariant(String raw) {
        JsonNode root = parseObject(raw);
        String title = variantText(root);
        String statement = optionalText(root, "statement", MAX_NARRATIVE_LENGTH);
        Integer difficulty = optionalRange(root, "difficulty", 1, 4);
        Integer durationHintSec = optionalRange(root, "durationHintSec", 1, 28_800);
        Integer points = optionalRange(root, "points", 0, 1_000);
        List<Integer> correctOptions = indexList(root, "correctOptions", VARIANT_OPTION_CAP);
        List<String> options = optionalList(root, "options", VARIANT_OPTION_CAP, MAX_ITEM_LENGTH);
        String explanation = optionalText(root, "explanation", MAX_NARRATIVE_LENGTH);
        String expectedAnswer = optionalText(root, "expectedAnswer", MAX_VARIANT_ANSWER_LENGTH);
        List<String> acceptedAnswers =
                optionalList(root, "acceptedAnswers", MAX_LIST_ITEMS, MAX_ITEM_LENGTH);
        Boolean caseSensitive = optionalBoolean(root, "caseSensitive");
        String starterCode = optionalText(root, "starterCode", MAX_VARIANT_ANSWER_LENGTH);
        String testBundleRef = optionalText(root, "testBundleRef", MAX_ITEM_LENGTH);
        List<String> requirements = optionalList(root, "requirements", 20, MAX_ITEM_LENGTH);
        List<String> constraints = optionalList(root, "constraints", 20, MAX_ITEM_LENGTH);
        String deliverable = optionalText(root, "deliverable", MAX_VARIANT_ANSWER_LENGTH);
        return new VariantDoc(title, statement, difficulty, durationHintSec, points,
                correctOptions, options, explanation, expectedAnswer, acceptedAnswers,
                caseSensitive, starterCode, testBundleRef, requirements, constraints,
                deliverable);
    }

    private String variantText(JsonNode root) {
        return text(root, "title", VARIANT_TITLE_LENGTH);
    }

    /** Required string list with explicit caps (B5 variants). */
    private List<String> cappedList(JsonNode root, String field, int maxItems,
            int maxItemLength) {
        return stringListCapped(root, field, maxItems, maxItemLength);
    }

    /** Required string list (P12 summaries): missing → violation. */
    private List<String> stringList(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || !node.isArray()) {
            throw new LlmException(LlmException.Kind.INVALID_OUTPUT,
                    "LLM output is missing the array field '" + field + "'.");
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isTextual()) {
                throw new LlmException(LlmException.Kind.INVALID_OUTPUT,
                        "LLM output field '" + field + "' contains a non-text item.");
            }
            String cleaned = sanitize(item.asText());
            if (!cleaned.isBlank()) {
                values.add(cap(cleaned, MAX_ITEM_LENGTH));
            }
            if (values.size() >= MAX_LIST_ITEMS) {
                break;
            }
        }
        return List.copyOf(values);
    }

    /** At most 10 output option texts per variant request (matches QCM cap). */
    private static final int VARIANT_OPTION_CAP = 10;

    /** Title cap matches the VersionContentInput/title column contract (200). */
    private static final int VARIANT_TITLE_LENGTH = 200;

    /** Free-text answer/brief cap: prompt-sanitized, bounded below DTO caps. */
    private static final int MAX_VARIANT_ANSWER_LENGTH = 4_000;

    // ------------------------------------------------------------------
    // Optional-field readers (B5 variants) — a missing node is null or
    // empty, never a violation; structural problems fail closed.
    // ------------------------------------------------------------------

    private String optionalText(JsonNode root, String field, int maxLength) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isTextual()) {
            throw invalid(field, "is not text");
        }
        String cleaned = sanitize(node.asText());
        return cleaned.isBlank() ? null : cap(cleaned, maxLength);
    }

    private Integer optionalRange(JsonNode root, String field, int min, int max) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isInt()) {
            throw invalid(field, "is not an integer");
        }
        int value = node.asInt();
        if (value < min || value > max) {
            throw invalid(field, "is out of range " + min + ".." + max);
        }
        return value;
    }

    private Boolean optionalBoolean(JsonNode root, String field) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return null;
        }
        if (!node.isBoolean()) {
            throw invalid(field, "is not a boolean");
        }
        return node.asBoolean();
    }

    /** Optional list (B5 variants): missing/null → empty; non-text items → violation. */
    private List<String> optionalList(JsonNode root, String field, int maxItems,
            int maxItemLength) {
        return stringListCapped(root, field, maxItems, maxItemLength);
    }

    /** Optional list (B5 variants): missing/null → empty; non-text items → violation. */
    private List<String> stringListCapped(JsonNode root, String field, int maxItems,
            int maxItemLength) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw invalid(field, "is not an array");
        }
        List<String> values = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isTextual()) {
                throw invalid(field, "contains a non-text item");
            }
            String cleaned = sanitize(item.asText());
            if (!cleaned.isBlank()) {
                values.add(cap(cleaned, maxItemLength));
            }
            if (values.size() >= maxItems) {
                break;
            }
        }
        return List.copyOf(values);
    }

    /** Optional zero-based index list: out-of-range entries → violation. */
    private List<Integer> indexList(JsonNode root, String field, int maxIndexExclusive) {
        JsonNode node = root.get(field);
        if (node == null || node.isNull()) {
            return List.of();
        }
        if (!node.isArray()) {
            throw invalid(field, "is not an array");
        }
        List<Integer> values = new ArrayList<>();
        for (JsonNode item : node) {
            if (!item.isInt()) {
                throw invalid(field, "contains a non-integer item");
            }
            if (item.asInt() < 0 || item.asInt() >= maxIndexExclusive) {
                throw invalid(field, "contains an out-of-range index");
            }
            values.add(item.asInt());
        }
        return List.copyOf(values);
    }

    private static LlmException invalid(String field, String reason) {
        return new LlmException(LlmException.Kind.INVALID_OUTPUT,
                "LLM output field '" + field + "' " + reason + ".");
    }

    private JsonNode parseObject(String raw) {
        JsonNode root;
        try {
            root = objectMapper.readTree(raw);
        } catch (Exception exception) {
            throw new LlmException(LlmException.Kind.INVALID_OUTPUT,
                    "LLM output is not valid JSON.", exception);
        }
        if (root == null || !root.isObject()) {
            throw new LlmException(LlmException.Kind.INVALID_OUTPUT,
                    "LLM output is not a JSON object.");
        }
        return root;
    }

    private String text(JsonNode root, String field, int maxLength) {
        JsonNode node = root.get(field);
        if (node == null || !node.isTextual()) {
            throw new LlmException(LlmException.Kind.INVALID_OUTPUT,
                    "LLM output is missing the text field '" + field + "'.");
        }
        String cleaned = sanitize(node.asText());
        if (cleaned.isBlank()) {
            throw new LlmException(LlmException.Kind.INVALID_OUTPUT,
                    "LLM output field '" + field + "' is blank.");
        }
        return cap(cleaned, maxLength);
    }

    /** Strips control characters (keeps newlines) and trims. */
    private static String sanitize(String value) {
        return value.replaceAll("[\\p{Cntrl}&&[^\n]]", "").trim();
    }

    private static String cap(String value, int maxLength) {
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }
}
