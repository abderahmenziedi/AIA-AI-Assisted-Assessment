package com.acadelys.aia.workspace.infrastructure;

import com.acadelys.aia.workspace.domain.ApplicationNote;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

/** Application note persistence (org-scoped lookups only). */
public interface ApplicationNoteRepository extends JpaRepository<ApplicationNote, Long> {

    /** All notes of one application, newest first. */
    List<ApplicationNote> findByApplicationIdOrderByIdDesc(Long applicationId);

    Optional<ApplicationNote> findByPublicIdAndOrgId(String publicId, Long orgId);

    long countByApplicationId(Long applicationId);
}
