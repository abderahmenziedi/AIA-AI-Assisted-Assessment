package com.acadelys.aia.organization.infrastructure;

import com.acadelys.aia.organization.domain.Role;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Persistence for {@link Role}.
 */
public interface RoleRepository extends JpaRepository<Role, Long> {

    Optional<Role> findByNameAndSystemTrue(String name);
}
