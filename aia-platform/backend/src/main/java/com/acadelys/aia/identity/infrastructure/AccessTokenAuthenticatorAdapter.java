package com.acadelys.aia.identity.infrastructure;

import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.port.AccessTokenAuthenticator;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Identity-module implementation of the {@link AccessTokenAuthenticator}
 * port. Beyond JWT validation it enforces account liveness: the user must
 * still exist, be ACTIVE, and the token's {@code ver} claim must match the
 * current {@code token_version} (server-side revocation on suspension or
 * credential events).
 */
@Component
public class AccessTokenAuthenticatorAdapter implements AccessTokenAuthenticator {

    private final JwtService jwtService;
    private final UserRepository userRepository;

    public AccessTokenAuthenticatorAdapter(JwtService jwtService, UserRepository userRepository) {
        this.jwtService = jwtService;
        this.userRepository = userRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<AuthenticatedUser> authenticate(String rawToken) {
        return jwtService.parseAccessToken(rawToken)
                .flatMap(claims -> userRepository.findByPublicId(claims.getSubject())
                        .filter(user -> user.isActive())
                        .filter(user -> {
                            Integer version = claims.get(JwtService.CLAIM_VERSION, Integer.class);
                            return version != null && version == user.getTokenVersion();
                        })
                        .map(user -> new AuthenticatedUser(
                                user.getId(),
                                user.getPublicId(),
                                user.getEmail(),
                                user.getFullName(),
                                user.isPlatformAdmin())));
    }
}
