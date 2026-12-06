package com.acadelys.aia.job.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiErrorResponse;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.web.PageResponse;
import com.acadelys.aia.job.api.dto.ChangeJobStatusRequest;
import com.acadelys.aia.job.api.dto.CreateJobRequest;
import com.acadelys.aia.job.api.dto.JobResponse;
import com.acadelys.aia.job.api.dto.JobSummaryResponse;
import com.acadelys.aia.job.api.dto.SalaryRangeDto;
import com.acadelys.aia.job.api.dto.UpdateJobRequest;
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.domain.JobStatus;
import com.acadelys.aia.job.domain.Pipeline;
import com.acadelys.aia.job.infrastructure.JobRepository;
import com.acadelys.aia.job.infrastructure.PipelineRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Job use cases. Tenant scoping is structural: the organization id always
 * comes from the validated {@link CurrentContext}, and every repository
 * lookup requires it — a job public id alone can never resolve a row.
 */
@Service
public class JobService {

    /** Sort keys accepted by the list endpoint (whitelist, never raw input). */
    private static final Map<String, String> SORT_WHITELIST = Map.of(
            "createdAt", "createdAt",
            "updatedAt", "updatedAt",
            "title", "title",
            "status", "status");

    private static final int MAX_PAGE_SIZE = 100;

    private final JobRepository jobRepository;
    private final PipelineRepository pipelineRepository;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final JobJsonCodec json;
    private final Clock clock;

    public JobService(JobRepository jobRepository, PipelineRepository pipelineRepository,
            AuditService auditService, CurrentContext currentContext, JobJsonCodec json, Clock clock) {
        this.jobRepository = jobRepository;
        this.pipelineRepository = pipelineRepository;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.json = json;
        this.clock = clock;
    }

    @Transactional
    public JobResponse create(CreateJobRequest request) {
        Long orgId = currentContext.requireOrganization().orgId();
        Long userId = currentContext.requireUser().id();
        validateSalary(request.salaryRange());

        Job job = Job.create(
                UlidCreator.getUlid().toString(),
                orgId,
                request.title().trim(),
                normalize(request.description()),
                request.seniorityLevel(),
                normalize(request.location()),
                json.writeStack(request.stack()),
                json.writeSalary(request.salaryRange()),
                userId,
                LocalDateTime.now(clock));
        jobRepository.save(job);

        auditService.recordEntityEvent(AuditActions.JOB_CREATED, userId, orgId, "JOB",
                job.getPublicId(), Map.of("title", job.getTitle()));
        return toResponse(job, JobResponse.PipelineState.NONE);
    }

    @Transactional(readOnly = true)
    public PageResponse<JobSummaryResponse> list(int page, int size, String sort, String direction,
            JobStatus status, String search, boolean archived) {
        Long orgId = currentContext.requireOrganization().orgId();
        Pageable pageable = PageRequest.of(Math.max(page, 0), clampSize(size), buildSort(sort, direction));
        Page<Job> jobs = jobRepository.search(orgId, status, likePattern(search), archived, pageable);

        Map<Long, JobResponse.PipelineState> states = pipelineStates(jobs.getContent());
        return PageResponse.of(jobs.map(job -> toSummary(job,
                states.getOrDefault(job.getId(), JobResponse.PipelineState.NONE))));
    }

    @Transactional(readOnly = true)
    public JobResponse get(String jobPublicId) {
        Job job = requireJob(jobPublicId);
        return toResponse(job, pipelineStates(List.of(job))
                .getOrDefault(job.getId(), JobResponse.PipelineState.NONE));
    }

    @Transactional
    public JobResponse update(String jobPublicId, UpdateJobRequest request) {
        Job job = requireJob(jobPublicId);
        validateSalary(request.salaryRange());
        job.updateContent(
                request.title().trim(),
                normalize(request.description()),
                request.seniorityLevel(),
                normalize(request.location()),
                json.writeStack(request.stack()),
                json.writeSalary(request.salaryRange()),
                LocalDateTime.now(clock));

        audit(AuditActions.JOB_UPDATED, job, Map.of("title", job.getTitle()));
        return toResponse(job, currentPipelineState(job));
    }

    @Transactional
    public JobResponse changeStatus(String jobPublicId, ChangeJobStatusRequest request) {
        Job job = requireJob(jobPublicId);
        JobStatus from = job.getStatus();
        job.transitionTo(request.status(), LocalDateTime.now(clock));

        audit(AuditActions.JOB_STATUS_CHANGED, job,
                Map.of("from", from.name(), "to", request.status().name()));
        return toResponse(job, currentPipelineState(job));
    }

    @Transactional
    public JobResponse archive(String jobPublicId) {
        Job job = requireJob(jobPublicId);
        job.archive(LocalDateTime.now(clock));

        audit(AuditActions.JOB_ARCHIVED, job, Map.of("status", job.getStatus().name()));
        return toResponse(job, currentPipelineState(job));
    }

    @Transactional
    public JobResponse restore(String jobPublicId) {
        Job job = requireJob(jobPublicId);
        job.restore(LocalDateTime.now(clock));

        audit(AuditActions.JOB_RESTORED, job, Map.of("status", job.getStatus().name()));
        return toResponse(job, currentPipelineState(job));
    }

    /** Org-scoped lookup shared with the pipeline service. */
    @Transactional(readOnly = true)
    public Job requireJob(String jobPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        return jobRepository.findByPublicIdAndOrgId(jobPublicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "The job does not exist in this organization."));
    }

    private void audit(String action, Job job, Map<String, Object> metadata) {
        auditService.recordEntityEvent(action, currentContext.requireUser().id(),
                job.getOrgId(), "JOB", job.getPublicId(), metadata);
    }

    private Map<Long, JobResponse.PipelineState> pipelineStates(List<Job> jobs) {
        if (jobs.isEmpty()) {
            return Map.of();
        }
        return pipelineRepository.findByJobIdIn(jobs.stream().map(Job::getId).collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.toMap(Pipeline::getJobId, JobService::stateOf, (a, b) -> a));
    }

    private JobResponse.PipelineState currentPipelineState(Job job) {
        return pipelineRepository.findByJobIdAndOrgId(job.getId(), job.getOrgId())
                .map(JobService::stateOf)
                .orElse(JobResponse.PipelineState.NONE);
    }

    private static JobResponse.PipelineState stateOf(Pipeline pipeline) {
        return pipeline.getActiveVersionId() != null
                ? JobResponse.PipelineState.ACTIVE
                : JobResponse.PipelineState.DRAFT;
    }

    private static void validateSalary(SalaryRangeDto salary) {
        if (salary != null && salary.min() > salary.max()) {
            throw ApiException.validation(List.of(new ApiErrorResponse.FieldError(
                    "salaryRange.min", "INVALID_RANGE", "must be lower than or equal to the maximum")));
        }
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static int clampSize(int size) {
        return Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    }

    private static Sort buildSort(String sort, String direction) {
        String property = SORT_WHITELIST.getOrDefault(sort, "createdAt");
        Sort.Direction dir = "asc".equalsIgnoreCase(direction) ? Sort.Direction.ASC : Sort.Direction.DESC;
        // id tiebreaker keeps pagination deterministic for equal sort values.
        return Sort.by(dir, property).and(Sort.by(Sort.Direction.DESC, "id"));
    }

    /** Escapes LIKE wildcards so search terms are always literal text. */
    private static String likePattern(String search) {
        if (search == null || search.isBlank()) {
            return null;
        }
        String escaped = search.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    private JobResponse toResponse(Job job, JobResponse.PipelineState pipelineState) {
        return new JobResponse(
                job.getPublicId(),
                job.getTitle(),
                job.getDescription(),
                job.getSeniorityLevel(),
                job.getLocation(),
                json.readStack(job.getStackJson()),
                json.readSalary(job.getSalaryRangeJson()),
                job.getStatus(),
                job.isArchived(),
                job.getArchivedAt(),
                pipelineState,
                job.getCreatedAt(),
                job.getUpdatedAt());
    }

    private JobSummaryResponse toSummary(Job job, JobResponse.PipelineState pipelineState) {
        return new JobSummaryResponse(
                job.getPublicId(),
                job.getTitle(),
                job.getStatus(),
                job.isArchived(),
                job.getSeniorityLevel(),
                job.getLocation(),
                pipelineState,
                job.getCreatedAt(),
                job.getUpdatedAt());
    }
}
