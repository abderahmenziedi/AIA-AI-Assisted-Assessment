package com.acadelys.aia.organization.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.security.OrgContext;
import com.acadelys.aia.organization.api.dto.OrganizationDtos.OrganizationResponse;
import com.acadelys.aia.organization.api.dto.OrganizationDtos.UpdateOrganizationRequest;
import com.acadelys.aia.organization.domain.Organization;
import com.acadelys.aia.organization.infrastructure.OrganizationRepository;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Organization settings (P14). All operations resolve the organization
 * from the TRUSTED tenant context (validated membership), never from the
 * client-supplied path segment alone.
 */
@Service
public class OrganizationService {

    private final OrganizationRepository organizationRepository;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final Clock clock;

    public OrganizationService(OrganizationRepository organizationRepository,
            AuditService auditService, CurrentContext currentContext, Clock clock) {
        this.organizationRepository = organizationRepository;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    /** Renames the active organization; the slug stays unchanged. */
    @Transactional
    public OrganizationResponse rename(UpdateOrganizationRequest request) {
        OrgContext context = currentContext.requireOrganization();
        Long userId = currentContext.requireUser().id();
        Organization organization = organizationRepository.findById(context.orgId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND,
                        ErrorCodes.RESOURCE_NOT_FOUND, "The organization does not exist."));

        String previousName = organization.getName();
        organization.rename(request.name().trim(), LocalDateTime.now(clock));

        auditService.recordEntityEvent(AuditActions.ORGANIZATION_UPDATED, userId,
                organization.getId(), "ORGANIZATION", organization.getPublicId(),
                Map.of("previousName", previousName, "newName", organization.getName()));
        return new OrganizationResponse(organization.getPublicId(), organization.getName(),
                organization.getSlug());
    }
}
