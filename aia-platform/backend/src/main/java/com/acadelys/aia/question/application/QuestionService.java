package com.acadelys.aia.question.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiErrorResponse.FieldError;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.web.PageResponse;
import com.acadelys.aia.question.api.dto.QuestionDtos.CodeTaskInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.CodeTaskView;
import com.acadelys.aia.question.api.dto.QuestionDtos.CreateQuestionRequest;
import com.acadelys.aia.question.api.dto.QuestionDtos.QcmInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.QcmOptionInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.QcmOptionView;
import com.acadelys.aia.question.api.dto.QuestionDtos.QcmView;
import com.acadelys.aia.question.api.dto.QuestionDtos.QrocInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.QrocView;
import com.acadelys.aia.question.api.dto.QuestionDtos.QuestionDetailResponse;
import com.acadelys.aia.question.api.dto.QuestionDtos.QuestionSummaryResponse;
import com.acadelys.aia.question.api.dto.QuestionDtos.SkillWeightInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.SkillWeightView;
import com.acadelys.aia.question.api.dto.QuestionDtos.SystemDesignInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.SystemDesignView;
import com.acadelys.aia.question.api.dto.QuestionDtos.UpdateQuestionRequest;
import com.acadelys.aia.question.api.dto.QuestionDtos.UpdateVersionRequest;
import com.acadelys.aia.question.api.dto.QuestionDtos.VersionContentInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.VersionSummaryView;
import com.acadelys.aia.question.api.dto.QuestionDtos.VersionView;
import com.acadelys.aia.question.application.QuestionJsonCodec.CodeLimitsDoc;
import com.acadelys.aia.question.application.QuestionJsonCodec.GradingSpecDoc;
import com.acadelys.aia.question.application.QuestionJsonCodec.QcmAnswerKeyDoc;
import com.acadelys.aia.question.application.QuestionJsonCodec.QcmOptionDoc;
import com.acadelys.aia.question.application.QuestionJsonCodec.QcmOptionsDoc;
import com.acadelys.aia.question.application.QuestionJsonCodec.QrocAnswerKeyDoc;
import com.acadelys.aia.question.application.QuestionJsonCodec.TestVisibilityDoc;
import com.acadelys.aia.question.domain.CodeTask;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionSkill;
import com.acadelys.aia.question.domain.QuestionTag;
import com.acadelys.aia.question.domain.QuestionType;
import com.acadelys.aia.question.domain.QuestionVersion;
import com.acadelys.aia.question.domain.Skill;
import com.acadelys.aia.question.infrastructure.CodeTaskRepository;
import com.acadelys.aia.question.infrastructure.QuestionRepository;
import com.acadelys.aia.question.infrastructure.QuestionSkillRepository;
import com.acadelys.aia.question.infrastructure.QuestionTagRepository;
import com.acadelys.aia.question.infrastructure.QuestionVersionRepository;
import com.acadelys.aia.question.infrastructure.SkillRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Question bank use cases: head/version pattern (§11.7). Editing only ever
 * touches a DRAFT version; publishing is transactional (validate → archive
 * superseded version → freeze draft → move head pointer → audit) and the
 * head's optimistic lock turns concurrent publishes into a clean 409.
 * Every lookup is org-scoped through {@link CurrentContext}.
 */
@Service
public class QuestionService {

    /** Sort keys accepted by the list endpoint (whitelist, never raw input). */
    private static final Map<String, String> SORT_WHITELIST = Map.of(
            "createdAt", "createdAt",
            "updatedAt", "updatedAt");

    private static final int MAX_PAGE_SIZE = 100;

    private final QuestionRepository questionRepository;
    private final QuestionVersionRepository versionRepository;
    private final QuestionSkillRepository questionSkillRepository;
    private final QuestionTagRepository tagRepository;
    private final CodeTaskRepository codeTaskRepository;
    private final SkillRepository skillRepository;
    private final QuestionContentValidator validator;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final QuestionJsonCodec json;
    private final Clock clock;

    public QuestionService(QuestionRepository questionRepository,
            QuestionVersionRepository versionRepository,
            QuestionSkillRepository questionSkillRepository,
            QuestionTagRepository tagRepository,
            CodeTaskRepository codeTaskRepository,
            SkillRepository skillRepository,
            QuestionContentValidator validator,
            AuditService auditService,
            CurrentContext currentContext,
            QuestionJsonCodec json,
            Clock clock) {
        this.questionRepository = questionRepository;
        this.versionRepository = versionRepository;
        this.questionSkillRepository = questionSkillRepository;
        this.tagRepository = tagRepository;
        this.codeTaskRepository = codeTaskRepository;
        this.skillRepository = skillRepository;
        this.validator = validator;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.json = json;
        this.clock = clock;
    }

    // ------------------------------------------------------------------
    // Head operations
    // ------------------------------------------------------------------

    @Transactional
    public QuestionDetailResponse create(CreateQuestionRequest request) {
        Long orgId = currentContext.requireOrganization().orgId();
        Long userId = currentContext.requireUser().id();
        LocalDateTime now = LocalDateTime.now(clock);

        Question question = questionRepository.save(Question.create(
                UlidCreator.getUlid().toString(), orgId, request.type(),
                request.antiCheatLevel(), userId, now));
        replaceTags(question, request.tags());

        QuestionVersion draft = versionRepository
                .save(QuestionVersion.draft(question.getId(), 1, userId, now));
        applyContent(question, draft, request.content(), now);

        audit(AuditActions.QUESTION_CREATED, question,
                Map.of("type", question.getType().name(), "title", request.content().title()));
        audit(AuditActions.QUESTION_VERSION_CREATED, question, Map.of("versionNo", 1));
        return toDetail(question);
    }

    @Transactional(readOnly = true)
    public PageResponse<QuestionSummaryResponse> list(int page, int size, String sort,
            String direction, QuestionType type, Question.Lifecycle lifecycle, String search,
            Integer difficulty, String skillId, String tag) {
        Long orgId = currentContext.requireOrganization().orgId();
        Long internalSkillId = resolveSkillFilter(skillId);
        Pageable pageable = PageRequest.of(Math.max(page, 0), clampSize(size),
                buildSort(sort, direction));

        Page<Question> heads = questionRepository.search(orgId, type,
                lifecycle == null ? null : lifecycle.name(), likePattern(search), difficulty,
                internalSkillId, tag == null ? null : QuestionTag.normalize(tag), pageable);

        return PageResponse.of(assembleSummaries(heads));
    }

    @Transactional(readOnly = true)
    public QuestionDetailResponse get(String questionPublicId) {
        return toDetail(requireQuestion(questionPublicId));
    }

    @Transactional
    public QuestionDetailResponse updateHead(String questionPublicId, UpdateQuestionRequest request) {
        Question question = requireQuestion(questionPublicId);
        question.requireNotArchived();
        LocalDateTime now = LocalDateTime.now(clock);

        if (request.antiCheatLevel() != null) {
            question.updateMetadata(request.antiCheatLevel(), now);
        }
        if (request.tags() != null) {
            replaceTags(question, request.tags());
            question.touch(now);
        }
        audit(AuditActions.QUESTION_UPDATED, question, Map.of("scope", "head"));
        return toDetail(question);
    }

    @Transactional
    public QuestionDetailResponse archive(String questionPublicId) {
        Question question = requireQuestion(questionPublicId);
        question.archive(LocalDateTime.now(clock));

        audit(AuditActions.QUESTION_ARCHIVED, question, Map.of());
        return toDetail(question);
    }

    @Transactional
    public QuestionDetailResponse restore(String questionPublicId) {
        Question question = requireQuestion(questionPublicId);
        question.restore(LocalDateTime.now(clock));

        audit(AuditActions.QUESTION_RESTORED, question, Map.of());
        return toDetail(question);
    }

    // ------------------------------------------------------------------
    // Version operations
    // ------------------------------------------------------------------

    /**
     * AI-generated variant (B5): creates a brand-new question head of the
     * caller-provided (already AI-adapted) content, linked once to the
     * parent via {@code variant_of_id}. The variant inherits the type,
     * anti-cheat level and tags of the source — it is a plain DRAFT otherwise,
     * with no permissions on, or consequences for, the source question.
     */
    @Transactional
    public QuestionDetailResponse createVariant(String parentPublicId,
            CreateQuestionRequest request) {
        Question parent = requireQuestion(parentPublicId);
        parent.requireNotArchived();
        Long orgId = currentContext.requireOrganization().orgId();
        Long userId = currentContext.requireUser().id();
        LocalDateTime now = LocalDateTime.now(clock);

        Question variant = questionRepository.save(Question.createVariant(
                UlidCreator.getUlid().toString(), orgId, request.type(),
                request.antiCheatLevel(), userId, parent.getId(), now));
        replaceTags(variant, request.tags());

        QuestionVersion draft = versionRepository
                .save(QuestionVersion.draft(variant.getId(), 1, userId, now));
        applyContent(variant, draft, request.content(), now);

        audit(AuditActions.QUESTION_CREATED, variant,
                Map.of("type", variant.getType().name(), "title", request.content().title(),
                        "variantOf", parentPublicId));
        audit(AuditActions.QUESTION_VERSION_CREATED, variant, Map.of("versionNo", 1));
        return toDetail(variant);
    }

    /** Creates the next draft by copying the latest version's content. */
    @Transactional
    public QuestionDetailResponse createVersion(String questionPublicId) {
        Question question = requireQuestion(questionPublicId);
        question.requireNotArchived();
        versionRepository.findFirstByQuestionIdAndStatus(question.getId(),
                QuestionVersion.Status.DRAFT).ifPresent(draft -> {
                    throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                            "A draft version (v" + draft.getVersionNo() + ") already exists. "
                                    + "Edit or publish it first.");
                });

        LocalDateTime now = LocalDateTime.now(clock);
        Long userId = currentContext.requireUser().id();
        int nextNo = versionRepository.maxVersionNo(question.getId()) + 1;
        QuestionVersion draft = versionRepository
                .save(QuestionVersion.draft(question.getId(), nextNo, userId, now));

        // Seed the draft from the latest existing version (content copy).
        versionRepository.findByQuestionIdOrderByVersionNoDesc(question.getId()).stream()
                .filter(version -> !Objects.equals(version.getId(), draft.getId()))
                .findFirst()
                .ifPresent(source -> copyContent(source, draft, now));
        question.touch(now);

        audit(AuditActions.QUESTION_VERSION_CREATED, question, Map.of("versionNo", nextNo));
        return toDetail(question);
    }

    @Transactional(readOnly = true)
    public List<VersionSummaryView> listVersions(String questionPublicId) {
        Question question = requireQuestion(questionPublicId);
        return versionRepository.findByQuestionIdOrderByVersionNoDesc(question.getId()).stream()
                .map(version -> toVersionSummary(question, version))
                .toList();
    }

    @Transactional(readOnly = true)
    public VersionView getVersion(String questionPublicId, int versionNo) {
        Question question = requireQuestion(questionPublicId);
        return toVersionView(question, requireVersion(question, versionNo));
    }

    @Transactional
    public VersionView updateVersion(String questionPublicId, int versionNo,
            UpdateVersionRequest request) {
        Question question = requireQuestion(questionPublicId);
        question.requireNotArchived();
        QuestionVersion version = requireVersion(question, versionNo);
        version.requireDraft();

        LocalDateTime now = LocalDateTime.now(clock);
        applyContent(question, version, request.content(), now);
        question.touch(now);

        audit(AuditActions.QUESTION_UPDATED, question,
                Map.of("scope", "version", "versionNo", versionNo));
        return toVersionView(question, version);
    }

    /**
     * Publishes a draft version: validate completeness, archive the
     * superseded published version, freeze the draft and move the head
     * pointer — one transaction. The optimistic lock on the head makes
     * concurrent publishes lose cleanly.
     */
    @Transactional
    public QuestionDetailResponse publishVersion(String questionPublicId, int versionNo) {
        Question question = requireQuestion(questionPublicId);
        question.requireNotArchived();
        QuestionVersion version = requireVersion(question, versionNo);
        version.requireDraft();
        validator.validateForPublish(question.getType(), snapshotOf(version));

        LocalDateTime now = LocalDateTime.now(clock);
        Integer previousNo = null;
        if (question.getCurrentVersionId() != null) {
            QuestionVersion previous = versionRepository.findById(question.getCurrentVersionId())
                    .orElseThrow();
            previous.archiveSuperseded(now);
            previousNo = previous.getVersionNo();
        }
        version.publish(now);
        question.pointCurrentVersionTo(version.getId(), now);

        audit(AuditActions.QUESTION_PUBLISHED, question, previousNo == null
                ? Map.of("versionNo", versionNo)
                : Map.of("versionNo", versionNo, "previousVersionNo", previousNo));
        return toDetail(question);
    }

    /** Convenience head-level publish: publishes the current draft. */
    @Transactional
    public QuestionDetailResponse publish(String questionPublicId) {
        Question question = requireQuestion(questionPublicId);
        QuestionVersion draft = versionRepository
                .findFirstByQuestionIdAndStatus(question.getId(), QuestionVersion.Status.DRAFT)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND, "The question has no draft version."));
        return publishVersion(questionPublicId, draft.getVersionNo());
    }

    /** Org-scoped lookup shared with the binding service. */
    @Transactional(readOnly = true)
    public Question requireQuestion(String questionPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        return questionRepository.findByPublicIdAndOrgId(questionPublicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND,
                        "The question does not exist in this organization."));
    }

    /** Head tags (normalized slugs), shared with the variant factory. */
    @Transactional(readOnly = true)
    public List<String> tagsOf(String questionPublicId) {
        Question question = requireQuestion(questionPublicId);
        return tagRepository.findByQuestionId(question.getId()).stream()
                .map(QuestionTag::getTag).sorted().toList();
    }

    // ------------------------------------------------------------------
    // Content application (input → columns/rows)
    // ------------------------------------------------------------------

    private void applyContent(Question question, QuestionVersion version,
            VersionContentInput content, LocalDateTime now) {
        validator.validateDraft(question.getType(), content);
        List<QuestionSkill> skillRows = resolveSkillRows(version.getId(), content.skills());

        String optionsJson = null;
        String answerKeyJson = null;
        GradingSpecDoc grading = new GradingSpecDoc(content.points(), null, null, null, null);

        switch (question.getType()) {
            case QCM -> {
                QcmInput qcm = content.qcm();
                if (qcm != null) {
                    List<QcmOptionDoc> options = new ArrayList<>(qcm.options().size());
                    for (int index = 0; index < qcm.options().size(); index++) {
                        options.add(new QcmOptionDoc("o" + (index + 1),
                                qcm.options().get(index).text().trim()));
                    }
                    optionsJson = json.write(new QcmOptionsDoc(qcm.mode(), options));
                    answerKeyJson = json.write(new QcmAnswerKeyDoc(
                            qcm.correctOptions().stream().map(i -> "o" + (i + 1)).toList(),
                            normalize(qcm.explanation())));
                }
            }
            case QROC -> {
                QrocInput qroc = content.qroc();
                if (qroc != null) {
                    answerKeyJson = json.write(new QrocAnswerKeyDoc(
                            normalize(qroc.expectedAnswer()),
                            qroc.acceptedAnswers() == null ? List.of() : qroc.acceptedAnswers(),
                            qroc.caseSensitive()));
                }
            }
            case SYSTEM_DESIGN -> {
                SystemDesignInput design = content.systemDesign();
                if (design != null) {
                    grading = new GradingSpecDoc(content.points(), design.requirements(),
                            design.constraints(), normalize(design.deliverable()),
                            design.submissionTypes());
                }
            }
            case CODE, DEBUG -> {
                // Content lives in code_tasks rows, written below.
            }
            default -> throw new IllegalStateException("Unhandled type " + question.getType());
        }

        version.updateContent(content.title().trim(), normalize(content.statement()),
                content.difficulty(), content.durationHintSec(), optionsJson, answerKeyJson,
                json.write(grading), now);

        questionSkillRepository.deleteByQuestionVersionId(version.getId());
        questionSkillRepository.saveAll(skillRows);

        codeTaskRepository.deleteByQuestionVersionId(version.getId());
        if (content.codeTasks() != null && !content.codeTasks().isEmpty()) {
            List<CodeTask> tasks = new ArrayList<>(content.codeTasks().size());
            for (CodeTaskInput task : content.codeTasks()) {
                tasks.add(new CodeTask(version.getId(), task.language(), task.starterCode(),
                        normalize(task.testBundleRef()),
                        json.write(new TestVisibilityDoc(task.hiddenTests() == null
                                || task.hiddenTests())),
                        json.write(new CodeLimitsDoc(task.timeLimitSec(), task.memoryLimitMb())),
                        now));
            }
            codeTaskRepository.saveAll(tasks);
        }
    }

    /** Copies a source version's content into a fresh draft (deep copy). */
    private void copyContent(QuestionVersion source, QuestionVersion draft, LocalDateTime now) {
        draft.updateContent(source.getTitle(), source.getStatement(), source.getDifficulty(),
                source.getDurationHintSec(), source.getOptionsJson(), source.getAnswerKeyJson(),
                source.getGradingSpecJson(), now);
        List<QuestionSkill> skills = questionSkillRepository
                .findByQuestionVersionId(source.getId()).stream()
                .map(link -> new QuestionSkill(draft.getId(), link.getSkillId(), link.getWeight()))
                .toList();
        questionSkillRepository.saveAll(skills);
        List<CodeTask> tasks = codeTaskRepository
                .findByQuestionVersionIdOrderByLanguageAsc(source.getId()).stream()
                .map(task -> new CodeTask(draft.getId(), task.getLanguage(), task.getStarterCode(),
                        task.getTestBundleRef(), task.getTestVisibilityJson(),
                        task.getLimitsJson(), now))
                .toList();
        codeTaskRepository.saveAll(tasks);
    }

    /** Resolves skill public ids to org-owned, non-archived skill rows. */
    private List<QuestionSkill> resolveSkillRows(Long versionId, List<SkillWeightInput> inputs) {
        if (inputs == null || inputs.isEmpty()) {
            return List.of();
        }
        Long orgId = currentContext.requireOrganization().orgId();
        List<FieldError> errors = new ArrayList<>();
        List<QuestionSkill> rows = new ArrayList<>(inputs.size());
        for (int index = 0; index < inputs.size(); index++) {
            SkillWeightInput input = inputs.get(index);
            Skill skill = skillRepository.findByPublicIdAndOrgId(input.skillId(), orgId)
                    .orElse(null);
            if (skill == null) {
                errors.add(new FieldError("content.skills[" + index + "].skillId", "UNKNOWN",
                        "the skill does not exist in this organization"));
            } else if (skill.isArchived()) {
                errors.add(new FieldError("content.skills[" + index + "].skillId", "ARCHIVED",
                        "archived skills cannot be newly mapped"));
            } else {
                rows.add(new QuestionSkill(versionId, skill.getId(), input.weight()));
            }
        }
        if (!errors.isEmpty()) {
            throw ApiException.validation(errors);
        }
        return rows;
    }

    private void replaceTags(Question question, List<String> tags) {
        tagRepository.deleteByQuestionId(question.getId());
        if (tags == null || tags.isEmpty()) {
            return;
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String tag : tags) {
            String slug = QuestionTag.normalize(tag);
            if (!slug.isEmpty()) {
                normalized.add(slug);
            }
        }
        tagRepository.saveAll(normalized.stream()
                .map(tag -> new QuestionTag(question.getId(), tag))
                .toList());
    }

    /** Rebuilds a content snapshot from stored state for publish checks. */
    private VersionContentInput snapshotOf(QuestionVersion version) {
        List<CodeTask> tasks = codeTaskRepository
                .findByQuestionVersionIdOrderByLanguageAsc(version.getId());
        List<QuestionSkill> skillRows = questionSkillRepository
                .findByQuestionVersionId(version.getId());
        GradingSpecDoc grading = json.readGradingSpec(version.getGradingSpecJson());

        QcmInput qcm = null;
        if (version.getOptionsJson() != null) {
            QcmOptionsDoc options = json.readQcmOptions(version.getOptionsJson());
            QcmAnswerKeyDoc key = json.readQcmAnswerKey(version.getAnswerKeyJson());
            List<Integer> correct = new ArrayList<>();
            for (int index = 0; index < options.options().size(); index++) {
                if (key.correctOptionIds().contains(options.options().get(index).id())) {
                    correct.add(index);
                }
            }
            qcm = new QcmInput(options.mode(),
                    options.options().stream().map(o -> new QcmOptionInput(o.text())).toList(),
                    correct, key.explanation());
        }
        QrocInput qroc = null;
        if (version.getAnswerKeyJson() != null && version.getOptionsJson() == null) {
            QrocAnswerKeyDoc key = json.readQrocAnswerKey(version.getAnswerKeyJson());
            qroc = new QrocInput(key.expectedAnswer(), key.acceptedAnswers(), key.caseSensitive());
        }
        SystemDesignInput design = null;
        if (grading.requirements() != null || grading.deliverable() != null
                || grading.constraints() != null) {
            design = new SystemDesignInput(grading.requirements(), grading.constraints(),
                    grading.deliverable(), grading.submissionTypes());
        }
        return new VersionContentInput(version.getTitle(), version.getStatement(),
                version.getDifficulty(), version.getDurationHintSec(), grading.points(),
                skillRows.stream()
                        .map(row -> new SkillWeightInput(String.valueOf(row.getSkillId()),
                                row.getWeight()))
                        .toList(),
                qcm, qroc,
                tasks.stream()
                        .map(task -> {
                            CodeLimitsDoc limits = json.readCodeLimits(task.getLimitsJson());
                            return new CodeTaskInput(task.getLanguage(), task.getStarterCode(),
                                    task.getTestBundleRef(), limits.timeLimitSec(),
                                    limits.memoryLimitMb(),
                                    json.readTestVisibility(task.getTestVisibilityJson()).hidden());
                        })
                        .toList(),
                design);
    }

    // ------------------------------------------------------------------
    // View assembly (batched — no per-row queries)
    // ------------------------------------------------------------------

    private Page<QuestionSummaryResponse> assembleSummaries(Page<Question> heads) {
        List<Long> headIds = heads.getContent().stream().map(Question::getId).toList();
        if (headIds.isEmpty()) {
            return heads.map(question -> null);
        }
        Map<Long, List<QuestionVersion>> versionsByHead = versionRepository
                .findByQuestionIdInOrderByVersionNoDesc(headIds).stream()
                .collect(Collectors.groupingBy(QuestionVersion::getQuestionId));
        Map<Long, List<QuestionTag>> tagsByHead = tagRepository.findByQuestionIdIn(headIds).stream()
                .collect(Collectors.groupingBy(QuestionTag::getQuestionId));

        List<Long> latestVersionIds = versionsByHead.values().stream()
                .map(versions -> versions.get(0).getId())
                .toList();
        Map<Long, List<QuestionSkill>> skillsByVersion = questionSkillRepository
                .findByQuestionVersionIdIn(latestVersionIds).stream()
                .collect(Collectors.groupingBy(QuestionSkill::getQuestionVersionId));
        Map<Long, Skill> skillsById = loadSkills(skillsByVersion.values().stream()
                .flatMap(List::stream).map(QuestionSkill::getSkillId).distinct().toList());

        return heads.map(question -> {
            List<QuestionVersion> versions = versionsByHead
                    .getOrDefault(question.getId(), List.of());
            QuestionVersion latest = versions.isEmpty() ? null : versions.get(0);
            List<String> skillNames = latest == null ? List.of()
                    : skillsByVersion.getOrDefault(latest.getId(), List.of()).stream()
                            .map(link -> skillsById.get(link.getSkillId()))
                            .filter(Objects::nonNull)
                            .map(Skill::getName)
                            .toList();
            return new QuestionSummaryResponse(
                    question.getPublicId(),
                    question.getType(),
                    question.lifecycle(),
                    question.getAntiCheatLevel(),
                    latest == null ? null : latest.getTitle(),
                    latest == null ? null : latest.getDifficulty(),
                    tagsByHead.getOrDefault(question.getId(), List.of()).stream()
                            .map(QuestionTag::getTag).sorted().toList(),
                    skillNames,
                    currentVersionNo(question, versions),
                    draftVersionNo(versions),
                    versions.size(),
                    question.getCreatedAt(),
                    question.getUpdatedAt());
        });
    }

    private QuestionDetailResponse toDetail(Question question) {
        List<QuestionVersion> versions = versionRepository
                .findByQuestionIdOrderByVersionNoDesc(question.getId());
        QuestionVersion draft = versions.stream().filter(QuestionVersion::isDraft)
                .findFirst().orElse(null);
        QuestionVersion current = versions.stream()
                .filter(version -> Objects.equals(version.getId(), question.getCurrentVersionId()))
                .findFirst().orElse(null);
        String variantOfQuestionId = null;
        if (question.getVariantOfId() != null) {
            variantOfQuestionId = questionRepository.findById(question.getVariantOfId())
                    .map(Question::getPublicId).orElse(null);
        }

        return new QuestionDetailResponse(
                question.getPublicId(),
                question.getType(),
                question.lifecycle(),
                question.getAntiCheatLevel(),
                tagRepository.findByQuestionId(question.getId()).stream()
                        .map(QuestionTag::getTag).sorted().toList(),
                current == null ? null : current.getVersionNo(),
                draft == null ? null : draft.getVersionNo(),
                versions.stream().map(version -> toVersionSummary(question, version)).toList(),
                draft == null ? null : toVersionView(question, draft),
                current == null ? null : toVersionView(question, current),
                variantOfQuestionId,
                question.getCreatedAt(),
                question.getUpdatedAt());
    }

    private VersionSummaryView toVersionSummary(Question question, QuestionVersion version) {
        return new VersionSummaryView(version.getVersionNo(), version.getStatus(),
                Objects.equals(version.getId(), question.getCurrentVersionId()),
                version.getTitle(), version.getDifficulty(), version.getPublishedAt(),
                version.getCreatedAt());
    }

    private VersionView toVersionView(Question question, QuestionVersion version) {
        GradingSpecDoc grading = json.readGradingSpec(version.getGradingSpecJson());

        QcmView qcm = null;
        if (question.getType() == QuestionType.QCM && version.getOptionsJson() != null) {
            QcmOptionsDoc options = json.readQcmOptions(version.getOptionsJson());
            QcmAnswerKeyDoc key = json.readQcmAnswerKey(version.getAnswerKeyJson());
            qcm = new QcmView(options.mode(),
                    options.options().stream()
                            .map(option -> new QcmOptionView(option.id(), option.text())).toList(),
                    key.correctOptionIds(), key.explanation());
        }
        QrocView qroc = null;
        if (question.getType() == QuestionType.QROC && version.getAnswerKeyJson() != null) {
            QrocAnswerKeyDoc key = json.readQrocAnswerKey(version.getAnswerKeyJson());
            qroc = new QrocView(key.expectedAnswer(), key.acceptedAnswers(), key.caseSensitive());
        }
        SystemDesignView design = null;
        if (question.getType() == QuestionType.SYSTEM_DESIGN) {
            design = new SystemDesignView(grading.requirements(), grading.constraints(),
                    grading.deliverable(), grading.submissionTypes());
        }
        List<CodeTaskView> tasks = codeTaskRepository
                .findByQuestionVersionIdOrderByLanguageAsc(version.getId()).stream()
                .map(task -> {
                    CodeLimitsDoc limits = json.readCodeLimits(task.getLimitsJson());
                    return new CodeTaskView(task.getLanguage(), task.getStarterCode(),
                            task.getTestBundleRef(), limits.timeLimitSec(), limits.memoryLimitMb(),
                            json.readTestVisibility(task.getTestVisibilityJson()).hidden());
                })
                .toList();

        List<QuestionSkill> skillRows = questionSkillRepository
                .findByQuestionVersionId(version.getId());
        Map<Long, Skill> skillsById = loadSkills(skillRows.stream()
                .map(QuestionSkill::getSkillId).distinct().toList());
        List<SkillWeightView> skills = skillRows.stream()
                .map(row -> {
                    Skill skill = skillsById.get(row.getSkillId());
                    return skill == null ? null : new SkillWeightView(skill.getPublicId(),
                            skill.getName(), skill.isArchived(), row.getWeight());
                })
                .filter(Objects::nonNull)
                .toList();

        return new VersionView(version.getVersionNo(), version.getStatus(),
                Objects.equals(version.getId(), question.getCurrentVersionId()),
                version.getTitle(), version.getStatement(), version.getDifficulty(),
                version.getDurationHintSec(), grading.points(), skills, qcm, qroc, tasks, design,
                version.getPublishedAt(), version.getCreatedAt(), version.getUpdatedAt());
    }

    private Map<Long, Skill> loadSkills(List<Long> skillIds) {
        if (skillIds.isEmpty()) {
            return Map.of();
        }
        return skillRepository.findAllById(skillIds).stream()
                .collect(Collectors.toMap(Skill::getId, Function.identity()));
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private QuestionVersion requireVersion(Question question, int versionNo) {
        return versionRepository.findByQuestionIdAndVersionNo(question.getId(), versionNo)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND, "The question version does not exist."));
    }

    private Long resolveSkillFilter(String skillPublicId) {
        if (skillPublicId == null || skillPublicId.isBlank()) {
            return null;
        }
        Long orgId = currentContext.requireOrganization().orgId();
        return skillRepository.findByPublicIdAndOrgId(skillPublicId, orgId)
                .map(Skill::getId)
                .orElse(-1L); // unknown skill filter matches nothing (never leaks cross-org)
    }

    private static Integer currentVersionNo(Question question, List<QuestionVersion> versions) {
        return versions.stream()
                .filter(version -> Objects.equals(version.getId(), question.getCurrentVersionId()))
                .map(QuestionVersion::getVersionNo)
                .findFirst().orElse(null);
    }

    private static Integer draftVersionNo(List<QuestionVersion> versions) {
        return versions.stream().filter(QuestionVersion::isDraft)
                .map(QuestionVersion::getVersionNo)
                .findFirst().orElse(null);
    }

    private void audit(String action, Question question, Map<String, Object> metadata) {
        auditService.recordEntityEvent(action, currentContext.requireUser().id(),
                question.getOrgId(), "QUESTION", question.getPublicId(), metadata);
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
}
