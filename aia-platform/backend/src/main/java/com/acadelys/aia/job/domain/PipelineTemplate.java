package com.acadelys.aia.job.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;

/**
 * Reusable pipeline definition stored as a self-contained JSON document.
 * Templates never share mutable step rows with job pipelines: creating a
 * pipeline from a template copies the definition into fresh draft steps,
 * and saving a template snapshots the source version's steps.
 */
@Entity
@Table(name = "pipeline_templates")
public class PipelineTemplate {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    /** NULL for future system-provided templates. */
    @Column(name = "org_id", updatable = false)
    private Long orgId;

    @Column(name = "name", nullable = false, length = 160)
    private String name;

    @Column(name = "description")
    private String description;

    @Column(name = "definition_json", nullable = false)
    private String definitionJson;

    @Column(name = "created_by", updatable = false)
    private Long createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected PipelineTemplate() {
    }

    public PipelineTemplate(String publicId, Long orgId, String name, String description,
            String definitionJson, Long createdBy, LocalDateTime now) {
        this.publicId = publicId;
        this.orgId = orgId;
        this.name = name;
        this.description = description;
        this.definitionJson = definitionJson;
        this.createdBy = createdBy;
        this.createdAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public Long getOrgId() {
        return orgId;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public String getDefinitionJson() {
        return definitionJson;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
