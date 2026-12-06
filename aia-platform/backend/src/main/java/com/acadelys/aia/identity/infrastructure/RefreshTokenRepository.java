package com.acadelys.aia.identity.infrastructure;

import com.acadelys.aia.identity.domain.RefreshToken;
import com.acadelys.aia.identity.domain.RefreshTokenStatus;
import java.time.LocalDateTime;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Persistence for {@link RefreshToken}. Lookups are always by SHA-256 hash;
 * the raw token value never reaches the persistence layer.
 */
public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    Optional<RefreshToken> findByTokenHash(String tokenHash);

    /** Revokes every non-revoked token of a family (theft response, logout). */
    @Modifying(clearAutomatically = true)
    @Query("""
            UPDATE RefreshToken t
            SET t.status = :revoked, t.revokedAt = :now
            WHERE t.familyId = :familyId AND t.status <> :revoked
            """)
    int revokeFamily(@Param("familyId") String familyId,
            @Param("now") LocalDateTime now,
            @Param("revoked") RefreshTokenStatus revoked);
}
