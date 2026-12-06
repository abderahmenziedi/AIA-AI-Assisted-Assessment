package com.acadelys.aia.question.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Locale;

/**
 * Normalized discovery tag on the question head. Tags are slugs: lowercase,
 * dash-separated — "Spring Boot" and "spring-boot" are the same tag, so
 * duplicates differing only by capitalization cannot exist.
 */
@Entity
@Table(name = "question_tags")
public class QuestionTag {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "question_id", nullable = false, updatable = false)
    private Long questionId;

    @Column(name = "tag", nullable = false, length = 60)
    private String tag;

    protected QuestionTag() {
    }

    public QuestionTag(Long questionId, String rawTag) {
        this.questionId = questionId;
        this.tag = normalize(rawTag);
    }

    public static String normalize(String rawTag) {
        return rawTag.trim().toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9+#.]+", "-")
                .replaceAll("(^-+)|(-+$)", "");
    }

    public Long getId() {
        return id;
    }

    public Long getQuestionId() {
        return questionId;
    }

    public String getTag() {
        return tag;
    }
}
