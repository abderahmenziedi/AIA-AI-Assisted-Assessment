package com.acadelys.aia.liveinterview.api;

import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.port.CandidateAccessAuthenticator;
import com.acadelys.aia.common.security.port.CandidateAccessAuthenticator.CandidateAccess;
import com.acadelys.aia.liveinterview.domain.LiveInterview;
import com.acadelys.aia.liveinterview.domain.LiveInterviewStatus;
import com.acadelys.aia.liveinterview.infrastructure.LiveInterviewRepository;
import java.util.EnumSet;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Public candidate entry to the live interview room.
 *
 * <p>The invitation token travels in the {@code X-Invitation-Token} header,
 * never in the URL. Unknown tokens and applications without an open
 * interview both answer 404 so that ids cannot be enumerated.</p>
 */
@RestController
@RequestMapping("/api/v1/candidate/live-interviews")
public class CandidateLiveInterviewController {

    static final String INVITATION_TOKEN_HEADER = "X-Invitation-Token";

    private static final Set<LiveInterviewStatus> CANDIDATE_VISIBLE = EnumSet.of(
            LiveInterviewStatus.SCHEDULED,
            LiveInterviewStatus.LOBBY,
            LiveInterviewStatus.LIVE,
            LiveInterviewStatus.PAUSED);

    private final CandidateAccessAuthenticator candidateAccessAuthenticator;
    private final LiveInterviewRepository interviewRepository;

    public CandidateLiveInterviewController(CandidateAccessAuthenticator candidateAccessAuthenticator,
            LiveInterviewRepository interviewRepository) {
        this.candidateAccessAuthenticator = candidateAccessAuthenticator;
        this.interviewRepository = interviewRepository;
    }

    @GetMapping("/current")
    @Transactional(readOnly = true)
    public CandidateLiveInterviewView current(
            @RequestHeader(value = INVITATION_TOKEN_HEADER, required = false) String invitationToken) {
        CandidateAccess candidate = candidateAccessAuthenticator.authenticate(invitationToken)
                .orElseThrow(this::notAvailable);
        LiveInterview interview = interviewRepository
                .findByApplicationIdAndStatusIn(candidate.applicationId(), CANDIDATE_VISIBLE)
                .orElseThrow(this::notAvailable);
        return new CandidateLiveInterviewView(interview.getPublicId(), interview.getStatus(),
                interview.getDurationMinutes());
    }

    private ApiException notAvailable() {
        return new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                "No live interview is available for this invitation.");
    }

    /** Candidate-safe projection: no organization, interviewer or internal ids. */
    public record CandidateLiveInterviewView(String interviewId, LiveInterviewStatus status,
            int durationMinutes) {
    }
}
