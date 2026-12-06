package com.acadelys.aia.execution.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.web.CorrelationIdFilter;
import com.acadelys.aia.execution.api.ExecutionMessages;
import com.acadelys.aia.execution.api.ExecutionMessages.CompileResult;
import com.acadelys.aia.execution.api.ExecutionMessages.ExecutionRequestV1;
import com.acadelys.aia.execution.api.ExecutionMessages.ExecutionResultV1;
import com.acadelys.aia.execution.api.ExecutionMessages.TestCaseResult;
import com.acadelys.aia.execution.api.ExecutionMessages.TestSummary;
import com.acadelys.aia.execution.api.dto.CodeRunDtos.RunListResponse;
import com.acadelys.aia.execution.api.dto.CodeRunDtos.RunRequest;
import com.acadelys.aia.execution.api.dto.CodeRunDtos.RunView;
import com.acadelys.aia.execution.domain.CodeRun;
import com.acadelys.aia.execution.domain.CodeRunStatus;
import com.acadelys.aia.execution.infrastructure.CodeRunRepository;
import com.acadelys.aia.execution.infrastructure.ExecutionQueuesConfig;
import com.acadelys.aia.infrastructure.messaging.MessagingConventions;
import com.acadelys.aia.infrastructure.storage.ObjectStorageException;
import com.acadelys.aia.infrastructure.storage.ObjectStoragePort;
import com.acadelys.aia.infrastructure.storage.S3Properties;
import com.acadelys.aia.session.application.SessionContentAssembler.CodeExecutionSpec;
import com.acadelys.aia.session.application.SessionRuntimeService;
import com.acadelys.aia.session.application.SessionRuntimeService.CodeRunAuthorization;
import com.acadelys.aia.session.application.SessionRuntimeService.StepAccess;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.ulid.UlidCreator;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Code-run orchestration (architecture doc §14). The session module has
 * already decided WHO may run WHAT ({@link SessionRuntimeService#authorizeCodeRun});
 * this service enforces HOW OFTEN (one in-flight run, cooldown, per-question
 * budget), stages the source in object storage, enqueues the job for the
 * isolated runner and ingests the normalized result.
 *
 * <p>Run creation is deliberately NOT one transaction: the source object and
 * the QUEUED row are committed before the message is published, so the runner
 * can never observe a job whose row or source does not exist yet. A publish
 * failure marks the run SYSTEM_ERROR immediately (candidate-visible, retry
 * allowed). A crashed runner is covered by {@link CodeRunSweeper}.</p>
 */
@Service
public class CodeRunService {

    /** Newest-first history page returned to the candidate. */
    private static final int HISTORY_LIMIT = 10;

    private static final int MAX_OUTPUT_CHARS = 8_000;
    private static final int MAX_MESSAGE_CHARS = 500;
    private static final int MAX_CASE_MESSAGE_CHARS = 1_000;
    private static final int MAX_CASE_NAME_CHARS = 200;
    private static final int MAX_CASES = 100;
    private static final int MAX_EXIT_CLASS_CHARS = 30;

    private static final Logger log = LoggerFactory.getLogger(CodeRunService.class);

    private final SessionRuntimeService sessionRuntime;
    private final CodeRunRepository runRepository;
    private final ObjectStoragePort objectStorage;
    private final S3Properties s3Properties;
    private final RabbitTemplate rabbitTemplate;
    private final ExecutionProperties properties;
    private final ObjectMapper objectMapper;
    private final AuditService auditService;
    private final MeterRegistry meterRegistry;
    private final Clock clock;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public CodeRunService(SessionRuntimeService sessionRuntime, CodeRunRepository runRepository,
            ObjectStoragePort objectStorage, S3Properties s3Properties,
            RabbitTemplate rabbitTemplate, ExecutionProperties properties,
            ObjectMapper objectMapper, AuditService auditService, MeterRegistry meterRegistry,
            Clock clock) {
        this.sessionRuntime = sessionRuntime;
        this.runRepository = runRepository;
        this.objectStorage = objectStorage;
        this.s3Properties = s3Properties;
        this.rabbitTemplate = rabbitTemplate;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.auditService = auditService;
        this.meterRegistry = meterRegistry;
        this.clock = clock;
    }

    // ------------------------------------------------------------------
    // Candidate operations (token already carried the credential)
    // ------------------------------------------------------------------

    /**
     * Authorizes, persists and enqueues one code run. The submitted source
     * is saved as the current answer first (single source of truth), then
     * executed exactly as saved.
     */
    public RunView requestRun(String rawToken, int stepOrder, RunRequest request) {
        CodeRunAuthorization authz = sessionRuntime.authorizeCodeRun(rawToken, stepOrder,
                request.questionId(), request.language(), request.sourceCode());
        if (!properties.supportedLanguages().contains(authz.language())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                    ErrorCodes.EXECUTION_UNAVAILABLE,
                    "Execution for this language is not enabled yet.");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        enforceRunPolicy(authz, now);

        String runId = UlidCreator.getUlid().toString();
        String sourceKey = "runs/" + runId + "/source";
        String codeBucket = s3Properties.buckets().code();
        byte[] sourceBytes = authz.sourceCode().getBytes(StandardCharsets.UTF_8);
        try {
            objectStorage.putObject(codeBucket, sourceKey, sourceBytes,
                    "text/plain; charset=utf-8");
        } catch (ObjectStorageException storageDown) {
            log.error("Source staging failed for run {}", runId, storageDown);
            throw executionUnavailable();
        }

        CodeRun run = CodeRun.queue(runId, authz.orgId(), authz.sessionId(),
                authz.sessionStepId(), authz.questionId(), authz.questionVersionId(),
                authz.answerId(), authz.language(), sourceKey, authz.spec().testBundleRef(),
                sha256Hex(sourceBytes), MDC.get(CorrelationIdFilter.MDC_KEY), now);
        run = runRepository.saveAndFlush(run);

        publishRequest(run, authz.spec(), codeBucket);
        auditService.recordEntityEvent(AuditActions.CODE_RUN_REQUESTED, null, authz.orgId(),
                "CODE_RUN", runId, Map.of("session", authz.sessionPublicId(),
                        "step", stepOrder, "question", authz.questionPublicId(),
                        "language", authz.language()));
        meterRegistry.counter("aia.execution.runs.requested",
                "language", authz.language()).increment();
        return toView(run);
    }

    /** One run of the candidate's own step, or 404 without existence hints. */
    public RunView getRun(String rawToken, int stepOrder, String runId) {
        StepAccess access = sessionRuntime.resolveStepAccess(rawToken, stepOrder, null);
        CodeRun run = runRepository.findByPublicId(runId)
                .filter(candidate -> candidate.getSessionStepId().equals(access.stepId()))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND, "The run does not exist."));
        return toView(run);
    }

    /** Newest-first run history of one question, with the remaining budget. */
    public RunListResponse listRuns(String rawToken, int stepOrder, String questionPublicId) {
        StepAccess access = sessionRuntime.resolveStepAccess(rawToken, stepOrder,
                questionPublicId);
        List<CodeRun> runs = runRepository.findBySessionStepIdAndQuestionIdOrderByIdDesc(
                access.stepId(), access.questionId(), PageRequest.of(0, HISTORY_LIMIT));
        long used = runRepository.countBySessionStepIdAndQuestionId(access.stepId(),
                access.questionId());
        int remaining = (int) Math.max(0, properties.maxRunsPerQuestion() - used);
        return new RunListResponse(runs.stream().map(this::toView).toList(), remaining);
    }

    // ------------------------------------------------------------------
    // Result ingestion (called by the queue consumer)
    // ------------------------------------------------------------------

    /**
     * Applies one runner message: a RUNNING progress marker or the terminal
     * outcome. Idempotent — the conditional update rejects duplicates and
     * late messages after a sweep, which are then acked without effect.
     */
    @Transactional
    public void ingestResult(ExecutionResultV1 result) {
        if (result == null || result.runId() == null || result.runId().isBlank()) {
            log.warn("Discarding execution result without run id.");
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock);
        if ("RUNNING".equals(result.status())) {
            runRepository.markRunning(result.runId(), now);
            return;
        }

        CodeRunStatus status = parseTerminalStatus(result.status());
        String message = status == CodeRunStatus.SYSTEM_ERROR && result.message() == null
                ? "The execution failed for a technical reason. Please run again."
                : truncate(result.message(), MAX_MESSAGE_CHARS);
        int updated = runRepository.finalizeResult(result.runId(), status,
                truncate(result.exitClass(), MAX_EXIT_CLASS_CHARS),
                writeJson(sanitizeCompile(result.compile())),
                writeJson(sanitizeTests(result.tests())),
                truncate(result.logKey(), 400), result.durationMs(), result.memoryKb(),
                message, now);
        if (updated == 0) {
            log.debug("Duplicate or late execution result for run {} ignored.", result.runId());
            return;
        }
        meterRegistry.counter("aia.execution.runs.finished", "status", status.name())
                .increment();
        runRepository.findByPublicId(result.runId()).ifPresent(run ->
                auditService.recordEntityEvent(
                        status == CodeRunStatus.SYSTEM_ERROR
                                ? AuditActions.CODE_RUN_FAILED : AuditActions.CODE_RUN_COMPLETED,
                        null, run.getOrgId(), "CODE_RUN", run.getPublicId(),
                        Map.of("status", status.name(), "language", run.getLanguage())));
    }

    // ------------------------------------------------------------------
    // Policy & mapping
    // ------------------------------------------------------------------

    /** One in-flight run, cooldown between runs, bounded budget (P8 §37). */
    private void enforceRunPolicy(CodeRunAuthorization authz, LocalDateTime now) {
        List<CodeRun> latest = runRepository.findBySessionStepIdAndQuestionIdOrderByIdDesc(
                authz.sessionStepId(), authz.questionId(), PageRequest.of(0, 1));
        if (!latest.isEmpty()) {
            CodeRun previous = latest.get(0);
            if (previous.getStatus().isInFlight()) {
                throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.RUN_IN_PROGRESS,
                        "A run is already executing. Wait for its result.");
            }
            long sinceLast = Duration.between(previous.getCreatedAt(), now).toSeconds();
            if (sinceLast < properties.cooldownSec()) {
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, ErrorCodes.RUN_COOLDOWN,
                        "Please wait a few seconds between runs.");
            }
        }
        long used = runRepository.countBySessionStepIdAndQuestionId(authz.sessionStepId(),
                authz.questionId());
        if (used >= properties.maxRunsPerQuestion()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.RUN_LIMIT_EXCEEDED,
                    "The run limit for this question is reached. You can still submit "
                            + "your current code.");
        }
    }

    private void publishRequest(CodeRun run, CodeExecutionSpec spec, String codeBucket) {
        ExecutionRequestV1 request = new ExecutionRequestV1(ExecutionMessages.VERSION,
                run.getPublicId(), run.getLanguage(), codeBucket, run.getSourceObjectKey(),
                codeBucket, spec.testBundleRef(), clampTime(spec.timeLimitSec()),
                clampMemory(spec.memoryLimitMb()), run.getCorrelationId());
        try {
            rabbitTemplate.convertAndSend(MessagingConventions.EXCHANGE_DIRECT,
                    ExecutionQueuesConfig.REQUEST_QUEUE, request);
        } catch (AmqpException brokerDown) {
            log.error("Publish failed for run {}; marking SYSTEM_ERROR.", run.getPublicId(),
                    brokerDown);
            runRepository.finalizeResult(run.getPublicId(), CodeRunStatus.SYSTEM_ERROR,
                    "SANDBOX_ERROR", null, null, null, null, null,
                    "The execution service is unavailable. Please try again.",
                    LocalDateTime.now(clock));
            throw executionUnavailable();
        }
    }

    /** Question-level limits are clamped to the backend ceilings. */
    private int clampTime(Integer requested) {
        int effective = requested == null ? properties.defaultTimeLimitSec() : requested;
        return Math.min(Math.max(effective, 1), properties.maxTimeLimitSec());
    }

    private int clampMemory(Integer requested) {
        int effective = requested == null ? properties.defaultMemoryLimitMb() : requested;
        return Math.min(Math.max(effective, 16), properties.maxMemoryLimitMb());
    }

    private RunView toView(CodeRun run) {
        return new RunView(run.getPublicId(), run.getStatus().name(),
                run.getStatus().isTerminal(), run.getExitClass(),
                readJson(run.getCompileResultJson(), CompileResult.class),
                readJson(run.getTestResultJson(), TestSummary.class), run.getDurationMs(),
                run.getMessage(), run.getCreatedAt(), run.getStartedAt(), run.getCompletedAt());
    }

    // ------------------------------------------------------------------
    // Sanitization (defense in depth — the runner already redacts)
    // ------------------------------------------------------------------

    private CompileResult sanitizeCompile(CompileResult compile) {
        if (compile == null) {
            return null;
        }
        return new CompileResult(compile.ok(), truncate(compile.output(), MAX_OUTPUT_CHARS));
    }

    private TestSummary sanitizeTests(TestSummary tests) {
        if (tests == null) {
            return null;
        }
        List<TestCaseResult> cases = tests.cases().stream()
                .limit(MAX_CASES)
                .map(testCase -> new TestCaseResult(
                        truncate(testCase.name(), MAX_CASE_NAME_CHARS), testCase.passed(),
                        truncate(testCase.message(), MAX_CASE_MESSAGE_CHARS),
                        testCase.durationMs()))
                .toList();
        return new TestSummary(tests.total(), tests.passed(), tests.failed(),
                tests.hiddenTotal(), tests.hiddenPassed(), cases);
    }

    private CodeRunStatus parseTerminalStatus(String raw) {
        if (raw != null) {
            try {
                CodeRunStatus status = CodeRunStatus.valueOf(raw);
                if (status.isTerminal()) {
                    return status;
                }
            } catch (IllegalArgumentException unknown) {
                // Falls through to SYSTEM_ERROR below.
            }
        }
        log.warn("Unrecognized runner status '{}' mapped to SYSTEM_ERROR.", raw);
        return CodeRunStatus.SYSTEM_ERROR;
    }

    private String writeJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException exception) {
            throw new IllegalStateException("Unserializable execution result", exception);
        }
    }

    private <T> T readJson(String json, Class<T> type) {
        if (json == null) {
            return null;
        }
        try {
            return objectMapper.readValue(json, type);
        } catch (JsonProcessingException exception) {
            log.warn("Unreadable stored execution result; returning null.", exception);
            return null;
        }
    }

    private static String truncate(String value, int maxChars) {
        if (value == null || value.length() <= maxChars) {
            return value;
        }
        return value.substring(0, maxChars);
    }

    private static String sha256Hex(byte[] content) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }

    private static ApiException executionUnavailable() {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, ErrorCodes.EXECUTION_UNAVAILABLE,
                "Code execution is temporarily unavailable. Please try again.");
    }
}
