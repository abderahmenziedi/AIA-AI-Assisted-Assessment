package com.acadelys.aia.question.domain;

import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import org.springframework.http.HttpStatus;

/**
 * Append-only content history of a question (architecture doc §11.10 D2).
 * Only DRAFT versions are editable; PUBLISHED versions are frozen forever —
 * pipeline bindings and future candidate sessions pin these rows, so
 * mutating one would rewrite what a candidate actually saw. ARCHIVED marks
 * superseded published versions; they stay readable.
 *
 * <p>JSON columns follow the §11.9 policy: {@code optionsJson} renders QCM
 * choices, {@code answerKeyJson} is the server-side answer key (never
 * serialized into candidate-facing DTOs) and {@code gradingSpecJson} holds
 * type-specific evaluation configuration.</p>
 */
@Entity
@Table(name = "question_versions")
public class QuestionVersion {

    /** DRAFT → PUBLISHED → ARCHIVED; only DRAFT is editable. */
    public enum Status {
        DRAFT,
        PUBLISHED,
        ARCHIVED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "question_id", nullable = false, updatable = false)
    private Long questionId;

    @Column(name = "version_no", nullable = false, updatable = false)
    private int versionNo;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private Status status;

    @Column(name = "title", nullable = false, length = 200)
    private String title;

    @Column(name = "statement")
    private String statement;

    /** Controlled scale 1 Beginner … 4 Expert (DB check constraint). */
    @Column(name = "difficulty", nullable = false)
    private int difficulty;

    @Column(name = "duration_hint_sec")
    private Integer durationHintSec;

    @Column(name = "options_json")
    private String optionsJson;

    @Column(name = "answer_key_json")
    private String answerKeyJson;

    @Column(name = "grading_spec_json")
    private String gradingSpecJson;

    @Column(name = "created_by", nullable = false, updatable = false)
    private Long createdBy;

    @Column(name = "published_at")
    private LocalDateTime publishedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected QuestionVersion() {
    }

    private QuestionVersion(Long questionId, int versionNo, Long createdBy, LocalDateTime now) {
        this.questionId = questionId;
        this.versionNo = versionNo;
        this.status = Status.DRAFT;
        // Placeholder values so the row is insertable before the content is
        // applied in the same transaction (title is NOT NULL by design).
        this.title = "";
        this.difficulty = 2;
        this.createdBy = createdBy;
        this.createdAt = now;
    }

    public static QuestionVersion draft(Long questionId, int versionNo, Long createdBy,
            LocalDateTime now) {
        return new QuestionVersion(questionId, versionNo, createdBy, now);
    }

    /** Guard used by every editing path: only drafts may change. */
    public void requireDraft() {
        if (status != Status.DRAFT) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.VERSION_IMMUTABLE,
                    "Question version " + versionNo + " is " + status
                            + " and immutable. Create a new draft version instead.");
        }
    }

    /** Replaces the draft's content; structurally unreachable when published. */
    public void updateContent(String newTitle, String newStatement, int newDifficulty,
            Integer newDurationHintSec, String newOptionsJson, String newAnswerKeyJson,
            String newGradingSpecJson, LocalDateTime now) {
        requireDraft();
        this.title = newTitle;
        this.statement = newStatement;
        this.difficulty = newDifficulty;
        this.durationHintSec = newDurationHintSec;
        this.optionsJson = newOptionsJson;
        this.answerKeyJson = newAnswerKeyJson;
        this.gradingSpecJson = newGradingSpecJson;
        this.updatedAt = now;
    }

    /** Publishes this draft; from now on the version is immutable. */
    public void publish(LocalDateTime now) {
        requireDraft();
        this.status = Status.PUBLISHED;
        this.publishedAt = now;
        this.updatedAt = now;
    }

    /** Marks a superseded published version; it remains readable. */
    public void archiveSuperseded(LocalDateTime now) {
        if (status != Status.PUBLISHED) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                    "Only a published version can be archived.");
        }
        this.status = Status.ARCHIVED;
        this.updatedAt = now;
    }

    public boolean isDraft() {
        return status == Status.DRAFT;
    }

    public boolean isPublished() {
        return status == Status.PUBLISHED;
    }

    public Long getId() {
        return id;
    }

    public Long getQuestionId() {
        return questionId;
    }

    public int getVersionNo() {
        return versionNo;
    }

    public Status getStatus() {
        return status;
    }

    public String getTitle() {
        return title;
    }

    public String getStatement() {
        return statement;
    }

    public int getDifficulty() {
        return difficulty;
    }

    public Integer getDurationHintSec() {
        return durationHintSec;
    }

    public String getOptionsJson() {
        return optionsJson;
    }

    public String getAnswerKeyJson() {
        return answerKeyJson;
    }

    public String getGradingSpecJson() {
        return gradingSpecJson;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public LocalDateTime getPublishedAt() {
        return publishedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
