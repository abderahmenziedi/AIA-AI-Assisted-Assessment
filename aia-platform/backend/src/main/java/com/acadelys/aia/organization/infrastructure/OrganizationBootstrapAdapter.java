package com.acadelys.aia.organization.infrastructure;

import com.acadelys.aia.common.security.port.OrganizationBootstrap;
import com.acadelys.aia.organization.domain.Organization;
import com.acadelys.aia.organization.domain.OrganizationMember;
import com.acadelys.aia.organization.domain.Role;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the initial workspace organization plus OWNER membership during
 * registration (architecture doc §8). Runs inside the registration
 * transaction: either user, organization and membership all exist, or none.
 */
@Component
public class OrganizationBootstrapAdapter implements OrganizationBootstrap {

    private static final int SLUG_MAX_BASE_LENGTH = 60;

    private final OrganizationRepository organizationRepository;
    private final OrganizationMemberRepository memberRepository;
    private final RoleRepository roleRepository;
    private final Clock clock;

    public OrganizationBootstrapAdapter(OrganizationRepository organizationRepository,
            OrganizationMemberRepository memberRepository, RoleRepository roleRepository, Clock clock) {
        this.organizationRepository = organizationRepository;
        this.memberRepository = memberRepository;
        this.roleRepository = roleRepository;
        this.clock = clock;
    }

    @Override
    @Transactional
    public BootstrapResult bootstrapInitialOrganization(Long userId, String fullName) {
        LocalDateTime now = LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        String publicId = UlidCreator.getUlid().toString();
        String name = fullName.isBlank() ? "Workspace" : fullName + "'s Workspace";
        Organization organization = organizationRepository.save(
                Organization.create(publicId, name, slugFor(fullName, publicId), now));
        Role owner = roleRepository.findByNameAndSystemTrue(Role.OWNER)
                .orElseThrow(() -> new IllegalStateException("System role OWNER is not seeded."));
        memberRepository.save(OrganizationMember.join(organization, userId, owner, now));
        return new BootstrapResult(organization.getId(), organization.getPublicId(),
                organization.getName(), owner.getName());
    }

    /** Readable, guaranteed-unique slug: normalized name + ULID suffix. */
    private static String slugFor(String fullName, String publicId) {
        String base = fullName.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-+)|(-+$)", "");
        if (base.length() > SLUG_MAX_BASE_LENGTH) {
            base = base.substring(0, SLUG_MAX_BASE_LENGTH);
        }
        String suffix = publicId.substring(publicId.length() - 8).toLowerCase(Locale.ROOT);
        return base.isBlank() ? "workspace-" + suffix : base + "-" + suffix;
    }
}
