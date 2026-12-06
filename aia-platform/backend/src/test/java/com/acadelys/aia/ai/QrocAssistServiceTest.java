package com.acadelys.aia.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.acadelys.aia.ai.api.dto.AiDtos;
import com.acadelys.aia.ai.application.AiOutputParser;
import com.acadelys.aia.ai.application.LlmPort;
import com.acadelys.aia.ai.application.QrocAssistService;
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
import com.acadelys.aia.scoring.application.QrocReviewDataProvider;
import com.acadelys.aia.scoring.application.QrocReviewDataProvider.QrocReviewData;
import com.acadelys.aia.session.domain.AssessmentSession;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

/**
 * QROC review assistance (P12): the suggestion is strictly advisory. The
 * deterministic matcher stays authoritative — when a question is not a QROC
 * answer awaiting manual review, the LLM is never even called.
 */
class QrocAssistServiceTest {

    private static final LlmProperties PROPERTIES = new LlmProperties(true, "key",
            "llama-3.3-70b-versatile", "https://api.groq.com/openai/v1",
            5000, 25000, 1200, 0.2);

    private final ApplicationScoreResolver scoreResolver = mock(ApplicationScoreResolver.class);
    private final QrocReviewDataProvider reviewDataProvider = mock(QrocReviewDataProvider.class);
    private final RateLimiterService rateLimiter = mock(RateLimiterService.class);
    private final CurrentContext currentContext = mock(CurrentContext.class);
    private final AuditService auditService = mock(AuditService.class);

    private final AtomicInteger llmCalls = new AtomicInteger();
    private String capturedUserPrompt;

    private final LlmPort fakePort = (feature, systemPrompt, userPrompt) -> {
        llmCalls.incrementAndGet();
        capturedUserPrompt = userPrompt;
        return "{\"similarity\": \"UNCERTAIN\", \"rationale\": \"Partially overlapping.\","
                + " \"reviewerFocus\": \"Check the normalization nuance.\"}";
    };

    private QrocAssistService service;
    private ScoringTarget target;

    @BeforeEach
    void setUp() {
        service = new QrocAssistService(fakePort, PROPERTIES,
                new AiOutputParser(new ObjectMapper()), scoreResolver, reviewDataProvider,
                rateLimiter, currentContext, auditService);

        AuthenticatedUser user = mock(AuthenticatedUser.class);
        when(user.id()).thenReturn(7L);
        when(currentContext.requireUser()).thenReturn(user);

        target = new ScoringTarget(42L, mock(Application.class), mock(AssessmentSession.class));
        when(scoreResolver.resolveScorable("app-1")).thenReturn(target);
    }

    @Test
    void suggestionIsMappedWithProvenanceAndAudited() {
        when(reviewDataProvider.reviewData(target, "q-1")).thenReturn(new QrocReviewData(
                "q-1", "HTTP methods", "Explain idempotency.",
                "Safe methods do not modify state", List.of(), false,
                "Idempotent methods can be repeated without side effects"));
        AiDtos.QrocAssistView view = service.assist("app-1", "q-1");
        assertThat(view.similarity()).isEqualTo("UNCERTAIN");
        assertThat(view.rationale()).isEqualTo("Partially overlapping.");
        assertThat(view.reviewerFocus()).isEqualTo("Check the normalization nuance.");
        assertThat(view.provenance().feature()).isEqualTo("ai-qroc-assist");
        verify(auditService).recordEntityEvent(eq(AuditActions.AI_QROC_ASSIST_GENERATED),
                eq(7L), eq(42L), eq("APPLICATION"), eq("app-1"), anyMap());
    }

    @Test
    void promptCarriesOnlyTheMinimumEvidence() {
        when(reviewDataProvider.reviewData(target, "q-1")).thenReturn(new QrocReviewData(
                "q-1", "HTTP methods", "Explain idempotency.",
                "Safe methods do not modify state", List.of("GET is safe"), false,
                "Idempotent methods can be repeated"));
        service.assist("app-1", "q-1");
        assertThat(capturedUserPrompt)
                .contains("Explain idempotency.")
                .contains("Safe methods do not modify state")
                .contains("Idempotent methods can be repeated");
    }

    @Test
    void nonReviewableQuestionNeverReachesTheLlm() {
        when(reviewDataProvider.reviewData(target, "q-9")).thenThrow(
                new ApiException(HttpStatus.CONFLICT, ErrorCodes.AI_NOT_APPLICABLE,
                        "Not awaiting review."));
        assertThatThrownBy(() -> service.assist("app-1", "q-9"))
                .isInstanceOf(ApiException.class)
                .extracting(e -> ((ApiException) e).getCode())
                .isEqualTo(ErrorCodes.AI_NOT_APPLICABLE);
        assertThat(llmCalls.get()).isZero();
        verifyNoInteractions(auditService);
    }
}
