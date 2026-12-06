package com.acadelys.aia.candidate.domain;

import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import org.springframework.http.HttpStatus;

/**
 * Invitation — the secure, single-use entry mechanism into an assessment
 * process. Only the SHA-256 hash of the token is persisted; the raw token
 * exists solely in the URL returned once at creation/resend time. A revoked
 * or expired invitation can never become active again.
 */
@Entity
@Table(name = "invitations")
public class Invitation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, updatable = false, length = 26)
    private String publicId;

    @Column(name = "org_id", nullable = false, updatable = false)
    private Long orgId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private Long applicationId;

    /** SHA-256 hex of the raw token — never the token itself. */
    @Column(name = "token_hash", nullable = false, updatable = false, length = 64)
    private String tokenHash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private InvitationStatus status;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private LocalDateTime expiresAt;

    @Column(name = "sent_at")
    private LocalDateTime sentAt;

    @Column(name = "opened_at")
    private LocalDateTime openedAt;

    @Column(name = "consumed_at")
    private LocalDateTime consumedAt;

    @Column(name = "revoked_at")
    private LocalDateTime revokedAt;

    /** How many relances (reissues) replaced this invitation so far. */
    @Column(name = "reminder_count", nullable = false)
    private int reminderCount;

    /** Dispatch time of the most recent reminder for this invitation. */
    @Column(name = "last_reminder_at")
    private LocalDateTime lastReminderAt;

    @Column(name = "created_by", nullable = false, updatable = false)
    private Long createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    protected Invitation() {
    }

    public static Invitation create(String publicId, Long orgId, Long applicationId, String tokenHash,
            LocalDateTime expiresAt, Long createdBy, LocalDateTime now) {
        return create(publicId, orgId, applicationId, tokenHash, expiresAt, createdBy, now, 0);
    }

    /**
     * Creates an invitation that already carries part of its application's
     * reminder budget. The reminder sweep uses this so the count survives a
     * reissue: otherwise every fresh single-use token would reset the
     * counter to zero and the {@code max} cap would never be reached.
     */
    public static Invitation create(String publicId, Long orgId, Long applicationId, String tokenHash,
            LocalDateTime expiresAt, Long createdBy, LocalDateTime now, int reminderCount) {
        Invitation invitation = new Invitation();
        invitation.publicId = publicId;
        invitation.orgId = orgId;
        invitation.applicationId = applicationId;
        invitation.tokenHash = tokenHash;
        invitation.status = InvitationStatus.PENDING;
        invitation.expiresAt = expiresAt;
        invitation.createdBy = createdBy;
        invitation.createdAt = now;
        invitation.reminderCount = reminderCount;
        return invitation;
    }

    /** Delivery dispatched (notification port ran). */
    public void markSent(LocalDateTime now) {
        this.status = InvitationStatus.SENT;
        this.sentAt = now;
        this.updatedAt = now;
    }

    /** First open of the invitation page by the candidate. */
    public void markOpened(LocalDateTime now) {
        if (status == InvitationStatus.SENT || status == InvitationStatus.PENDING) {
            this.status = InvitationStatus.OPENED;
            this.openedAt = now;
            this.updatedAt = now;
        }
    }

    /**
     * Revocation: the token becomes unusable immediately and permanently.
     * Only an active (not yet consumed/expired/revoked) invitation can be
     * revoked.
     */
    public void revoke(LocalDateTime now) {
        if (!status.isActive()) {
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.INVITATION_NOT_ACTIVE,
                    "Only an active invitation can be revoked.");
        }
        this.status = InvitationStatus.REVOKED;
        this.revokedAt = now;
        this.updatedAt = now;
    }

    /** Lazy expiry transition, applied when a read finds the deadline past. */
    public void expire(LocalDateTime now) {
        if (status.isActive()) {
            this.status = InvitationStatus.EXPIRED;
            this.updatedAt = now;
        }
    }

    /** Whether the deadline has passed while the invitation was still live. */
    public boolean isExpired(LocalDateTime now) {
        return status.isActive() && !expiresAt.isAfter(now);
    }

    /**
     * Status as it should be reported right now: an active invitation whose
     * deadline passed reads as EXPIRED even before the lazy transition is
     * persisted.
     */
    public InvitationStatus effectiveStatus(LocalDateTime now) {
        return isExpired(now) ? InvitationStatus.EXPIRED : status;
    }

    /**
     * A relance replaces this invitation (resend policy A): record the
     * reminder on the invitation being superseded so history is complete.
     */
    public void recordReminder(LocalDateTime now) {
        this.reminderCount = reminderCount + 1;
        this.lastReminderAt = now;
        this.updatedAt = now;
    }

    public Long getId() {
        return id;
    }

    public String getPublicId() {
        return publicId;
    }

    public Long getOrgId() {
        return orgId;
    }

    public Long getApplicationId() {
        return applicationId;
    }

    public String getTokenHash() {
        return tokenHash;
    }

    public InvitationStatus getStatus() {
        return status;
    }

    public LocalDateTime getExpiresAt() {
        return expiresAt;
    }

    public LocalDateTime getSentAt() {
        return sentAt;
    }

    public LocalDateTime getOpenedAt() {
        return openedAt;
    }

    public LocalDateTime getConsumedAt() {
        return consumedAt;
    }

    public LocalDateTime getRevokedAt() {
        return revokedAt;
    }

    public int getReminderCount() {
        return reminderCount;
    }

    public LocalDateTime getLastReminderAt() {
        return lastReminderAt;
    }

    public Long getCreatedBy() {
        return createdBy;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }
}
