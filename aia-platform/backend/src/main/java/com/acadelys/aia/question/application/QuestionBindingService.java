package com.acadelys.aia.question.application;

import com.acadelys.aia.common.error.ApiErrorResponse.FieldError;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.question.api.dto.QuestionBindingDtos.BoundQuestionView;
import com.acadelys.aia.question.api.dto.QuestionBindingDtos.QuestionRefInput;
import com.acadelys.aia.question.api.dto.QuestionBindingDtos.QuestionSelectionInput;
import com.acadelys.aia.question.api.dto.QuestionBindingDtos.QuestionSelectionView;
import com.acadelys.aia.question.application.QuestionJsonCodec.SelectionConfigDoc;
import com.acadelys.aia.question.domain.PipelineStepQuestion;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionSelectionMode;
import com.acadelys.aia.question.domain.QuestionSkill;
import com.acadelys.aia.question.domain.QuestionVersion;
import com.acadelys.aia.question.domain.Skill;
import com.acadelys.aia.question.infrastructure.PipelineStepQuestionRepository;
import com.acadelys.aia.question.infrastructure.QuestionRepository;
import com.acadelys.aia.question.infrastructure.QuestionSkillRepository;
import com.acadelys.aia.question.infrastructure.QuestionVersionRepository;
import com.acadelys.aia.question.infrastructure.SkillRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Question ↔ pipeline-step binding (§11.7 version pinning). Owned by the
 * question module; the pipeline service calls it while saving a draft, so
 * the job module never touches question internals.
 *
 * <p>Pinning rule: every reference is resolved to an EXACT published
 * version id at draft-save time — the question's current published version
 * by default, or an explicitly requested immutable version. An active
 * pipeline therefore can never resolve "latest version" dynamically.</p>
 */
@Service
public class QuestionBindingService {

    private final QuestionRepository questionRepository;
    private final QuestionVersionRepository versionRepository;
    private final QuestionSkillRepository questionSkillRepository;
    private final SkillRepository skillRepository;
    private final PipelineStepQuestionRepository bindingRepository;
    private final CurrentContext currentContext;
    private final QuestionJsonCodec json;

    public QuestionBindingService(QuestionRepository questionRepository,
            QuestionVersionRepository versionRepository,
            QuestionSkillRepository questionSkillRepository,
            SkillRepository skillRepository,
            PipelineStepQuestionRepository bindingRepository,
            CurrentContext currentContext,
            QuestionJsonCodec json) {
        this.questionRepository = questionRepository;
        this.versionRepository = versionRepository;
        this.questionSkillRepository = questionSkillRepository;
        this.skillRepository = skillRepository;
        this.bindingRepository = bindingRepository;
        this.currentContext = currentContext;
        this.json = json;
    }

    /**
     * Validates a selection and persists pinned binding rows for a freshly
     * created draft step. Throws 422 INVALID_QUESTION_BINDING when a
     * reference cannot be resolved in the caller's organization.
     */
    @Transactional
    public void bind(Long stepId, int stepIndex, QuestionSelectionInput selection) {
        Long orgId = currentContext.requireOrganization().orgId();
        List<FieldError> errors = new ArrayList<>();
        String prefix = "steps[" + stepIndex + "].questionSelection";

        if (selection.mode() == QuestionSelectionMode.POOL) {
            if (selection.poolSize() == null) {
                errors.add(new FieldError(prefix + ".poolSize", "REQUIRED",
                        "a pool needs the number of questions to draw"));
            } else if (selection.poolSize() > selection.questions().size()) {
                errors.add(new FieldError(prefix + ".poolSize", "INVALID",
                        "the draw size cannot exceed the pool size ("
                                + selection.questions().size() + ")"));
            }
        }

        Set<String> seen = new HashSet<>();
        List<PipelineStepQuestion> rows = new ArrayList<>(selection.questions().size());
        for (int index = 0; index < selection.questions().size(); index++) {
            QuestionRefInput ref = selection.questions().get(index);
            String field = prefix + ".questions[" + index + "]";
            if (!seen.add(ref.questionId())) {
                errors.add(new FieldError(field, "DUPLICATE", "duplicate question reference"));
                continue;
            }
            Question question = questionRepository
                    .findByPublicIdAndOrgId(ref.questionId(), orgId).orElse(null);
            if (question == null) {
                errors.add(new FieldError(field, "UNKNOWN",
                        "the question does not exist in this organization"));
                continue;
            }
            if (question.isArchived()) {
                errors.add(new FieldError(field, "ARCHIVED",
                        "archived questions cannot be newly attached"));
                continue;
            }
            QuestionVersion pinned = resolvePinnedVersion(question, ref, field, errors);
            if (pinned != null) {
                rows.add(new PipelineStepQuestion(stepId, question.getId(), pinned.getId(),
                        rows.size()));
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                    ErrorCodes.INVALID_QUESTION_BINDING,
                    "The question selection cannot be saved.", errors, null);
        }
        bindingRepository.saveAll(rows);
    }

    /** The immutable version a reference pins to (never a draft). */
    private QuestionVersion resolvePinnedVersion(Question question, QuestionRefInput ref,
            String field, List<FieldError> errors) {
        if (ref.versionNo() == null) {
            if (question.getCurrentVersionId() == null) {
                errors.add(new FieldError(field, "NOT_PUBLISHED",
                        "the question has no published version yet"));
                return null;
            }
            return versionRepository.findById(question.getCurrentVersionId()).orElseThrow();
        }
        QuestionVersion version = versionRepository
                .findByQuestionIdAndVersionNo(question.getId(), ref.versionNo()).orElse(null);
        if (version == null) {
            errors.add(new FieldError(field + ".versionNo", "UNKNOWN",
                    "the question has no version " + ref.versionNo()));
            return null;
        }
        if (version.isDraft()) {
            errors.add(new FieldError(field + ".versionNo", "DRAFT",
                    "a draft version cannot be pinned to a pipeline"));
            return null;
        }
        return version;
    }

    /** Serialized {mode, poolSize} config for the step's reserved column. */
    public String selectionConfigJson(QuestionSelectionInput selection) {
        return json.write(new SelectionConfigDoc(selection.mode(),
                selection.mode() == QuestionSelectionMode.POOL ? selection.poolSize() : null));
    }

    /**
     * Builder-facing views for a set of steps, fully batched. The map key
     * is the step id; steps without bindings are absent.
     */
    @Transactional(readOnly = true)
    public Map<Long, QuestionSelectionView> viewsForSteps(Map<Long, String> selectionJsonByStepId) {
        if (selectionJsonByStepId.isEmpty()) {
            return Map.of();
        }
        List<PipelineStepQuestion> rows = bindingRepository
                .findByPipelineVersionStepIdInOrderByPipelineVersionStepIdAscOrderIdxAsc(
                        List.copyOf(selectionJsonByStepId.keySet()));
        if (rows.isEmpty()) {
            return Map.of();
        }

        Map<Long, Question> questions = questionRepository.findAllById(
                rows.stream().map(PipelineStepQuestion::getQuestionId).distinct().toList())
                .stream().collect(Collectors.toMap(Question::getId, Function.identity()));
        Map<Long, QuestionVersion> versions = versionRepository.findAllById(
                rows.stream().map(PipelineStepQuestion::getQuestionVersionId).distinct().toList())
                .stream().collect(Collectors.toMap(QuestionVersion::getId, Function.identity()));
        Map<Long, List<QuestionSkill>> skillsByVersion = questionSkillRepository
                .findByQuestionVersionIdIn(List.copyOf(versions.keySet())).stream()
                .collect(Collectors.groupingBy(QuestionSkill::getQuestionVersionId));
        Map<Long, Skill> skillsById = skillRepository.findAllById(
                skillsByVersion.values().stream().flatMap(List::stream)
                        .map(QuestionSkill::getSkillId).distinct().toList())
                .stream().collect(Collectors.toMap(Skill::getId, Function.identity()));

        Map<Long, List<BoundQuestionView>> boundByStep = new LinkedHashMap<>();
        for (PipelineStepQuestion row : rows) {
            Question question = questions.get(row.getQuestionId());
            QuestionVersion version = versions.get(row.getQuestionVersionId());
            if (question == null || version == null) {
                continue;
            }
            List<String> skillNames = skillsByVersion
                    .getOrDefault(version.getId(), List.of()).stream()
                    .map(link -> skillsById.get(link.getSkillId()))
                    .filter(Objects::nonNull)
                    .map(Skill::getName)
                    .toList();
            boundByStep.computeIfAbsent(row.getPipelineVersionStepId(), key -> new ArrayList<>())
                    .add(new BoundQuestionView(question.getPublicId(), version.getVersionNo(),
                            version.getTitle(), question.getType(), version.getDifficulty(),
                            skillNames, question.isArchived()));
        }

        Map<Long, QuestionSelectionView> result = new HashMap<>();
        boundByStep.forEach((stepId, bound) -> {
            SelectionConfigDoc config = json
                    .readSelectionConfig(selectionJsonByStepId.get(stepId));
            result.put(stepId, new QuestionSelectionView(config.mode(), config.poolSize(), bound));
        });
        return result;
    }

    /** Public ids of every question bound to the given steps (audit diff). */
    @Transactional(readOnly = true)
    public Set<String> boundQuestionPublicIds(Collection<Long> stepIds) {
        if (stepIds.isEmpty()) {
            return Set.of();
        }
        List<PipelineStepQuestion> rows = bindingRepository
                .findByPipelineVersionStepIdInOrderByPipelineVersionStepIdAscOrderIdxAsc(
                        List.copyOf(stepIds));
        if (rows.isEmpty()) {
            return Set.of();
        }
        return questionRepository.findAllById(
                rows.stream().map(PipelineStepQuestion::getQuestionId).distinct().toList())
                .stream().map(Question::getPublicId).collect(Collectors.toSet());
    }

    /**
     * Activation gate: a pipeline version whose steps reference archived
     * questions must not go live (archived content cannot be newly served).
     */
    @Transactional(readOnly = true)
    public List<FieldError> activationProblems(Collection<Long> stepIds) {
        if (stepIds.isEmpty()) {
            return List.of();
        }
        List<PipelineStepQuestion> rows = bindingRepository
                .findByPipelineVersionStepIdInOrderByPipelineVersionStepIdAscOrderIdxAsc(
                        List.copyOf(stepIds));
        if (rows.isEmpty()) {
            return List.of();
        }
        Map<Long, Question> questions = questionRepository.findAllById(
                rows.stream().map(PipelineStepQuestion::getQuestionId).distinct().toList())
                .stream().collect(Collectors.toMap(Question::getId, Function.identity()));

        List<FieldError> errors = new ArrayList<>();
        for (PipelineStepQuestion row : rows) {
            Question question = questions.get(row.getQuestionId());
            if (question != null && question.isArchived()) {
                errors.add(new FieldError("steps.questionSelection", "QUESTION_ARCHIVED",
                        "question \"" + question.getPublicId()
                                + "\" is archived and cannot be part of an activated pipeline"));
            }
        }
        return errors;
    }
}
