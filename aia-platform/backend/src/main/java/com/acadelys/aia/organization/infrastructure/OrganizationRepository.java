package com.acadelys.aia.organization.infrastructure;

import com.acadelys.aia.organization.domain.Organization;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Persistence for {@link Organization}.
 */
public interface OrganizationRepository extends JpaRepository<Organization, Long> {

    Optional<Organization> findByPublicId(String publicId);

    boolean existsBySlug(String slug);
}
