package com.acadelys.aia.organization.application;

import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.security.port.UserDirectory;
import com.acadelys.aia.organization.infrastructure.OrganizationMemberRepository;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Member listing for the active organization. Demonstrates the tenant
 * pattern all future modules follow: the organization id comes from the
 * validated {@link CurrentContext} — never from client input — so queries
 * are structurally scoped to the caller's tenant.
 */
@Service
public class MemberQueryService {

    private final OrganizationMemberRepository memberRepository;
    private final UserDirectory userDirectory;
    private final CurrentContext currentContext;

    public MemberQueryService(OrganizationMemberRepository memberRepository,
            UserDirectory userDirectory, CurrentContext currentContext) {
        this.memberRepository = memberRepository;
        this.userDirectory = userDirectory;
        this.currentContext = currentContext;
    }

    @Transactional(readOnly = true)
    public List<MemberView> listMembersOfActiveOrganization() {
        Long orgId = currentContext.requireOrganization().orgId();
        var members = memberRepository.findAllByOrgId(orgId);
        Map<Long, UserDirectory.UserView> users = userDirectory.usersByIds(
                members.stream().map(member -> member.getUserId()).collect(Collectors.toSet()));
        return members.stream()
                .map(member -> {
                    UserDirectory.UserView user = users.get(member.getUserId());
                    return new MemberView(
                            user == null ? null : user.publicId(),
                            user == null ? null : user.fullName(),
                            user == null ? null : user.email(),
                            member.getRole().getName(),
                            member.getStatus().name(),
                            member.getCreatedAt().toString());
                })
                .toList();
    }

    /**
     * Safe member projection.
     *
     * @param userId   public ULID of the member's user account
     * @param fullName member display name
     * @param email    member email
     * @param role     role inside the organization
     * @param status   membership status
     * @param joinedAt ISO timestamp of membership creation (UTC)
     */
    public record MemberView(String userId, String fullName, String email,
            String role, String status, String joinedAt) {
    }
}
