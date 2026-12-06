package com.acadelys.aia.session.application;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Serialization of the session module's JSON columns. Same defensive
 * conventions as the question module's codec: reading never throws, so a
 * corrupt row cannot break the runtime.
 */
@Component
public class SessionJsonCodec {

    private static final Logger log = LoggerFactory.getLogger(SessionJsonCodec.class);

    /**
     * One frozen question reference inside question_refs_json. Internal
     * database ids — this document is never serialized into an API
     * response.
     */
    public record QuestionRefDoc(Long questionId, Long questionVersionId, int orderIdx) {
    }

    private final ObjectMapper objectMapper;

    public SessionJsonCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String writeRefs(List<QuestionRefDoc> refs) {
        try {
            return objectMapper.writeValueAsString(refs);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unserializable question refs", exception);
        }
    }

    public List<QuestionRefDoc> readRefs(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<QuestionRefDoc>>() {
            });
        } catch (JsonProcessingException exception) {
            log.warn("Unreadable question_refs_json; returning empty refs.", exception);
            return List.of();
        }
    }

    /** Canonical string form of a validated answer payload. */
    public String writePayload(JsonNode payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unserializable answer payload", exception);
        }
    }

    /** Parses a stored payload back into a tree (null-safe). */
    public JsonNode readPayload(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (JsonProcessingException exception) {
            log.warn("Unreadable answer payload_json; returning null.", exception);
            return null;
        }
    }
}
