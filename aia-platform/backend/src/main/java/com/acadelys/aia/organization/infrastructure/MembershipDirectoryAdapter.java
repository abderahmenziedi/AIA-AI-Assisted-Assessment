package com.acadelys.aia.organization.infrastructure;

import com.acadelys.aia.common.security.OrgContext;
import com.acadelys.aia.common.security.Permission;
import com.acadelys.aia.common.security.port.MembershipDirectory;
import com.acadelys.aia.organization.domain.OrganizationMember;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Organization-module implementation of {@link MembershipDirectory}. Maps
 * stored permission strings to the code-defined {@link Permission} catalog;
 * unknown strings (e.g. after a rollback) are ignored with a warning rather
 * than granting anything.
 */
@Component
public class MembershipDirectoryAdapter implements MembershipDirectory {

    private static final Logger log = LoggerFactory.getLogger(MembershipDirectoryAdapter.class);

    private final OrganizationMemberRepository memberRepository;

    public MembershipDirectoryAdapter(OrganizationMemberRepository memberRepository) {
        this.memberRepository = memberRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrgContext> resolveContext(Long userId, String orgPublicId) {
        return memberRepository.findActiveMembership(userId, orgPublicId)
                .map(this::toContext);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<OrgContext> resolveContextByOrgId(Long userId, Long orgId) {
        return memberRepository.findActiveMembershipByOrgId(userId, orgId)
                .map(this::toContext);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MembershipView> membershipsOf(Long userId) {
        return memberRepository.findActiveByUserId(userId).stream()
                .map(member -> new MembershipView(
                        member.getOrganization().getPublicId(),
                        member.getOrganization().getName(),
                        member.getRole().getName()))
                .toList();
    }

    private OrgContext toContext(OrganizationMember member) {
        Set<Permission> permissions = member.getRole().getPermissions().stream()
                .flatMap(name -> {
                    try {
                        return java.util.stream.Stream.of(Permission.valueOf(name));
                    } catch (IllegalArgumentException unknown) {
                        log.warn("Ignoring unknown permission '{}' on role {}", name, member.getRole().getName());
                        return java.util.stream.Stream.empty();
                    }
                })
                .collect(Collectors.toUnmodifiableSet());
        return new OrgContext(
                member.getOrganization().getId(),
                member.getOrganization().getPublicId(),
                member.getOrganization().getName(),
                member.getRole().getName(),
                permissions);
    }
}
