package com.acadelys.aia.session.api;

import com.acadelys.aia.job.infrastructure.PipelineVersionRepository;
import com.acadelys.aia.session.api.dto.SessionRecruiterResponse;
import com.acadelys.aia.session.application.SessionRuntimeService;
import com.acadelys.aia.session.application.SessionRuntimeService.SessionInspection;
import com.acadelys.aia.session.domain.SessionStep;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Recruiter/interviewer session inspection — tenant-scoped (the org path
 * segment is validated by the organization context filter), RBAC-guarded
 * with the existing {@code SESSION_READ} permission. Progress and timing
 * only: candidate answer content is deliberately not exposed until the
 * scoring/report phases define its review surface.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
@Tag(name = "Sessions (recruiter)",
        description = "Assessment session inspection for recruiters — progress, no answer content")
public class SessionAdminController {

    private final SessionRuntimeService runtimeService;
    private final PipelineVersionRepository pipelineVersionRepository;

    public SessionAdminController(SessionRuntimeService runtimeService,
            PipelineVersionRepository pipelineVersionRepository) {
        this.runtimeService = runtimeService;
        this.pipelineVersionRepository = pipelineVersionRepository;
    }

    @GetMapping("/applications/{applicationId}/session")
    @PreAuthorize("hasAuthority('SESSION_READ')")
    @Operation(summary = "Inspect an application's assessment session",
            description = "Lifecycle, timing and per-step progress of the session created when "
                    + "the candidate accepted the invitation. 404 when the application (in this "
                    + "organization) or its session does not exist.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Session progress"),
            @ApiResponse(responseCode = "404", description = "Application or session not found")})
    public SessionRecruiterResponse inspect(@PathVariable("orgId") String orgId,
            @PathVariable("applicationId") String applicationId) {
        SessionInspection inspection = runtimeService.inspect(applicationId);

        Integer pipelineVersionNo = pipelineVersionRepository
                .findById(inspection.session().getPipelineVersionId())
                .map(version -> version.getVersionNo())
                .orElse(null);

        List<SessionRecruiterResponse.StepProgress> steps = inspection.steps().stream()
                .map(step -> new SessionRecruiterResponse.StepProgress(
                        step.getStepOrder(), step.getTitle(), step.getType(),
                        step.getStatus().name(), step.getStartedAt(), step.getCompletedAt(),
                        runtimeService.questionCount(step),
                        countAnswered(inspection, step)))
                .toList();
        int completedSteps = (int) inspection.steps().stream()
                .filter(step -> step.getStatus().isTerminal()).count();

        return new SessionRecruiterResponse(
                inspection.session().getPublicId(),
                inspection.application().getPublicId(),
                inspection.session().getStatus().name(),
                pipelineVersionNo,
                inspection.session().getCreatedAt(),
                inspection.session().getStartedAt(),
                inspection.session().getExpiresAt(),
                inspection.session().getCompletedAt(),
                inspection.session().getLastActivityAt(),
                inspection.steps().size(), completedSteps, steps);
    }

    private int countAnswered(SessionInspection inspection, SessionStep step) {
        return inspection.answersByStep().getOrDefault(step.getId(), List.of()).size();
    }
}
