package com.acadelys.aia.workspace.application;

import com.acadelys.aia.candidate.application.ApplicationService;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.ApplicationStatus;
import com.acadelys.aia.candidate.domain.Candidate;
import com.acadelys.aia.candidate.domain.Invitation;
import com.acadelys.aia.candidate.infrastructure.CandidateRepository;
import com.acadelys.aia.candidate.infrastructure.InvitationRepository;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.web.PageResponse;
import com.acadelys.aia.job.application.JobService;
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.infrastructure.JobRepository;
import com.acadelys.aia.scoring.domain.QuestionEvaluationStatus;
import com.acadelys.aia.scoring.domain.ScoreOverride;
import com.acadelys.aia.scoring.domain.ScoreResult;
import com.acadelys.aia.scoring.domain.SkillScore;
import com.acadelys.aia.scoring.infrastructure.QuestionScoreRepository;
import com.acadelys.aia.scoring.infrastructure.ScoreOverrideRepository;
import com.acadelys.aia.scoring.infrastructure.ScoreResultRepository;
import com.acadelys.aia.scoring.infrastructure.SkillScoreRepository;
import com.acadelys.aia.session.domain.AssessmentSession;
import com.acadelys.aia.session.domain.SessionStep;
import com.acadelys.aia.session.infrastructure.AssessmentSessionRepository;
import com.acadelys.aia.session.infrastructure.SessionStepRepository;
import com.acadelys.aia.workspace.api.dto.WorkspaceDtos;
import com.acadelys.aia.workspace.infrastructure.ApplicationNoteRepository;
import com.acadelys.aia.workspace.infrastructure.JobApplicationSearchRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-side assembly of the candidate workspace (P10). Pure composition
 * over the existing P6–P9 records: application + candidate + job +
 * invitation + assessment progress + compact score state + decision
 * availability, plus the enriched job application list. No score is ever
 * computed here — every number comes from an immutable P9 result row.
 */
@Service
public class WorkspaceQueryService {

    private static final Set<String> ASSESSMENT_FILTERS =
            Set.of("NONE", "READY", "IN_PROGRESS", "COMPLETED", "EXPIRED");
    private static final Set<String> DECISION_FILTERS =
            Set.of("NONE", "HIRE", "MAYBE", "NO_HIRE");
    private static final Set<String> LIST_SORTS = Set.of("createdAt", "candidateName",
            "lastActivity", "completedAt", "score", "reviewFirst");
    private static final int MAX_PAGE_SIZE = 100;

    private final ApplicationService applicationService;
    private final CandidateRepository candidateRepository;
    private final InvitationRepository invitationRepository;
    private final JobRepository jobRepository;
    private final JobService jobService;
    private final AssessmentSessionRepository sessionRepository;
    private final SessionStepRepository stepRepository;
    private final ScoreResultRepository scoreResultRepository;
    private final SkillScoreRepository skillScoreRepository;
    private final QuestionScoreRepository questionScoreRepository;
    private final ScoreOverrideRepository scoreOverrideRepository;
    private final ApplicationNoteRepository noteRepository;
    private final JobApplicationSearchRepository searchRepository;
    private final DecisionService decisionService;
    private final CurrentContext currentContext;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public WorkspaceQueryService(ApplicationService applicationService,
            CandidateRepository candidateRepository, InvitationRepository invitationRepository,
            JobRepository jobRepository, JobService jobService,
            AssessmentSessionRepository sessionRepository, SessionStepRepository stepRepository,
            ScoreResultRepository scoreResultRepository, SkillScoreRepository skillScoreRepository,
            QuestionScoreRepository questionScoreRepository,
            ScoreOverrideRepository scoreOverrideRepository,
            ApplicationNoteRepository noteRepository,
            JobApplicationSearchRepository searchRepository, DecisionService decisionService,
            CurrentContext currentContext) {
        this.applicationService = applicationService;
        this.candidateRepository = candidateRepository;
        this.invitationRepository = invitationRepository;
        this.jobRepository = jobRepository;
        this.jobService = jobService;
        this.sessionRepository = sessionRepository;
        this.stepRepository = stepRepository;
        this.scoreResultRepository = scoreResultRepository;
        this.skillScoreRepository = skillScoreRepository;
        this.questionScoreRepository = questionScoreRepository;
        this.scoreOverrideRepository = scoreOverrideRepository;
        this.noteRepository = noteRepository;
        this.searchRepository = searchRepository;
        this.decisionService = decisionService;
        this.currentContext = currentContext;
    }

    // ------------------------------------------------------------------
    // Workspace view
    // ------------------------------------------------------------------

    /** The complete workspace read of one application. */
    @Transactional(readOnly = true)
    public WorkspaceDtos.WorkspaceView workspace(String applicationPublicId) {
        Application application = applicationService.requireApplication(applicationPublicId);
        Candidate candidate = candidateRepository.findById(application.getCandidateId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND, "The candidate no longer exists."));
        Job job = jobRepository.findById(application.getJobId()).orElseThrow(
                () -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "The job no longer exists."));

        AssessmentSession session =
                sessionRepository.findByApplicationId(application.getId()).orElse(null);

        return new WorkspaceDtos.WorkspaceView(
                application.getPublicId(),
                application.getStatus().name(),
                application.getSource().name(),
                application.getCreatedAt(),
                application.getUpdatedAt(),
                new WorkspaceDtos.CandidateInfo(candidate.getPublicId(), candidate.getFullName(),
                        candidate.getEmail(), candidate.getPhone()),
                new WorkspaceDtos.JobInfo(job.getPublicId(), job.getTitle(),
                        job.getSeniorityLevel() == null ? null : job.getSeniorityLevel().name()),
                invitationInfo(application),
                assessmentInfo(session),
                scoreSummary(session, application),
                decisionService.state(application),
                noteRepository.countByApplicationId(application.getId()));
    }

    private WorkspaceDtos.InvitationInfo invitationInfo(Application application) {
        Invitation invitation = invitationRepository
                .findFirstByApplicationIdOrderByIdDesc(application.getId()).orElse(null);
        if (invitation == null) {
            return null;
        }
        return new WorkspaceDtos.InvitationInfo(invitation.getStatus().name(),
                invitation.getExpiresAt(), invitation.getSentAt());
    }

    private WorkspaceDtos.AssessmentInfo assessmentInfo(AssessmentSession session) {
        if (session == null) {
            return null;
        }
        List<SessionStep> steps = stepRepository.findBySessionIdOrderByStepOrderAsc(
                session.getId());
        return new WorkspaceDtos.AssessmentInfo(
                session.getStatus().name(),
                session.getStartedAt(),
                session.getCompletedAt(),
                session.getExpiresAt(),
                steps.stream().map(step -> new WorkspaceDtos.StepProgress(step.getStepOrder(),
                        step.getTitle(), step.getType(), step.getStatus().name(),
                        step.getCompletedAt())).toList());
    }

    private WorkspaceDtos.ScoreSummary scoreSummary(AssessmentSession session,
            Application application) {
        if (session == null) {
            return null;
        }
        ScoreResult current = scoreResultRepository
                .findFirstByApplicationIdOrderByIdDesc(application.getId()).orElse(null);
        if (current == null) {
            return new WorkspaceDtos.ScoreSummary("NOT_STARTED", null, null, null, null, null,
                    null, 0, 0, 0, null);
        }
        List<SkillScore> skills =
                skillScoreRepository.findByScoreResultIdOrderByIdAsc(current.getId());
        int evaluatedSkills = (int) skills.stream()
                .filter(skill -> skill.getPercent() != null).count();
        int pendingReview = (int) questionScoreRepository
                .findByScoreResultIdOrderByIdAsc(current.getId()).stream()
                .filter(score -> score.getEvaluationStatus()
                        == QuestionEvaluationStatus.MANUAL_REVIEW_REQUIRED)
                .count();
        ScoreOverride override =
                scoreOverrideRepository.findByScoreResultId(current.getId()).orElse(null);
        return new WorkspaceDtos.ScoreSummary(
                current.getStatus().name(),
                current.getVerdict() == null ? null : current.getVerdict().name(),
                override == null ? null : override.getNewVerdict().name(),
                current.getTotalPercent(),
                current.getTotalRaw(),
                current.getTotalMax(),
                current.getEvaluatedPercent(),
                skills.size(),
                evaluatedSkills,
                pendingReview,
                current.getCreatedAt());
    }

    // ------------------------------------------------------------------
    // Job workspace applications area
    // ------------------------------------------------------------------

    /** Real metrics of one job's applications. */
    @Transactional(readOnly = true)
    public WorkspaceDtos.JobApplicationMetrics metrics(String jobPublicId) {
        Job job = jobService.requireJob(jobPublicId);
        JobApplicationSearchRepository.Metrics metrics =
                searchRepository.metrics(job.getOrgId(), job.getId());
        return new WorkspaceDtos.JobApplicationMetrics(metrics.applications(),
                metrics.completedAssessments(), metrics.manualReviews(),
                metrics.averageScorePercent(), metrics.hired(), metrics.rejected());
    }

    /** Filtered, sorted, paginated enriched application list of one job. */
    @Transactional(readOnly = true)
    @SuppressWarnings("checkstyle:ParameterNumber")
    public PageResponse<WorkspaceDtos.ApplicationRow> list(String jobPublicId, int page, int size,
            String sort, String direction, ApplicationStatus status, String search,
            String assessment, String decision, boolean needsReview, BigDecimal minScore,
            BigDecimal maxScore) {
        currentContext.requireOrganization();
        Job job = jobService.requireJob(jobPublicId);

        String normalizedSort = LIST_SORTS.contains(sort) ? sort : "createdAt";
        boolean ascending = "asc".equalsIgnoreCase(direction);
        int pageSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        int pageIndex = Math.max(page, 0);

        JobApplicationSearchRepository.Filters filters = new JobApplicationSearchRepository.Filters(
                status, likePattern(search), normalizeFilter(assessment, ASSESSMENT_FILTERS,
                        "assessment must be one of NONE, READY, IN_PROGRESS, COMPLETED, EXPIRED."),
                normalizeFilter(decision, DECISION_FILTERS,
                        "decision must be one of NONE, HIRE, MAYBE, NO_HIRE."),
                needsReview, minScore, maxScore);

        JobApplicationSearchRepository.SearchResult result = searchRepository.search(
                job.getOrgId(), job.getId(), filters, normalizedSort, ascending, pageIndex,
                pageSize);

        List<WorkspaceDtos.ApplicationRow> rows = result.rows().stream()
                .map(WorkspaceQueryService::toRow)
                .toList();
        int totalPages = (int) Math.ceil((double) result.total() / pageSize);
        return new PageResponse<>(rows, pageIndex, pageSize, result.total(),
                Math.max(totalPages, 1));
    }

    private static WorkspaceDtos.ApplicationRow toRow(JobApplicationSearchRepository.Row row) {
        return new WorkspaceDtos.ApplicationRow(
                row.application().getPublicId(),
                row.candidate().getFullName(),
                row.candidate().getEmail(),
                row.application().getStatus().name(),
                row.sessionStatus() == null ? null : row.sessionStatus().name(),
                row.lastActivityAt(),
                row.sessionStatus() == null ? null
                        : (row.scoreStatus() == null ? "NOT_STARTED" : row.scoreStatus().name()),
                row.scorePercent(),
                row.verdict() == null ? null : row.verdict().name(),
                row.decision() == null ? null : row.decision().name(),
                row.application().getCreatedAt());
    }

    private static String normalizeFilter(String value, Set<String> allowed, String message) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (!allowed.contains(normalized)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.VALIDATION_ERROR,
                    message);
        }
        return normalized;
    }

    private static String likePattern(String search) {
        if (search == null || search.isBlank()) {
            return null;
        }
        String escaped = search.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
