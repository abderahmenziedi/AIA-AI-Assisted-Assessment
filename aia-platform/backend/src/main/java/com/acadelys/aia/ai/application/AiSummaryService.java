package com.acadelys.aia.ai.application;

import com.acadelys.aia.ai.api.dto.AiDtos;
import com.acadelys.aia.ai.infrastructure.LlmProperties;
import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.infrastructure.ratelimit.RateLimiterService;
import com.acadelys.aia.scoring.application.ApplicationScoreResolver;
import com.acadelys.aia.scoring.application.ApplicationScoreResolver.ScoringTarget;
import com.acadelys.aia.scoring.application.ScoreViewAssembler;
import com.acadelys.aia.scoring.api.dto.ScoreDtos;
import com.acadelys.aia.workspace.application.DecisionService;
import com.acadelys.aia.workspace.application.WorkspaceQueryService;
import com.acadelys.aia.workspace.api.dto.WorkspaceDtos;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * AI-assisted candidate summary (phase P12, use cases 1/4/5): turns the
 * PERSISTED, deterministic evaluation of one application into a concise
 * structured reading aid (strengths, weaknesses, attention areas, narrative).
 *
 * <p>Hard rules enforced here:</p>
 * <ul>
 *   <li>The prompt carries deterministic numbers only — the model is
 *       forbidden from inventing or altering them, and the response never
 *       feeds back into scoring.</li>
 *   <li>Privacy minimization: no candidate name, email, phone, answers,
 *       notes or decision reasons are ever sent — the candidate is referred
 *       to as "the candidate".</li>
 *   <li>Tenant isolation is resolved BEFORE the prompt is built (the same
 *       gate as every scoring endpoint).</li>
 *   <li>Output is schema-validated and sanitized; anything else fails
 *       closed with a graceful error.</li>
 *   <li>Every call is audited (feature, model, outcome — never prompts).</li>
 * </ul>
 */
@Service
public class AiSummaryService {

    static final String FEATURE = "ai-summary";

    private static final String SYSTEM_PROMPT = """
            You are an assistant inside a technical hiring platform. You receive \
            the DETERMINISTIC evaluation results of one candidate as structured \
            facts, and you write a concise reading aid for the recruiter.
            Strict rules:
            - Respond with ONE JSON object only, with exactly these fields:
              "strengths" (array of short strings), "weaknesses" (array of short \
              strings), "attentionAreas" (array of short strings), "narrative" \
              (one paragraph of at most 120 words).
            - NEVER invent, modify or recompute numbers. You may only repeat the \
              numbers given to you. Every claim must trace back to the facts.
            - Refer to the person as "the candidate" — never invent a name.
            - Write in the same language as the job title when possible, \
              otherwise in English.
            - No markdown, no headings, no extra keys.""";

    private final LlmPort llm;
    private final LlmProperties properties;
    private final AiOutputParser parser;
    private final ApplicationScoreResolver scoreResolver;
    private final ScoreViewAssembler scoreViewAssembler;
    private final WorkspaceQueryService workspaceQueryService;
    private final DecisionService decisionService;
    private final RateLimiterService rateLimiter;
    private final CurrentContext currentContext;
    private final AuditService auditService;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public AiSummaryService(LlmPort llm, LlmProperties properties, AiOutputParser parser,
            ApplicationScoreResolver scoreResolver, ScoreViewAssembler scoreViewAssembler,
            WorkspaceQueryService workspaceQueryService, DecisionService decisionService,
            RateLimiterService rateLimiter, CurrentContext currentContext,
            AuditService auditService) {
        this.llm = llm;
        this.properties = properties;
        this.parser = parser;
        this.scoreResolver = scoreResolver;
        this.scoreViewAssembler = scoreViewAssembler;
        this.workspaceQueryService = workspaceQueryService;
        this.decisionService = decisionService;
        this.rateLimiter = rateLimiter;
        this.currentContext = currentContext;
        this.auditService = auditService;
    }

    /** Generates the AI-assisted summary of one application's current results. */
    public AiDtos.AiSummaryView summary(String applicationPublicId) {
        AuthenticatedUser user = currentContext.requireUser();
        rateLimiter.consume("ai", String.valueOf(user.id()), rateLimiter.aiAssistUserRule());

        // Tenant isolation gate — identical to every scoring endpoint.
        ScoringTarget target = scoreResolver.resolve(applicationPublicId);
        ScoreDtos.ScoreView score = scoreViewAssembler.scoreView(target);
        if (score.totals() == null || "NOT_STARTED".equals(score.state())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.AI_NOT_APPLICABLE,
                    "There are no deterministic results to summarize yet.");
        }
        WorkspaceDtos.WorkspaceView workspace = workspaceQueryService.workspace(applicationPublicId);
        List<WorkspaceDtos.DecisionView> decisions = decisionService.history(applicationPublicId);

        String userPrompt = buildPrompt(workspace, score, decisions);
        long started = System.nanoTime();
        try {
            String raw = llm.completeJson(FEATURE, SYSTEM_PROMPT, userPrompt);
            AiOutputParser.SummaryDoc doc = parser.parseSummary(raw);
            long latencyMs = (System.nanoTime() - started) / 1_000_000;
            auditService.recordEntityEvent(AuditActions.AI_SUMMARY_GENERATED, user.id(),
                    target.orgId(), "APPLICATION", applicationPublicId,
                    Map.of("feature", FEATURE, "model", properties.model(),
                            "latencyMs", latencyMs, "outcome", "SUCCESS"));
            return new AiDtos.AiSummaryView(
                    new AiDtos.ProvenanceView(FEATURE, properties.model(), LocalDateTime.now()),
                    doc.strengths(), doc.weaknesses(), doc.attentionAreas(), doc.narrative());
        } catch (LlmException exception) {
            auditService.recordEntityEvent(AuditActions.AI_ASSIST_FAILED, user.id(),
                    target.orgId(), "APPLICATION", applicationPublicId,
                    Map.of("feature", FEATURE, "model", properties.model(),
                            "outcome", exception.kind().name()));
            throw toApiException(exception, "summary");
        }
    }

    /**
     * Deterministic facts only. Deliberately excluded: candidate identity
     * (name/email/phone), answers, code, notes, decision reasons, org id.
     */
    private String buildPrompt(WorkspaceDtos.WorkspaceView workspace,
            ScoreDtos.ScoreView score, List<WorkspaceDtos.DecisionView> decisions) {
        StringBuilder prompt = new StringBuilder(1200);
        prompt.append("Deterministic evaluation facts for one candidate.\n");
        prompt.append("Job: ").append(workspace.job().title());
        if (workspace.job().seniority() != null) {
            prompt.append(" (").append(workspace.job().seniority()).append(')');
        }
        prompt.append('\n');
        prompt.append("Score state: ").append(score.state()).append("; total: ")
                .append(score.totals().percent() == null
                        ? "pending manual review" : score.totals().percent() + "%")
                .append(" (evaluated coverage: ").append(score.totals().evaluatedPercent())
                .append("%)\n");
        if (score.thresholds() != null) {
            prompt.append("Verdict thresholds: HIRE >= ").append(score.thresholds().hire())
                    .append("%, MAYBE >= ").append(score.thresholds().maybe()).append("%\n");
        }
        if (score.verdict() != null) {
            prompt.append("Deterministic verdict: ").append(score.verdict()).append('\n');
        }
        if (score.override() != null) {
            prompt.append("The verdict was manually overridden from ")
                    .append(score.override().originalVerdict()).append(" to ")
                    .append(score.override().verdict()).append(" by a reviewer.\n");
        }
        if (score.skills() != null && !score.skills().isEmpty()) {
            prompt.append("Skill breakdown:\n");
            for (ScoreDtos.SkillView skill : score.skills()) {
                prompt.append("- ").append(skill.name()).append(": ")
                        .append(skill.percent() == null ? "not evaluated"
                                : skill.percent() + "%")
                        .append(" (weight ").append(skill.weight())
                        .append(", questions: ").append(skill.questionCount()).append(")\n");
            }
        }
        if (score.questions() != null && !score.questions().isEmpty()) {
            prompt.append("Questions:\n");
            for (ScoreDtos.QuestionScoreView question : score.questions()) {
                prompt.append("- \"").append(question.title()).append("\" (")
                        .append(question.type()).append(", difficulty ")
                        .append(question.difficulty()).append("/5): ")
                        .append(question.status());
                if (question.percent() != null) {
                    prompt.append(" at ").append(question.percent()).append('%');
                }
                prompt.append('\n');
            }
        }
        if (!decisions.isEmpty()) {
            prompt.append("Current recruiter decision: ").append(decisions.get(0).decision())
                    .append('\n');
        }
        prompt.append("Write the structured reading aid now.");
        return prompt.toString();
    }

    /**
     * Maps LLM failures to graceful API errors (B5 shares the mapping for
     * variant generation). Package-visible so sibling services in the AI
     * module can reuse the exact same envelope.
     */
    static ApiException toApiException(LlmException exception, String artifact) {
        return switch (exception.kind()) {
            case DISABLED -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCodes.AI_DISABLED, "AI assistance is disabled. The deterministic "
                            + "evaluation remains available.");
            case INVALID_OUTPUT -> new ApiException(HttpStatus.BAD_GATEWAY,
                    ErrorCodes.AI_OUTPUT_INVALID, "The AI " + artifact + " could not be "
                            + "validated and was discarded. The deterministic evaluation "
                            + "remains available.");
            default -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    ErrorCodes.AI_UNAVAILABLE, "AI " + artifact + " unavailable. The "
                            + "deterministic evaluation remains available.");
        };
    }
}
