package com.acadelys.aia.ai.application;

import com.acadelys.aia.ai.api.dto.AiDtos;
import com.acadelys.aia.ai.infrastructure.LlmProperties;
import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.infrastructure.ratelimit.RateLimiterService;
import com.acadelys.aia.scoring.application.ApplicationScoreResolver;
import com.acadelys.aia.scoring.application.ApplicationScoreResolver.ScoringTarget;
import com.acadelys.aia.scoring.application.QrocReviewDataProvider;
import com.acadelys.aia.scoring.application.QrocReviewDataProvider.QrocReviewData;
import java.time.LocalDateTime;
import java.util.Map;
import org.springframework.stereotype.Service;

/**
 * AI-assisted QROC review suggestion (phase P12, use case 2). For a free-text
 * answer that the DETERMINISTIC matcher routed to manual review, the model
 * provides a semantic similarity suggestion and a reviewer focus.
 *
 * <p>Boundaries: the suggestion is advisory only — it never mutates the
 * answer, the question score or the verdict, and an uncertain case remains
 * {@code MANUAL_REVIEW_REQUIRED} until a human resolves the rubric. The
 * prompt carries the minimum evidence necessary (statement, expected answer,
 * candidate answer) and nothing else.</p>
 */
@Service
public class QrocAssistService {

    static final String FEATURE = "ai-qroc-assist";

    private static final String SYSTEM_PROMPT = """
            You are assisting a human reviewer of a technical hiring platform. \
            A candidate's free-text answer did NOT match the deterministic \
            answer key, so it awaits manual review. Compare the candidate's \
            answer with the expected answer semantically.
            Strict rules:
            - Respond with ONE JSON object only, with exactly these fields:
              "similarity" (exactly one of "LIKELY_CORRECT", "LIKELY_INCORRECT", \
              "UNCERTAIN"), "rationale" (at most 80 words, why the answer does \
              or does not convey the expected meaning), "reviewerFocus" (at most \
              60 words, what the human reviewer should verify).
            - You are ADVISORY ONLY: you never decide correctness. When in \
              doubt, answer "UNCERTAIN".
            - Never quote personal data; refer to "the candidate".
            - No markdown, no extra keys.""";

    private final LlmPort llm;
    private final LlmProperties properties;
    private final AiOutputParser parser;
    private final ApplicationScoreResolver scoreResolver;
    private final QrocReviewDataProvider reviewDataProvider;
    private final RateLimiterService rateLimiter;
    private final CurrentContext currentContext;
    private final AuditService auditService;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public QrocAssistService(LlmPort llm, LlmProperties properties, AiOutputParser parser,
            ApplicationScoreResolver scoreResolver, QrocReviewDataProvider reviewDataProvider,
            RateLimiterService rateLimiter, CurrentContext currentContext,
            AuditService auditService) {
        this.llm = llm;
        this.properties = properties;
        this.parser = parser;
        this.scoreResolver = scoreResolver;
        this.reviewDataProvider = reviewDataProvider;
        this.rateLimiter = rateLimiter;
        this.currentContext = currentContext;
        this.auditService = auditService;
    }

    /** Generates the advisory suggestion for one QROC answer awaiting review. */
    public AiDtos.QrocAssistView assist(String applicationPublicId, String questionPublicId) {
        AuthenticatedUser user = currentContext.requireUser();
        rateLimiter.consume("ai", String.valueOf(user.id()), rateLimiter.aiAssistUserRule());

        // Tenant gate + frozen-evidence requirement, identical to scoring.
        ScoringTarget target = scoreResolver.resolveScorable(applicationPublicId);
        QrocReviewData data = reviewDataProvider.reviewData(target, questionPublicId);

        String userPrompt = buildPrompt(data);
        try {
            String raw = llm.completeJson(FEATURE, SYSTEM_PROMPT, userPrompt);
            AiOutputParser.QrocAssistDoc doc = parser.parseQrocAssist(raw);
            auditService.recordEntityEvent(AuditActions.AI_QROC_ASSIST_GENERATED, user.id(),
                    target.orgId(), "APPLICATION", applicationPublicId,
                    Map.of("feature", FEATURE, "model", properties.model(),
                            "questionId", questionPublicId, "outcome", "SUCCESS"));
            return new AiDtos.QrocAssistView(
                    new AiDtos.ProvenanceView(FEATURE, properties.model(), LocalDateTime.now()),
                    doc.similarity().name(), doc.rationale(), doc.reviewerFocus());
        } catch (LlmException exception) {
            auditService.recordEntityEvent(AuditActions.AI_ASSIST_FAILED, user.id(),
                    target.orgId(), "APPLICATION", applicationPublicId,
                    Map.of("feature", FEATURE, "model", properties.model(),
                            "questionId", questionPublicId, "outcome", exception.kind().name()));
            throw AiSummaryService.toApiException(exception, "review suggestion");
        }
    }

    private String buildPrompt(QrocReviewData data) {
        StringBuilder prompt = new StringBuilder(900);
        prompt.append("Question: \"").append(data.title()).append("\"\n");
        prompt.append("Statement: ").append(data.statement()).append('\n');
        prompt.append("Expected answer: ").append(
                data.expectedAnswer() == null ? "(none provided)" : data.expectedAnswer())
                .append('\n');
        if (!data.acceptedAnswers().isEmpty()) {
            prompt.append("Accepted alternatives: ")
                    .append(String.join(" | ", data.acceptedAnswers())).append('\n');
        }
        prompt.append("Candidate's answer: ").append(data.candidateAnswer()).append('\n');
        prompt.append("Provide the semantic review suggestion now.");
        return prompt.toString();
    }
}
