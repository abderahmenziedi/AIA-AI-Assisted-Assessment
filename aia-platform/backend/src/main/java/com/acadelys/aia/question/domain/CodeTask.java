package com.acadelys.aia.question.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Per-language execution material of a CODE/DEBUG question version
 * (architecture doc §11.2). {@code starterCode} doubles as the buggy code
 * of DEBUG questions. {@code testBundleRef} references the test bundle in
 * object storage — hidden tests are never stored in rows that could reach
 * a candidate API. Nothing is executed in this phase.
 */
@Entity
@Table(name = "code_tasks")
public class CodeTask {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "question_version_id", nullable = false, updatable = false)
    private Long questionVersionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "language", nullable = false, length = 30)
    private CodeLanguage language;

    @Column(name = "starter_code")
    private String starterCode;

    @Column(name = "test_bundle_ref", length = 500)
    private String testBundleRef;

    @Column(name = "test_visibility_json")
    private String testVisibilityJson;

    @Column(name = "limits_json")
    private String limitsJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    protected CodeTask() {
    }

    public CodeTask(Long questionVersionId, CodeLanguage language, String starterCode,
            String testBundleRef, String testVisibilityJson, String limitsJson, LocalDateTime now) {
        this.questionVersionId = questionVersionId;
        this.language = language;
        this.starterCode = starterCode;
        this.testBundleRef = testBundleRef;
        this.testVisibilityJson = testVisibilityJson;
        this.limitsJson = limitsJson;
        this.createdAt = now;
    }

    public Long getId() {
        return id;
    }

    public Long getQuestionVersionId() {
        return questionVersionId;
    }

    public CodeLanguage getLanguage() {
        return language;
    }

    public String getStarterCode() {
        return starterCode;
    }

    public String getTestBundleRef() {
        return testBundleRef;
    }

    public String getTestVisibilityJson() {
        return testVisibilityJson;
    }

    public String getLimitsJson() {
        return limitsJson;
    }
}
