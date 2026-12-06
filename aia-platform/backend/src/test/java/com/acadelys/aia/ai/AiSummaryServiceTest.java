package com.acadelys.aia.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.acadelys.aia.ai.api.dto.AiDtos;
import com.acadelys.aia.ai.application.AiOutputParser;
import com.acadelys.aia.ai.application.AiSummaryService;
import com.acadelys.aia.ai.application.LlmException;
import com.acadelys.aia.ai.application.LlmPort;
import com.acadelys.aia.ai.infrastructure.LlmProperties;
import com.acadelys.aia.candidate.domain.Application;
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
import com.acadelys.aia.session.domain.AssessmentSession;
import com.acadelys.aia.workspace.application.DecisionService;
import com.acadelys.aia.workspace.application.WorkspaceQueryService;
import com.acadelys.aia.workspace.api.dto.WorkspaceDtos;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * AI summary orchestration (P12). Two guarantees under test:
 * <ol>
 *   <li>Privacy minimization — the prompt carries deterministic numbers and
 *       the job context only; candidate PII never leaves the backend.</li>
 *   <li>Graceful degradation — any LLM failure maps to a clean API error and
 *       an audit entry; deterministic data is never touched.</li>
 * </ol>
 */
class AiSummaryServiceTest {

    private static final LlmProperties PROPERTIES = new LlmProperties(true, "key",
            "llama-3.3-70b-versatile", "https://api.groq.com/openai/v1",
            5000, 25000, 1200, 0.2);

    private final ApplicationScoreResolver scoreResolver = mock(ApplicationScoreResolver.class);
    private final ScoreViewAssembler scoreViewAssembler = mock(ScoreViewAssembler.class);
    private final WorkspaceQueryService workspaceQueryService = mock(WorkspaceQueryService.class);
    private final DecisionService decisionService = mock(DecisionService.class);
    private final RateLimiterService rateLimiter = mock(RateLimiterService.class);
    private final CurrentContext currentContext = mock(CurrentContext.class);
    private final AuditService auditService = mock(AuditService.class);

    private String capturedSystemPrompt;
    private String capturedUserPrompt;
    private LlmException toThrow;

    private final LlmPort fakePort = (feature, systemPrompt, userPrompt) -> {
        capturedSystemPrompt = systemPrompt;
        capturedUserPrompt = userPrompt;
        if (toThrow != null) {
            throw toThrow;
        }
        return "{\"strengths\": [\"Strong Java\"], \"weaknesses\": [\"SQL\"],"
                + " \"attentionAreas\": [\"Review pending\"], \"narrative\": \"Solid.\"}";
    };

    private AiSummaryService service;

    @BeforeEach
    void setUp() {
        toThrow = null;
        service = new AiSummaryService(fakePort, PROPERTIES,
                new AiOutputParser(new ObjectMapper()), scoreResolver, scoreViewAssembler,
                workspaceQueryService, decisionService, rateLimiter, currentContext,
                auditService);

        AuthenticatedUser user = mock(AuthenticatedUser.class);
        when(user.id()).thenReturn(7L);
        when(currentContext.requireUser()).thenReturn(user);

        ScoringTarget target =
                new ScoringTarget(42L, mock(Application.class), mock(AssessmentSession.class));
        when(scoreResolver.resolve("app-1")).thenReturn(target);

        when(scoreViewAssembler.scoreView(target)).thenReturn(new ScoreDtos.ScoreView(
                "COMPLETED", "res-1", "COMPLETED", 1, "MAYBE", null,
                new ScoreDtos.TotalsView(new BigDecimal("20.00"), new BigDecimal("30.00"),
                        new BigDecimal("66.67"), new BigDecimal("100.00")),
                new ScoreDtos.ThresholdsView(new BigDecimal("80"), new BigDecimal("50")),
                List.of(),
                List.of(new ScoreDtos.SkillView("sk-1", "java", "Java", new BigDecimal("90.00"),
                        new BigDecimal("1"), new BigDecimal("9.00"), new BigDecimal("100.00"), 1)),
                List.of(new ScoreDtos.QuestionScoreView("q-1", 1, 1, "Step", "Streams in Java",
                        "QCM", 3, "SCORED", "QCM_AUTO", new BigDecimal("10"),
                        new BigDecimal("10"), new BigDecimal("100.00"), List.of("Java"), 1)),
                List.of(), LocalDateTime.now()));

        when(workspaceQueryService.workspace("app-1")).thenReturn(new WorkspaceDtos.WorkspaceView(
                "app-1", "IN_REVIEW", "RECRUITER", LocalDateTime.now(), LocalDateTime.now(),
                new WorkspaceDtos.CandidateInfo("cand-1", "Jeanne Dupont",
                        "jeanne.dupont@example.com", "0612345678"),
                new WorkspaceDtos.JobInfo("job-1", "Backend Engineer", "SENIOR"),
                null, null, null, null, 0));
        when(decisionService.history("app-1")).thenReturn(List.of());
    }

    @Test
    void summaryIsMappedWithProvenance() {
        AiDtos.AiSummaryView view = service.summary("app-1");
        assertThat(view.strengths()).containsExactly("Strong Java");
        assertThat(view.narrative()).isEqualTo("Solid.");
        assertThat(view.provenance().feature()).isEqualTo("ai-summary");
        assertThat(view.provenance().model()).isEqualTo("llama-3.3-70b-versatile");
        assertThat(view.provenance().generatedAt()).isNotNull();
    }

    @Test
    void promptCarriesDeterministicFacts() {
        service.summary("app-1");
        assertThat(capturedUserPrompt)
                .contains("Backend Engineer")
                .contains("66.67")
                .contains("Java")
                .contains("90.00")
                .contains("MAYBE");
        assertThat(capturedSystemPrompt).contains("NEVER invent, modify or recompute numbers");
    }

    @Test
    void promptNeverContainsCandidatePii() {
        service.summary("app-1");
        assertThat(capturedUserPrompt)
                .doesNotContain("Jeanne")
                .doesNotContain("Dupont")
                .doesNotContain("jeanne.dupont@example.com")
                .doesNotContain("0612345678");
    }

    @Test
    void successIsAuditedWithMetadataOnly() {
        service.summary("app-1");
        verify(auditService).recordEntityEvent(eq(AuditActions.AI_SUMMARY_GENERATED), eq(7L),
                eq(42L), eq("APPLICATION"), eq("app-1"), anyMap());
    }

    @Test
    void disabledLayerDegradesGracefully() {
        toThrow = new LlmException(LlmException.Kind.DISABLED, "disabled");
        assertThatThrownBy(() -> service.summary("app-1"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatus())
                .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        verify(auditService).recordEntityEvent(eq(AuditActions.AI_ASSIST_FAILED), eq(7L),
                eq(42L), eq("APPLICATION"), eq("app-1"), anyMap());
    }

    @Test
    void invalidOutputIsRejectedAndAudited() {
        toThrow = new LlmException(LlmException.Kind.INVALID_OUTPUT, "bad json");
        assertThatThrownBy(() -> service.summary("app-1"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getStatus())
                .isEqualTo(HttpStatus.BAD_GATEWAY);
        verify(auditService).recordEntityEvent(eq(AuditActions.AI_ASSIST_FAILED), eq(7L),
                eq(42L), anyString(), anyString(), anyMap());
    }

    @Test
    void noDeterministicResultsIsAConflict() {
        when(scoreViewAssembler.scoreView(any())).thenReturn(new ScoreDtos.ScoreView(
                "NOT_STARTED", null, "READY", null, null, null, null, null,
                List.of(), List.of(), List.of(), List.of(), null));
        assertThatThrownBy(() -> service.summary("app-1"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getCode())
                .isEqualTo(ErrorCodes.AI_NOT_APPLICABLE);
    }
}
