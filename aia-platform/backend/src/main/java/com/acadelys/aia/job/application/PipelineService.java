package com.acadelys.aia.job.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiErrorResponse;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.job.api.dto.PipelineDtos.CreatePipelineRequest;
import com.acadelys.aia.job.api.dto.PipelineDtos.PipelineResponse;
import com.acadelys.aia.job.api.dto.PipelineDtos.SaveDraftRequest;
import com.acadelys.aia.job.api.dto.PipelineDtos.StepInput;
import com.acadelys.aia.job.api.dto.PipelineDtos.StepView;
import com.acadelys.aia.job.api.dto.PipelineDtos.VersionDetail;
import com.acadelys.aia.job.api.dto.PipelineDtos.VersionSummary;
import com.acadelys.aia.job.domain.Job;
import com.acadelys.aia.job.domain.Pipeline;
import com.acadelys.aia.job.domain.PipelineStep;
import com.acadelys.aia.job.domain.PipelineTemplate;
import com.acadelys.aia.job.domain.PipelineVersion;
import com.acadelys.aia.job.infrastructure.PipelineRepository;
import com.acadelys.aia.job.infrastructure.PipelineStepRepository;
import com.acadelys.aia.job.infrastructure.PipelineTemplateRepository;
import com.acadelys.aia.job.infrastructure.PipelineVersionRepository;
import com.acadelys.aia.question.api.dto.QuestionBindingDtos.QuestionSelectionView;
import com.acadelys.aia.question.application.QuestionBindingService;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pipeline lifecycle: head/version pattern (architecture doc §11.6).
 *
 * <ul>
 *   <li>Editing only ever touches a DRAFT version; published versions are
 *       frozen forever (future sessions pin them).</li>
 *   <li>Activation is transactional: it publishes the draft, moves the head
 *       pointer and records the audit event atomically. The head's
 *       optimistic lock makes concurrent activations lose cleanly (409),
 *       so two active versions can never coexist.</li>
 *   <li>Every lookup is org-scoped and verified against the addressed job,
 *       so neither pipelines nor versions can be reached across tenants or
 *       across jobs.</li>
 * </ul>
 */
@Service
public class PipelineService {

    private final PipelineRepository pipelineRepository;
    private final PipelineVersionRepository versionRepository;
    private final PipelineStepRepository stepRepository;
    private final PipelineTemplateRepository templateRepository;
    private final JobService jobService;
    private final QuestionBindingService questionBindingService;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final JobJsonCodec json;
    private final Clock clock;

    public PipelineService(PipelineRepository pipelineRepository,
            PipelineVersionRepository versionRepository,
            PipelineStepRepository stepRepository,
            PipelineTemplateRepository templateRepository,
            JobService jobService,
            QuestionBindingService questionBindingService,
            AuditService auditService,
            CurrentContext currentContext,
            JobJsonCodec json,
            Clock clock) {
        this.pipelineRepository = pipelineRepository;
        this.versionRepository = versionRepository;
        this.stepRepository = stepRepository;
        this.templateRepository = templateRepository;
        this.jobService = jobService;
        this.questionBindingService = questionBindingService;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.json = json;
        this.clock = clock;
    }

    @Transactional
    public PipelineResponse create(String jobPublicId, CreatePipelineRequest request) {
        Job job = jobService.requireJob(jobPublicId);
        job.requireNotArchived();
        if (pipelineRepository.existsByJobId(job.getId())) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "This job already has a pipeline. Edit its draft instead.");
        }
        LocalDateTime now = LocalDateTime.now(clock);
        Pipeline pipeline = pipelineRepository.save(Pipeline.create(
                UlidCreator.getUlid().toString(), job.getOrgId(), job.getId(), request.name().trim(), now));
        PipelineVersion draft = versionRepository.save(PipelineVersion.draft(pipeline.getId(), 1, now));

        List<StepInput> initialSteps = request.templateId() == null
                ? List.of()
                : stepsFromTemplate(request.templateId());
        replaceSteps(draft, initialSteps);

        Long userId = currentContext.requireUser().id();
        auditService.recordEntityEvent(AuditActions.PIPELINE_CREATED, userId, job.getOrgId(),
                "PIPELINE", pipeline.getPublicId(),
                Map.of("job", job.getPublicId(), "fromTemplate", request.templateId() != null));
        auditService.recordEntityEvent(AuditActions.PIPELINE_VERSION_CREATED, userId, job.getOrgId(),
                "PIPELINE", pipeline.getPublicId(), Map.of("versionNo", 1));
        return toResponse(pipeline, job);
    }

    @Transactional(readOnly = true)
    public List<PipelineResponse> listForJob(String jobPublicId) {
        Job job = jobService.requireJob(jobPublicId);
        return pipelineRepository.findByJobIdAndOrgId(job.getId(), job.getOrgId())
                .map(pipeline -> List.of(toResponse(pipeline, job)))
                .orElse(List.of());
    }

    @Transactional(readOnly = true)
    public PipelineResponse get(String jobPublicId, String pipelinePublicId) {
        Job job = jobService.requireJob(jobPublicId);
        return toResponse(requirePipeline(job, pipelinePublicId), job);
    }

    @Transactional(readOnly = true)
    public VersionDetail getVersion(String jobPublicId, String pipelinePublicId, int versionNo) {
        Job job = jobService.requireJob(jobPublicId);
        Pipeline pipeline = requirePipeline(job, pipelinePublicId);
        PipelineVersion version = requireVersion(pipeline, versionNo);
        return toDetail(pipeline, version,
                stepRepository.findByPipelineVersionIdOrderByOrderIdxAsc(version.getId()));
    }

    /**
     * Saves the draft: creates the next version if none is in DRAFT, then
     * replaces its steps with the submitted list. Published versions are
     * structurally unreachable from this path.
     */
    @Transactional
    public PipelineResponse saveDraft(String jobPublicId, String pipelinePublicId, SaveDraftRequest request) {
        Job job = jobService.requireJob(jobPublicId);
        job.requireNotArchived();
        Pipeline pipeline = requirePipeline(job, pipelinePublicId);
        LocalDateTime now = LocalDateTime.now(clock);
        Long userId = currentContext.requireUser().id();

        Optional<PipelineVersion> existingDraft = versionRepository
                .findFirstByPipelineIdAndStatus(pipeline.getId(), PipelineVersion.Status.DRAFT);
        // Binding audit baseline: the draft being replaced, or — when a new
        // draft is spun off — the active version the recruiter starts from.
        Long baselineVersionId = existingDraft.map(PipelineVersion::getId)
                .orElse(pipeline.getActiveVersionId());
        Set<String> questionsBefore = baselineVersionId == null ? Set.of()
                : questionBindingService.boundQuestionPublicIds(stepIdsOf(baselineVersionId));

        PipelineVersion draft = existingDraft.orElseGet(() -> {
            int nextNo = versionRepository.maxVersionNo(pipeline.getId()) + 1;
            PipelineVersion created = versionRepository
                    .save(PipelineVersion.draft(pipeline.getId(), nextNo, now));
            auditService.recordEntityEvent(AuditActions.PIPELINE_VERSION_CREATED, userId,
                    job.getOrgId(), "PIPELINE", pipeline.getPublicId(),
                    Map.of("versionNo", nextNo));
            return created;
        });
        draft.requireDraft();
        replaceSteps(draft, request.steps());
        Set<String> questionsAfter = questionBindingService
                .boundQuestionPublicIds(stepIdsOf(draft.getId()));

        if (request.name() != null && !request.name().isBlank()) {
            pipeline.rename(request.name().trim(), now);
        }
        auditService.recordEntityEvent(AuditActions.PIPELINE_DRAFT_SAVED, userId, job.getOrgId(),
                "PIPELINE", pipeline.getPublicId(),
                Map.of("versionNo", draft.getVersionNo(), "stepCount", request.steps().size()));
        auditBindingChanges(pipeline, job, draft.getVersionNo(), questionsBefore, questionsAfter);
        return toResponse(pipeline, job);
    }

    /** Deletes the current draft version (never a published one). */
    @Transactional
    public PipelineResponse discardDraft(String jobPublicId, String pipelinePublicId) {
        Job job = jobService.requireJob(jobPublicId);
        job.requireNotArchived();
        Pipeline pipeline = requirePipeline(job, pipelinePublicId);
        PipelineVersion draft = versionRepository
                .findFirstByPipelineIdAndStatus(pipeline.getId(), PipelineVersion.Status.DRAFT)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "The pipeline has no draft version."));
        stepRepository.deleteByPipelineVersionId(draft.getId());
        versionRepository.delete(draft);
        return toResponse(pipeline, job);
    }

    /**
     * Activates a draft version: full validation, publish (freeze), head
     * pointer move and audit — one transaction. The previous active version
     * simply stops being pointed at; it remains PUBLISHED and readable.
     */
    @Transactional
    public PipelineResponse activate(String jobPublicId, String pipelinePublicId, int versionNo) {
        Job job = jobService.requireJob(jobPublicId);
        job.requireNotArchived();
        Pipeline pipeline = requirePipeline(job, pipelinePublicId);
        PipelineVersion version = requireVersion(pipeline, versionNo);

        if (!version.isDraft()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.VERSION_IMMUTABLE,
                    "Version " + versionNo + " is already published. Only a draft can be activated.");
        }
        List<PipelineStep> steps = stepRepository
                .findByPipelineVersionIdOrderByOrderIdxAsc(version.getId());
        validateForActivation(steps, questionBindingService.activationProblems(
                steps.stream().map(PipelineStep::getId).toList()));

        LocalDateTime now = LocalDateTime.now(clock);
        Long userId = currentContext.requireUser().id();
        Integer previousActiveNo = activeVersionNo(pipeline);

        version.publish(userId, now);
        pipeline.pointActiveVersionTo(version.getId(), now);

        auditService.recordEntityEvent(AuditActions.PIPELINE_ACTIVATED, userId, job.getOrgId(),
                "PIPELINE", pipeline.getPublicId(),
                previousActiveNo == null
                        ? Map.of("versionNo", versionNo)
                        : Map.of("versionNo", versionNo, "previousVersionNo", previousActiveNo));
        return toResponse(pipeline, job);
    }

    /** Reads a template definition into editable step inputs (deep copy). */
    private List<StepInput> stepsFromTemplate(String templatePublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        PipelineTemplate template = templateRepository.findByPublicIdAndOrgId(templatePublicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "The template does not exist in this organization."));
        return PipelineTemplateService.parseDefinition(json, template.getDefinitionJson());
    }

    /**
     * Replaces all steps of a draft; ordering is the list order. Question
     * selections are pinned to exact published versions by the question
     * module's binding service (step rows first — bindings reference them).
     */
    private void replaceSteps(PipelineVersion draft, List<StepInput> steps) {
        stepRepository.deleteByPipelineVersionId(draft.getId());
        List<PipelineStep> rows = new ArrayList<>(steps.size());
        for (int index = 0; index < steps.size(); index++) {
            StepInput input = steps.get(index);
            rows.add(new PipelineStep(draft.getId(), index, input.type(),
                    input.title().trim(), input.durationSec(),
                    input.questionSelection() == null ? null
                            : questionBindingService.selectionConfigJson(input.questionSelection()),
                    json.writeConfig(input.config())));
        }
        stepRepository.saveAll(rows);
        for (int index = 0; index < steps.size(); index++) {
            StepInput input = steps.get(index);
            if (input.questionSelection() != null) {
                questionBindingService.bind(rows.get(index).getId(), index,
                        input.questionSelection());
            }
        }
    }

    /** Step ids of one version (bindings diff for audit). */
    private List<Long> stepIdsOf(Long versionId) {
        return stepRepository.findByPipelineVersionIdOrderByOrderIdxAsc(versionId).stream()
                .map(PipelineStep::getId)
                .toList();
    }

    /** QUESTION_BOUND/REMOVED audit events from the before/after diff. */
    private void auditBindingChanges(Pipeline pipeline, Job job, int versionNo,
            Set<String> before, Set<String> after) {
        Set<String> added = new TreeSet<>(after);
        added.removeAll(before);
        Set<String> removed = new TreeSet<>(before);
        removed.removeAll(after);
        Long userId = currentContext.requireUser().id();
        if (!added.isEmpty()) {
            auditService.recordEntityEvent(AuditActions.QUESTION_BOUND_TO_PIPELINE, userId,
                    job.getOrgId(), "PIPELINE", pipeline.getPublicId(),
                    Map.of("versionNo", versionNo, "questions", List.copyOf(added)));
        }
        if (!removed.isEmpty()) {
            auditService.recordEntityEvent(AuditActions.QUESTION_REMOVED_FROM_PIPELINE, userId,
                    job.getOrgId(), "PIPELINE", pipeline.getPublicId(),
                    Map.of("versionNo", versionNo, "questions", List.copyOf(removed)));
        }
    }

    /** Business validation before a version may become active. */
    private static void validateForActivation(List<PipelineStep> steps,
            List<ApiErrorResponse.FieldError> bindingProblems) {
        List<ApiErrorResponse.FieldError> errors = new ArrayList<>(bindingProblems);
        if (steps.isEmpty()) {
            errors.add(new ApiErrorResponse.FieldError("steps", "EMPTY",
                    "the pipeline needs at least one step before activation"));
        }
        Set<Integer> seenOrders = new HashSet<>();
        for (PipelineStep step : steps) {
            if (!seenOrders.add(step.getOrderIdx())) {
                errors.add(new ApiErrorResponse.FieldError("steps[" + step.getOrderIdx() + "].orderIdx",
                        "DUPLICATE", "duplicate step order index"));
            }
            if (step.getDurationSec() != null && step.getDurationSec() <= 0) {
                errors.add(new ApiErrorResponse.FieldError("steps[" + step.getOrderIdx() + "].durationSec",
                        "INVALID", "duration must be positive"));
            }
        }
        for (int expected = 0; expected < steps.size(); expected++) {
            if (!seenOrders.contains(expected)) {
                errors.add(new ApiErrorResponse.FieldError("steps", "ORDER_GAP",
                        "step ordering must be contiguous starting at 0"));
                break;
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.PIPELINE_NOT_ACTIVATABLE,
                    "The pipeline version cannot be activated.", errors, null);
        }
    }

    private Pipeline requirePipeline(Job job, String pipelinePublicId) {
        Pipeline pipeline = pipelineRepository
                .findByPublicIdAndOrgId(pipelinePublicId, job.getOrgId())
                .orElseThrow(PipelineService::pipelineNotFound);
        // Path consistency: the pipeline must belong to the addressed job.
        if (!Objects.equals(pipeline.getJobId(), job.getId())) {
            throw pipelineNotFound();
        }
        return pipeline;
    }

    private static ApiException pipelineNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                "The pipeline does not exist for this job.");
    }

    private PipelineVersion requireVersion(Pipeline pipeline, int versionNo) {
        return versionRepository.findByPipelineIdAndVersionNo(pipeline.getId(), versionNo)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "The pipeline version does not exist."));
    }

    private Integer activeVersionNo(Pipeline pipeline) {
        if (pipeline.getActiveVersionId() == null) {
            return null;
        }
        return versionRepository.findById(pipeline.getActiveVersionId())
                .map(PipelineVersion::getVersionNo)
                .orElse(null);
    }

    private PipelineResponse toResponse(Pipeline pipeline, Job job) {
        List<PipelineVersion> versions = versionRepository
                .findByPipelineIdOrderByVersionNoDesc(pipeline.getId());
        Map<Long, List<PipelineStep>> stepsByVersion = stepRepository
                .findByPipelineVersionIdInOrderByPipelineVersionIdAscOrderIdxAsc(
                        versions.stream().map(PipelineVersion::getId).toList())
                .stream()
                .collect(Collectors.groupingBy(PipelineStep::getPipelineVersionId));

        Optional<PipelineVersion> draft = versions.stream().filter(PipelineVersion::isDraft).findFirst();
        Optional<PipelineVersion> active = versions.stream()
                .filter(version -> Objects.equals(version.getId(), pipeline.getActiveVersionId()))
                .findFirst();

        List<VersionSummary> summaries = versions.stream()
                .map(version -> new VersionSummary(
                        version.getVersionNo(),
                        version.getStatus(),
                        Objects.equals(version.getId(), pipeline.getActiveVersionId()),
                        stepsByVersion.getOrDefault(version.getId(), List.of()).size(),
                        version.getPublishedAt(),
                        version.getCreatedAt()))
                .toList();

        return new PipelineResponse(
                pipeline.getPublicId(),
                pipeline.getName(),
                job.getPublicId(),
                active.map(PipelineVersion::getVersionNo).orElse(null),
                draft.map(PipelineVersion::getVersionNo).orElse(null),
                summaries,
                draft.map(version -> toDetail(pipeline, version,
                        stepsByVersion.getOrDefault(version.getId(), List.of()))).orElse(null),
                active.map(version -> toDetail(pipeline, version,
                        stepsByVersion.getOrDefault(version.getId(), List.of()))).orElse(null));
    }

    private VersionDetail toDetail(Pipeline pipeline, PipelineVersion version, List<PipelineStep> steps) {
        Map<Long, String> selectionJsonByStep = new HashMap<>();
        for (PipelineStep step : steps) {
            if (step.getQuestionSelectionJson() != null) {
                selectionJsonByStep.put(step.getId(), step.getQuestionSelectionJson());
            }
        }
        Map<Long, QuestionSelectionView> selections =
                questionBindingService.viewsForSteps(selectionJsonByStep);
        return new VersionDetail(
                version.getVersionNo(),
                version.getStatus(),
                Objects.equals(version.getId(), pipeline.getActiveVersionId()),
                version.getPublishedAt(),
                steps.stream()
                        .map(step -> new StepView(step.getOrderIdx(), step.getType(), step.getTitle(),
                                step.getDurationSec(), json.readConfig(step.getConfigJson()),
                                selections.get(step.getId())))
                        .toList());
    }
}
