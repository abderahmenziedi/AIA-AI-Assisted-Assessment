package com.acadelys.aia.job.application;

import com.acadelys.aia.job.api.dto.SalaryRangeDto;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Serialization of the module's JSON document columns (stack tags, salary
 * range, step config). Writing invalid content is impossible (inputs are
 * validated DTOs); reading is defensive so one corrupt row can never break
 * a list endpoint.
 */
@Component
public class JobJsonCodec {

    private static final Logger log = LoggerFactory.getLogger(JobJsonCodec.class);

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, Object>> STRING_MAP = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public JobJsonCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String writeStack(List<String> stack) {
        return stack == null || stack.isEmpty() ? null : write(stack);
    }

    public List<String> readStack(String json) {
        return json == null ? List.of() : read(json, STRING_LIST, List.of());
    }

    public String writeSalary(SalaryRangeDto salary) {
        return salary == null ? null : write(salary);
    }

    public SalaryRangeDto readSalary(String json) {
        return json == null ? null : read(json, new TypeReference<SalaryRangeDto>() {
        }, null);
    }

    public String writeConfig(Map<String, Object> config) {
        return config == null || config.isEmpty() ? null : write(config);
    }

    public Map<String, Object> readConfig(String json) {
        return json == null ? null : read(json, STRING_MAP, null);
    }

    public String write(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unserializable JSON document", exception);
        }
    }

    public <T> T read(String json, TypeReference<T> type, T fallback) {
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException exception) {
            log.warn("Unreadable JSON document column; returning fallback.", exception);
            return fallback;
        }
    }
}
