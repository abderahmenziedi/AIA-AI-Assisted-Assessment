package com.acadelys.aia.job.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.job.api.dto.PipelineDtos.CreateTemplateRequest;
import com.acadelys.aia.job.api.dto.PipelineDtos.StepInput;
import com.acadelys.aia.job.api.dto.PipelineDtos.TemplateDetailResponse;
import com.acadelys.aia.job.api.dto.PipelineDtos.TemplateResponse;
import com.acadelys.aia.job.api.dto.PipelineDtos.TemplateStepView;
import com.acadelys.aia.job.domain.Pipeline;
import com.acadelys.aia.job.domain.PipelineTemplate;
import com.acadelys.aia.job.domain.PipelineVersion;
import com.acadelys.aia.job.infrastructure.PipelineRepository;
import com.acadelys.aia.job.infrastructure.PipelineStepRepository;
import com.acadelys.aia.job.infrastructure.PipelineTemplateRepository;
import com.acadelys.aia.job.infrastructure.PipelineVersionRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pipeline templates: "save pipeline as template" snapshots a version's
 * steps into a self-contained JSON document; "create pipeline from
 * template" copies that document into fresh draft steps. Templates and job
 * pipelines never share step rows.
 */
@Service
public class PipelineTemplateService {

    /** JSON document schema stored in pipeline_templates.definition_json. */
    record TemplateStep(String type, String title, Integer durationSec, Map<String, Object> config) {
    }

    private static final TypeReference<List<TemplateStep>> DEFINITION = new TypeReference<>() {
    };

    private final PipelineTemplateRepository templateRepository;
    private final PipelineRepository pipelineRepository;
    private final PipelineVersionRepository versionRepository;
    private final PipelineStepRepository stepRepository;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final JobJsonCodec json;
    private final Clock clock;

    public PipelineTemplateService(PipelineTemplateRepository templateRepository,
            PipelineRepository pipelineRepository,
            PipelineVersionRepository versionRepository,
            PipelineStepRepository stepRepository,
            AuditService auditService,
            CurrentContext currentContext,
            JobJsonCodec json,
            Clock clock) {
        this.templateRepository = templateRepository;
        this.pipelineRepository = pipelineRepository;
        this.versionRepository = versionRepository;
        this.stepRepository = stepRepository;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.json = json;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<TemplateResponse> list() {
        Long orgId = currentContext.requireOrganization().orgId();
        return templateRepository.findByOrgIdOrderByCreatedAtDesc(orgId).stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public TemplateResponse createFromPipeline(CreateTemplateRequest request) {
        Long orgId = currentContext.requireOrganization().orgId();
        Long userId = currentContext.requireUser().id();

        Pipeline pipeline = pipelineRepository.findByPublicIdAndOrgId(request.pipelineId(), orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "The pipeline does not exist in this organization."));

        PipelineVersion source = request.versionNo() != null
                ? versionRepository.findByPipelineIdAndVersionNo(pipeline.getId(), request.versionNo())
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                                ErrorCodes.RESOURCE_NOT_FOUND, "The pipeline version does not exist."))
                : versionRepository.findByPipelineIdOrderByVersionNoDesc(pipeline.getId()).stream()
                        .findFirst()
                        .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                                ErrorCodes.RESOURCE_NOT_FOUND, "The pipeline has no versions."));

        List<TemplateStep> definition = stepRepository
                .findByPipelineVersionIdOrderByOrderIdxAsc(source.getId()).stream()
                .map(step -> new TemplateStep(step.getType().name(), step.getTitle(),
                        step.getDurationSec(), json.readConfig(step.getConfigJson())))
                .toList();

        PipelineTemplate template = templateRepository.save(new PipelineTemplate(
                UlidCreator.getUlid().toString(),
                orgId,
                request.name().trim(),
                request.description() == null || request.description().isBlank()
                        ? null : request.description().trim(),
                json.write(definition),
                userId,
                LocalDateTime.now(clock)));

        auditService.recordEntityEvent(AuditActions.PIPELINE_TEMPLATE_CREATED, userId, orgId,
                "PIPELINE_TEMPLATE", template.getPublicId(),
                Map.of("fromPipeline", pipeline.getPublicId(), "stepCount", definition.size()));
        return toResponse(template);
    }

    /** Full template detail with the parsed step definition. */
    @Transactional(readOnly = true)
    public TemplateDetailResponse detail(String templatePublicId) {
        PipelineTemplate template = requireTemplate(templatePublicId);
        List<TemplateStep> definition = definitionOf(template);
        return new TemplateDetailResponse(template.getPublicId(), template.getName(),
                template.getDescription(), definition.size(), template.getCreatedAt(),
                definition.stream()
                        .map(step -> new TemplateStepView(step.type(), step.title(),
                                step.durationSec(), step.config()))
                        .toList());
    }

    /**
     * Deletes a template. Pipelines already created from it are unaffected:
     * they received a COPY of the definition at creation time.
     */
    @Transactional
    public void delete(String templatePublicId) {
        Long userId = currentContext.requireUser().id();
        PipelineTemplate template = requireTemplate(templatePublicId);
        int stepCount = definitionOf(template).size();
        templateRepository.delete(template);
        auditService.recordEntityEvent(AuditActions.PIPELINE_TEMPLATE_DELETED, userId,
                template.getOrgId(), "PIPELINE_TEMPLATE", template.getPublicId(),
                Map.of("name", template.getName(), "stepCount", stepCount));
    }

    private PipelineTemplate requireTemplate(String templatePublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        return templateRepository.findByPublicIdAndOrgId(templatePublicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND,
                        "The template does not exist in this organization."));
    }

    private List<TemplateStep> definitionOf(PipelineTemplate template) {
        return json.read(template.getDefinitionJson(), DEFINITION, List.<TemplateStep>of());
    }

    /**
     * Parses a stored definition into editable step inputs (used on clone).
     * Templates snapshot the process structure only — question selections
     * are job-specific and deliberately not part of a template.
     */
    static List<StepInput> parseDefinition(JobJsonCodec json, String definitionJson) {
        return json.read(definitionJson, DEFINITION, List.<TemplateStep>of()).stream()
                .map(step -> new StepInput(
                        com.acadelys.aia.job.domain.PipelineStepType.valueOf(step.type()),
                        step.title(), step.durationSec(), step.config(), null))
                .toList();
    }

    private TemplateResponse toResponse(PipelineTemplate template) {
        return new TemplateResponse(template.getPublicId(), template.getName(),
                template.getDescription(), definitionOf(template).size(), template.getCreatedAt());
    }
}
