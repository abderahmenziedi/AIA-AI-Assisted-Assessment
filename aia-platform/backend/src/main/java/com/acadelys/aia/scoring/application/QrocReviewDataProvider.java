package com.acadelys.aia.scoring.application;

import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.question.application.QuestionJsonCodec;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.question.domain.QuestionVersion;
import com.acadelys.aia.question.infrastructure.QuestionRepository;
import com.acadelys.aia.question.infrastructure.QuestionVersionRepository;
import com.acadelys.aia.scoring.application.ApplicationScoreResolver.ScoringTarget;
import com.acadelys.aia.scoring.domain.QuestionEvaluationStatus;
import com.acadelys.aia.scoring.domain.QuestionScore;
import com.acadelys.aia.scoring.domain.ScoreResult;
import com.acadelys.aia.scoring.infrastructure.QuestionScoreRepository;
import com.acadelys.aia.scoring.infrastructure.ScoreResultRepository;
import com.acadelys.aia.session.application.SessionJsonCodec;
import com.acadelys.aia.session.domain.Answer;
import com.acadelys.aia.session.infrastructure.AnswerRepository;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Minimal, reviewer-only read of one QROC answer awaiting manual review
 * (phase P12). This is the ONLY scoring-side door the AI assistance layer
 * may use: it returns exactly the evidence needed for a semantic suggestion
 * (statement, expected answer, candidate answer) and nothing else. The
 * deterministic matcher stays authoritative — this data feeds an advisory
 * suggestion, never a score.
 */
@Component
public class QrocReviewDataProvider {

    /** The minimum evidence necessary for an AI-assisted QROC review. */
    public record QrocReviewData(String questionPublicId, String title, String statement,
            String expectedAnswer, List<String> acceptedAnswers, boolean caseSensitive,
            String candidateAnswer) {
        public QrocReviewData {
            acceptedAnswers = List.copyOf(acceptedAnswers);
        }
    }

    private final ScoreResultRepository resultRepository;
    private final QuestionScoreRepository questionScoreRepository;
    private final QuestionRepository questionRepository;
    private final QuestionVersionRepository versionRepository;
    private final AnswerRepository answerRepository;
    private final QuestionJsonCodec questionJson;
    private final SessionJsonCodec sessionJson;

    public QrocReviewDataProvider(ScoreResultRepository resultRepository,
            QuestionScoreRepository questionScoreRepository,
            QuestionRepository questionRepository,
            QuestionVersionRepository versionRepository, AnswerRepository answerRepository,
            QuestionJsonCodec questionJson, SessionJsonCodec sessionJson) {
        this.resultRepository = resultRepository;
        this.questionScoreRepository = questionScoreRepository;
        this.questionRepository = questionRepository;
        this.versionRepository = versionRepository;
        this.answerRepository = answerRepository;
        this.questionJson = questionJson;
        this.sessionJson = sessionJson;
    }

    /**
     * The review evidence of one QROC question of the application's CURRENT
     * score result. Fails with 404 when the application/question does not
     * exist in the caller's organization, and with 409 AI_NOT_APPLICABLE
     * unless the question is a QROC answer awaiting manual review.
     */
    @Transactional(readOnly = true)
    public QrocReviewData reviewData(ScoringTarget target, String questionPublicId) {
        ScoreResult current = resultRepository
                .findFirstBySessionIdOrderByIdDesc(target.session().getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.SCORE_NOT_FOUND,
                        "No score has been calculated for this application yet."));

        List<QuestionScore> scores =
                questionScoreRepository.findByScoreResultIdOrderByIdAsc(current.getId());
        QuestionScore score = null;
        Question question = null;
        for (QuestionScore candidate : scores) {
            Question joined = questionRepository.findById(candidate.getQuestionId()).orElse(null);
            if (joined != null && joined.getPublicId().equals(questionPublicId)) {
                score = candidate;
                question = joined;
                break;
            }
        }
        if (score == null || question == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                    "The question does not exist in this application's score.");
        }
        if (question.getType() != QuestionType.QROC
                || score.getEvaluationStatus() != QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.AI_NOT_APPLICABLE,
                    "AI review assistance only applies to a free-text answer awaiting "
                            + "manual review.");
        }

        QuestionVersion version = versionRepository.findById(score.getQuestionVersionId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND, "The question version is missing."));
        QuestionJsonCodec.QrocAnswerKeyDoc key =
                questionJson.readQrocAnswerKey(version.getAnswerKeyJson());

        String candidateAnswer = null;
        if (score.getAnswerId() != null) {
            Answer answer = answerRepository.findById(score.getAnswerId()).orElse(null);
            if (answer != null) {
                JsonNode payload = sessionJson.readPayload(answer.getPayloadJson());
                candidateAnswer = payload == null ? null : payload.path("text").asText(null);
            }
        }
        if (candidateAnswer == null || candidateAnswer.isBlank()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.AI_NOT_APPLICABLE,
                    "There is no candidate answer to analyze.");
        }

        return new QrocReviewData(question.getPublicId(), version.getTitle(),
                version.getStatement(), key.expectedAnswer(), key.acceptedAnswers(),
                key.caseSensitive(), candidateAnswer);
    }
}
