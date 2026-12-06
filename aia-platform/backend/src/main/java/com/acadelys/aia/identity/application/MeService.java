package com.acadelys.aia.identity.application;

import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.port.MembershipDirectory;
import com.acadelys.aia.identity.domain.User;
import com.acadelys.aia.identity.infrastructure.UserRepository;
import java.util.List;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Assembles the safe current-user representation for {@code GET /api/v1/me}:
 * profile fields plus organization memberships. No security material ever
 * leaves this service.
 */
@Service
public class MeService {

    private final UserRepository userRepository;
    private final MembershipDirectory membershipDirectory;

    public MeService(UserRepository userRepository, MembershipDirectory membershipDirectory) {
        this.userRepository = userRepository;
        this.membershipDirectory = membershipDirectory;
    }

    @Transactional(readOnly = true)
    public CurrentUser currentUser(AuthenticatedUser principal) {
        User user = userRepository.findById(principal.id())
                .orElseThrow(() -> new AuthenticationCredentialsNotFoundException("Unknown user."));
        return new CurrentUser(user, membershipDirectory.membershipsOf(user.getId()));
    }

    /**
     * The authenticated user and their ACTIVE memberships.
     *
     * @param user        entity (mapped to a safe DTO by the controller)
     * @param memberships safe membership projections
     */
    public record CurrentUser(User user, List<MembershipDirectory.MembershipView> memberships) {

        public CurrentUser {
            memberships = List.copyOf(memberships);
        }
    }
}
