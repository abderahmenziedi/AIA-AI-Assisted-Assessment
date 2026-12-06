package com.acadelys.aia.common.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.acadelys.aia.common.web.CorrelationIdFilter;

/**
 * Single writer for audit records.
 *
 * <p>Uses {@code REQUIRES_NEW} so security events (e.g. LOGIN_FAILURE,
 * TOKEN_REUSE_DETECTED) survive even when the surrounding business
 * transaction is rolled back by the exception that triggered them.</p>
 *
 * <p>Secret-safety: callers pass structured metadata; passwords, hashes and
 * raw tokens must never be included. The client IP is stored only as a
 * SHA-256 hash.</p>
 */
@Service
public class AuditService {

    private static final Logger log = LoggerFactory.getLogger(AuditService.class);

    /** Actor type for authenticated users. */
    public static final String ACTOR_USER = "USER";
    /** Actor type for unauthenticated requests (e.g. failed logins). */
    public static final String ACTOR_ANONYMOUS = "ANONYMOUS";

    private final AuditLogRepository repository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public AuditService(AuditLogRepository repository, ObjectMapper objectMapper, Clock clock) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Records a failure/security event in an independent transaction so it
     * survives the rollback caused by the exception that triggered it
     * (LOGIN_FAILURE, TOKEN_REUSE_DETECTED, ACCOUNT_*). Must not reference
     * rows that are still uncommitted in the caller's transaction.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSecurityEvent(String action, Long actorUserId, Long orgId,
            Map<String, Object> metadata, String clientIp) {
        insert(action, actorUserId, orgId, metadata, clientIp);
    }

    /**
     * Records a success event inside the caller's transaction: the audit row
     * exists if and only if the business operation commits (USER_REGISTERED,
     * LOGIN_SUCCESS, TOKEN_REFRESH, LOGOUT).
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public void recordInTransaction(String action, Long actorUserId, Long orgId,
            Map<String, Object> metadata, String clientIp) {
        insert(action, actorUserId, orgId, metadata, clientIp);
    }

    /**
     * Records a domain event about a business entity inside the caller's
     * transaction (JOB_*, PIPELINE_*). Actor, organization and entity
     * references always come from trusted server-side context — never from
     * client payloads.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public void recordEntityEvent(String action, Long actorUserId, Long orgId,
            String entityType, String entityPublicId, Map<String, Object> metadata) {
        repository.save(new AuditLog(
                orgId,
                actorUserId,
                actorUserId == null ? ACTOR_ANONYMOUS : ACTOR_USER,
                action,
                entityType,
                entityPublicId,
                toJson(metadata),
                MDC.get(CorrelationIdFilter.MDC_KEY),
                null,
                LocalDateTime.now(clock)));
    }

    private void insert(String action, Long actorUserId, Long orgId,
            Map<String, Object> metadata, String clientIp) {
        String actorType = actorUserId == null ? ACTOR_ANONYMOUS : ACTOR_USER;
        repository.save(new AuditLog(
                orgId,
                actorUserId,
                actorType,
                action,
                "USER",
                actorUserId == null ? null : String.valueOf(actorUserId),
                toJson(metadata),
                MDC.get(CorrelationIdFilter.MDC_KEY),
                clientIp == null ? null : sha256(clientIp),
                LocalDateTime.now(clock)));
    }

    private String toJson(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (JsonProcessingException exception) {
            log.warn("Audit metadata could not be serialized; storing event without metadata.");
            return null;
        }
    }

    private static String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 unavailable", exception);
        }
    }
}
