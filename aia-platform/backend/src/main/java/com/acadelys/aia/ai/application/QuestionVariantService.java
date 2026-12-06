package com.acadelys.aia.ai.application;

import com.acadelys.aia.ai.api.dto.AiDtos;
import com.acadelys.aia.ai.infrastructure.LlmProperties;
import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.infrastructure.ratelimit.RateLimiterService;
import com.acadelys.aia.question.api.dto.QuestionDtos.CodeTaskInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.CodeTaskView;
import com.acadelys.aia.question.api.dto.QuestionDtos.CreateQuestionRequest;
import com.acadelys.aia.question.api.dto.QuestionDtos.QcmInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.QcmOptionInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.QcmView;
import com.acadelys.aia.question.api.dto.QuestionDtos.QuestionDetailResponse;
import com.acadelys.aia.question.api.dto.QuestionDtos.QrocInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.SkillWeightInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.SystemDesignInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.VersionContentInput;
import com.acadelys.aia.question.api.dto.QuestionDtos.VersionView;
import com.acadelys.aia.question.application.QuestionService;
import com.acadelys.aia.question.domain.ChoiceMode;
import com.acadelys.aia.question.domain.Question;
import com.acadelys.aia.question.domain.QuestionType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * AI-generated question variants (B5). Given a question (draft or
 * published), the model produces ONE new standalone question of the SAME
 * type — same assessed skills (rebalanced identically), a different surface
 * (new title, statement, options/answers/code) — and the service persists it
 * as a brand-new DRAFT head linked to its parent via
 * {@code questions.variant_of_id}.
 *
 * <p>Hard rules, mirroring the other AI aids:</p>
 * <ul>
 *   <li>The variant is data the recruiter must STILL review and publish —
 *       it never reaches a pipeline by itself, and nothing about the source
 *       question changes.</li>
 *   <li>Skills are never invented by the model: the variant keeps the exact
 *       skill mapping of the source version (the human adds/removes skills
 *       afterwards).</li>
 *   <li>Output is schema-validated and sanitized, then re-validated by the
 *       question domain validator — anything else fails closed.</li>
 *   <li>Privacy minimization: recruiter-authored content only. The prompt
 *       carries the question statement and grading material, never candidate
 *       data (variants are generated from questions, which contain none).</li>
 *   <li>Every call is audited (feature, model, outcome — never prompts).</li>
 * </ul>
 */
@Service
public class QuestionVariantService {

    static final String FEATURE = "ai-question-variant";

    private static final String SYSTEM_PROMPT = """
            You are assisting a recruiter inside a technical hiring platform. \
            You receive ONE existing assessment question and you write ONE new \
            variant of it: same type, same difficulty band, same skills, but \
            a different surface (new title, new statement, regenerated \
            options/answers/code material). The variant must NOT be a copy: \
            rephrase the scenario, change names/numbers/details, and reorder \
            options where applicable.
            Strict rules:
            - Respond with ONE JSON object only, with exactly these fields:
              "title" (at most 200 characters), "statement" (markdown-friendly \
              problem statement), "difficulty" (integer 1-4, same band as the \
              source or adjusted by at most one), "durationHintSec" (integer, \
              solving time in seconds), "points" (integer scoring hint), plus \
              the type-specific block BELOW — and no other block:
              * QCM: "options" (array of 2-10 option texts, same count as the \
              source), "correctOptions" (array of zero-based indexes into \
              "options"), "explanation" (short feedback text).
              * QROC: "expectedAnswer" (reference answer), "acceptedAnswers" \
              (array of alternative valid answers, may be empty), \
              "caseSensitive" (boolean).
              * CODE: "starterCode" (fresh starter code for the same language), \
              "testBundleRef" (reuse the source reference), "timeLimitSec" and \
              "memoryLimitMb" (same as source or adjusted).
              * DEBUG: like CODE, but "starterCode" must contain a DIFFERENT \
              bug than the source while staying fixable.
              * SYSTEM_DESIGN: "requirements" (array of strings), "constraints" \
              (array of strings), "deliverable" (what the candidate produces).
            - Answer keys must be CORRECT and internally consistent with the \
            new content you write (the correct option indexes apply to YOUR \
            new options, not the source's).
            - Never emit personal data; refer to fictional scenarios only.
            - No markdown fences, no extra keys.""";

    private final LlmPort llm;
    private final LlmProperties properties;
    private final AiOutputParser parser;
    private final QuestionService questionService;
    private final RateLimiterService rateLimiter;
    private final CurrentContext currentContext;
    private final AuditService auditService;

    public QuestionVariantService(LlmPort llm, LlmProperties properties, AiOutputParser parser,
            QuestionService questionService, RateLimiterService rateLimiter,
            CurrentContext currentContext, AuditService auditService) {
        this.llm = llm;
        this.properties = properties;
        this.parser = parser;
        this.questionService = questionService;
        this.rateLimiter = rateLimiter;
        this.currentContext = currentContext;
        this.auditService = auditService;
    }

    /**
     * Generates, validates and persists ONE variant of the given question.
     * Returns the variant wrapped with its provenance (feature, model,
     * timestamp).
     */
    public AiDtos.QuestionVariantView generateVariant(String questionPublicId) {
        AuthenticatedUser user = currentContext.requireUser();
        rateLimiter.consume("ai", String.valueOf(user.id()), rateLimiter.aiAssistUserRule());

        // Tenant isolation gate — identical to every question endpoint.
        Question source = questionService.requireQuestion(questionPublicId);
        source.requireNotArchived();

        VersionView editable = snapshotForPrompt(source);
        String userPrompt = buildPrompt(source, editable);
        long started = System.nanoTime();
        try {
            String raw = llm.completeJson(FEATURE, SYSTEM_PROMPT, userPrompt);
            AiOutputParser.VariantDoc doc = parser.parseVariant(raw);
            CreateQuestionRequest request = toCreateRequest(source, editable, doc);
            QuestionDetailResponse variant =
                    questionService.createVariant(questionPublicId, request);
            long latencyMs = (System.nanoTime() - started) / 1_000_000;
            auditService.recordEntityEvent(AuditActions.AI_VARIANT_GENERATED, user.id(),
                    source.getOrgId(), "QUESTION", variant.id(),
                    Map.of("feature", FEATURE, "model", properties.model(),
                            "latencyMs", latencyMs, "outcome", "SUCCESS",
                            "type", source.getType().name(), "parentId", questionPublicId));
            return new AiDtos.QuestionVariantView(
                    new AiDtos.ProvenanceView(FEATURE, properties.model(), LocalDateTime.now()),
                    variant);
        } catch (LlmException exception) {
            auditService.recordEntityEvent(AuditActions.AI_ASSIST_FAILED, user.id(),
                    source.getOrgId(), "QUESTION", questionPublicId,
                    Map.of("feature", FEATURE, "model", properties.model(),
                            "outcome", exception.kind().name()));
            throw AiSummaryService.toApiException(exception, "question variant");
        }
    }

    /**
     * Prefers the editable draft (what the recruiter is working on). Reads
     * the canonical detail view — not the draft/published shortcuts — so a
     * hand-written DRAFT whose blocks are still empty is detected instead of
     * being silently replaced by the published content.
     */
    private VersionView snapshotForPrompt(Question source) {
        QuestionDetailResponse detail = questionService.get(source.getPublicId());
        VersionView draftVersion = detail.draft();
        VersionView version = draftVersion != null && hasContent(source.getType(), draftVersion)
                ? draftVersion
                : detail.current();
        if (version == null || !hasContent(source.getType(), version)) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.AI_NOT_APPLICABLE,
                    "The question has no content to derive a variant from yet.");
        }
        return version;
    }

    /** Whether the version carries the minimum content block of its type. */
    private static boolean hasContent(QuestionType type, VersionView version) {
        return switch (type) {
            case QCM -> version.qcm() != null;
            case QROC -> version.qroc() != null;
            case CODE, DEBUG -> !version.codeTasks().isEmpty();
            case SYSTEM_DESIGN -> version.systemDesign() != null;
        };
    }

    private String buildPrompt(Question source, VersionView version) {
        StringBuilder prompt = new StringBuilder(1_600);
        prompt.append("Source question type: ").append(source.getType().name()).append('\n');
        prompt.append("Title: \"").append(version.title()).append("\"\n");
        if (version.statement() != null && !version.statement().isBlank()) {
            prompt.append("Statement: ").append(version.statement()).append('\n');
        }
        prompt.append("Difficulty: ").append(version.difficulty()).append(" / 4");
        if (version.durationHintSec() != null) {
            prompt.append("; solving time: ").append(version.durationHintSec()).append(" seconds");
        }
        prompt.append('\n');
        if (version.points() != null) {
            prompt.append("Points: ").append(version.points()).append('\n');
        }
        prompt.append(typeBlock(source.getType(), version));
        prompt.append("Write the single variant JSON object now.");
        return prompt.toString();
    }

    /** Source answer content, exactly as stored — never candidate data. */
    private String typeBlock(QuestionType type, VersionView version) {
        StringBuilder block = new StringBuilder(1_200);
        switch (type) {
            case QCM -> appendQcm(block, version);
            case QROC -> appendQroc(block, version);
            case CODE, DEBUG -> appendCode(block, version);
            case SYSTEM_DESIGN -> appendSystemDesign(block, version);
            default -> unusable("unhandled question type " + type);
        }
        return block.toString();
    }

    private void appendQcm(StringBuilder block, VersionView version) {
        if (version.qcm() == null) {
            unusable("the source QCM version has no options block");
        }
        block.append("Mode: ").append(version.qcm().mode()).append('\n');
        for (int index = 0; index < version.qcm().options().size(); index++) {
            block.append("- option ").append(index).append(": \"")
                    .append(version.qcm().options().get(index).text()).append("\"\n");
        }
        block.append("Correct option indexes: ")
                .append(indexesOf(version.qcm())).append('\n');
        if (version.qcm().explanation() != null) {
            block.append("Explanation: ").append(version.qcm().explanation())
                    .append('\n');
        }
    }

    private void appendQroc(StringBuilder block, VersionView version) {
        if (version.qroc() == null) {
            unusable("the source QROC version has no answer block");
        }
        if (version.qroc().expectedAnswer() != null) {
            block.append("Expected answer: ").append(version.qroc().expectedAnswer())
                    .append('\n');
        }
        if (!version.qroc().acceptedAnswers().isEmpty()) {
            block.append("Accepted alternatives: ")
                    .append(String.join(" | ", version.qroc().acceptedAnswers()))
                    .append('\n');
        }
        block.append("Case sensitive: ").append(version.qroc().caseSensitive())
                .append('\n');
    }

    private void appendCode(StringBuilder block, VersionView version) {
        // Only the FIRST task feeds the prompt — the variant regenerates
        // that task alone (see strictCodeTask).
        CodeTaskView first = firstCodeTask(version);
        block.append("Language: ").append(first.language()).append('\n');
        if (first.starterCode() != null) {
            block.append("Starter code:\n").append(first.starterCode()).append('\n');
        }
        if (first.testBundleRef() != null) {
            block.append("Test bundle reference: ").append(first.testBundleRef())
                    .append('\n');
        }
        if (first.timeLimitSec() != null) {
            block.append("Time limit (s): ").append(first.timeLimitSec()).append('\n');
        }
        if (first.memoryLimitMb() != null) {
            block.append("Memory limit (MB): ").append(first.memoryLimitMb())
                    .append('\n');
        }
    }

    private void appendSystemDesign(StringBuilder block, VersionView version) {
        if (version.systemDesign() == null) {
            unusable("the source system-design version has no brief block");
        }
        if (!version.systemDesign().requirements().isEmpty()) {
            block.append("Requirements:\n");
            version.systemDesign().requirements()
                    .forEach(requirement -> block.append("- ").append(requirement)
                            .append('\n'));
        }
        if (!version.systemDesign().constraints().isEmpty()) {
            block.append("Constraints:\n");
            version.systemDesign().constraints()
                    .forEach(constraint -> block.append("- ").append(constraint)
                            .append('\n'));
        }
        if (version.systemDesign().deliverable() != null) {
            block.append("Deliverable: ").append(version.systemDesign().deliverable())
                    .append('\n');
        }
        block.append("Submission types: ").append(version.systemDesign()
                .submissionTypes()).append('\n');
    }

    private static CodeTaskView firstCodeTask(VersionView version) {
        if (version.codeTasks().isEmpty()) {
            unusable("the source version has no code tasks");
        }
        return version.codeTasks().get(0);
    }

    private static void unusable(String reason) {
        throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.AI_NOT_APPLICABLE,
                "The source question has no usable content (" + reason + "). "
                        + "Save the draft first, then generate the variant.");
    }

    private String indexesOf(QcmView qcm) {
        StringBuilder indexes = new StringBuilder();
        for (int index = 0; index < qcm.options().size(); index++) {
            if (qcm.correctOptionIds().contains(qcm.options().get(index).id())) {
                if (!indexes.isEmpty()) {
                    indexes.append(',');
                }
                indexes.append(index);
            }
        }
        return indexes.toString();
    }

    /**
     * Binds the parsed model output to authoring input. Skills are copied
     * from the SOURCE version — the model never invents skill mappings.
     * Completeness is NOT re-checked here: a structurally valid block may
     * still be too sparse to publish, so omissions surface as a 422 from the
     * domain validator exactly like a hand-written incomplete draft.
     */
    private CreateQuestionRequest toCreateRequest(Question source, VersionView version,
            AiOutputParser.VariantDoc doc) {
        String statement = doc.statement() != null ? doc.statement() : version.statement();
        List<SkillWeightInput> skills = version.skills().stream()
                .map(entry -> new SkillWeightInput(entry.skillId(), entry.weight()))
                .toList();
        VersionContentInput content = switch (source.getType()) {
            case QCM -> new VersionContentInput(doc.title(), statement, fallback(doc.difficulty(),
                    version.difficulty()), doc.durationHintSec(), doc.points(), skills,
                    strictQcm(version, doc), null, null, null);
            case QROC -> new VersionContentInput(doc.title(), statement, fallback(doc.difficulty(),
                    version.difficulty()), doc.durationHintSec(), doc.points(), skills,
                    null, strictQroc(version, doc), null, null);
            case CODE, DEBUG -> new VersionContentInput(doc.title(), statement,
                    fallback(doc.difficulty(), version.difficulty()), doc.durationHintSec(),
                    doc.points(), skills, null, null, List.of(strictCodeTask(version, doc)),
                    null);
            case SYSTEM_DESIGN -> new VersionContentInput(doc.title(), statement,
                    fallback(doc.difficulty(), version.difficulty()), doc.durationHintSec(),
                    doc.points(), skills, null, null, null,
                    strictSystemDesign(version, doc));
            default -> throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.AI_NOT_APPLICABLE,
                    "Unsupported question type for variant generation.");
        };
        return new CreateQuestionRequest(source.getType(), source.getAntiCheatLevel(),
                questionService.tagsOf(source.getPublicId()), content);
    }

    /**
     * QCM answer keys must be structurally sound before persisting: options
     * exist, correct indexes resolve, SINGLE keeps one. Incomplete-but-parseable
     * output is a model failure (502), not a draft the recruiter wrote (422).
     */
    private static QcmInput strictQcm(VersionView version, AiOutputParser.VariantDoc doc) {
        if (version.qcm() == null) {
            unusable("the source QCM version has no options block");
        }
        if (doc.newOptions().isEmpty()) {
            invalidVariant("it has no options");
        }
        boolean single = version.qcm().mode() == ChoiceMode.SINGLE;
        List<Integer> correct = doc.correctOptions().stream().distinct().sorted().toList();
        if (correct.isEmpty()
                || correct.stream().anyMatch(index -> index >= doc.newOptions().size())
                || (single && correct.size() > 1)) {
            invalidVariant("its correct options do not resolve to the new options");
        }
        return new QcmInput(version.qcm().mode(), doc.newOptions().stream()
                .map(QcmOptionInput::new).toList(), correct, doc.explanation());
    }

    /**
     * QROC variants must carry a reference answer — a downstream deterministic
     * matcher exists only because one was authored. Falls back to the SOURCE
     * answer when the model omits it (paraphrase intent preserved); blank
     * would mean no evaluation possible, which is a model failure.
     */
    private static QrocInput strictQroc(VersionView version, AiOutputParser.VariantDoc doc) {
        if (version.qroc() == null) {
            unusable("the source QROC version has no answer block");
        }
        String expected = doc.expectedAnswer() != null ? doc.expectedAnswer()
                : version.qroc().expectedAnswer();
        if (expected == null || expected.isBlank()) {
            invalidVariant("it has no expected answer");
        }
        return new QrocInput(expected, doc.acceptedAnswers(),
                doc.caseSensitive() != null ? doc.caseSensitive()
                        : version.qroc().caseSensitive());
    }

    /**
     * SYSTEM_DESIGN variants must carry a brief: at least one requirement.
     * Omissions fall back to the SOURCE brief (the model only had to
     * rephrase); an absent brief everywhere is a model failure.
     */
    private static SystemDesignInput strictSystemDesign(VersionView version,
            AiOutputParser.VariantDoc doc) {
        if (version.systemDesign() == null) {
            unusable("the source system-design version has no brief block");
        }
        List<String> requirements =
                doc.requirements().isEmpty() ? version.systemDesign().requirements()
                        : doc.requirements();
        if (requirements.isEmpty()) {
            invalidVariant("it has no requirements");
        }
        List<String> constraints =
                doc.constraints().isEmpty() ? version.systemDesign().constraints()
                        : doc.constraints();
        String deliverable =
                doc.deliverable() != null ? doc.deliverable()
                        : version.systemDesign().deliverable();
        return new SystemDesignInput(requirements, constraints, deliverable,
                version.systemDesign().submissionTypes());
    }

    /**
     * CODE/DEBUG variants must carry a real task: the language always comes
     * from the SOURCE task, while the model supplies (or the mapping reuses)
     * starter code and the grader reference. An absent task block is a model
     * failure, not a hand-written draft (502, not 422).
     */
    private static CodeTaskInput strictCodeTask(VersionView version,
            AiOutputParser.VariantDoc doc) {
        CodeTaskView source = firstCodeTask(version);
        return new CodeTaskInput(source.language(),
                doc.starterCode() != null ? doc.starterCode() : source.starterCode(),
                doc.testBundleRef() != null ? doc.testBundleRef() : source.testBundleRef(),
                source.timeLimitSec(), source.memoryLimitMb(), source.hiddenTests());
    }

    private static void invalidVariant(String reason) {
        throw new LlmException(LlmException.Kind.INVALID_OUTPUT,
                "The generated variant is unusable: " + reason + ".");
    }

    private static int fallback(Integer generated, int source) {
        return generated != null ? generated : source;
    }
}
