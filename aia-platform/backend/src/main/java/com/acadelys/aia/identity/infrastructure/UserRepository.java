package com.acadelys.aia.identity.infrastructure;

import com.acadelys.aia.identity.domain.AuthProvider;
import com.acadelys.aia.identity.domain.User;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Persistence for {@link User}. Emails are stored normalized (lower-case),
 * so lookups always receive normalized input from the application layer;
 * the unique index plus case-insensitive collation act as the backstop.
 */
public interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByEmail(String normalizedEmail);

    boolean existsByEmail(String normalizedEmail);

    Optional<User> findByPublicId(String publicId);

    /**
     * The account bound to an OAuth2 identity (B4). Uniqueness of the pair is
     * enforced at the database level (V18 index) and used by the SSO linker
     * to stop one OIDC identity from minting a second account after the
     * provider-side email changes.
     */
    Optional<User> findByAuthProviderAndAuthProviderSubject(AuthProvider authProvider, String subject);
}
