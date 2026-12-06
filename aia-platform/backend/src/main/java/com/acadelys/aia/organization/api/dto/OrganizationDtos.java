package com.acadelys.aia.organization.api.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Request/response models of the organization settings API. */
public final class OrganizationDtos {

    private OrganizationDtos() {
    }

    /**
     * Organization rename. The slug is immutable and never changes.
     *
     * @param name new display name
     */
    public record UpdateOrganizationRequest(
            @NotBlank @Size(max = 255) String name) {
    }

    /**
     * The organization as seen by its members.
     *
     * @param id   public ULID
     * @param name display name
     * @param slug immutable URL slug
     */
    public record OrganizationResponse(
            String id,
            String name,
            String slug) {
    }
}
