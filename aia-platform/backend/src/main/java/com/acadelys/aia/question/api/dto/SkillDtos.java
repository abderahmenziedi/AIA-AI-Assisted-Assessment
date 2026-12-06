package com.acadelys.aia.question.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDateTime;

/** Request/response models of the skill taxonomy API. */
public final class SkillDtos {

    private SkillDtos() {
    }

    /**
     * Skill creation. The slug is derived server-side from the name.
     *
     * @param name        display name ("Spring Boot")
     * @param category    optional grouping label ("Backend")
     * @param description optional description
     */
    public record CreateSkillRequest(
            @NotBlank @Size(min = 2, max = 120) String name,
            @Size(max = 120) String category,
            @Size(max = 2_000) String description) {
    }

    /**
     * Skill update; renaming re-derives the slug (uniqueness enforced).
     *
     * @param name        display name
     * @param category    optional grouping label
     * @param description optional description
     */
    public record UpdateSkillRequest(
            @NotBlank @Size(min = 2, max = 120) String name,
            @Size(max = 120) String category,
            @Size(max = 2_000) String description) {
    }

    /**
     * Skill representation.
     *
     * @param id          public ULID
     * @param name        display name
     * @param slug        normalized identity
     * @param category    grouping label, nullable
     * @param description description, nullable
     * @param archived    archive flag (archived skills leave pickers but
     *                    keep resolving in history)
     * @param createdAt   creation timestamp
     * @param updatedAt   last update timestamp, nullable
     */
    public record SkillResponse(
            String id,
            String name,
            String slug,
            String category,
            String description,
            boolean archived,
            LocalDateTime createdAt,
            LocalDateTime updatedAt) {
    }
}
