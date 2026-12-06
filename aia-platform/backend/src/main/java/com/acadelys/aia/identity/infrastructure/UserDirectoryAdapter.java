package com.acadelys.aia.identity.infrastructure;

import com.acadelys.aia.common.security.port.UserDirectory;
import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Identity-module implementation of the {@link UserDirectory} port. Only
 * safe projections leave this adapter — never credentials or token data.
 */
@Component
public class UserDirectoryAdapter implements UserDirectory {

    private final UserRepository userRepository;

    public UserDirectoryAdapter(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, UserView> usersByIds(Collection<Long> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        return userRepository.findAllById(userIds).stream()
                .collect(Collectors.toMap(
                        user -> user.getId(),
                        user -> new UserView(
                                user.getId(),
                                user.getPublicId(),
                                user.getEmail(),
                                user.getFullName(),
                                user.getStatus().name())));
    }
}
