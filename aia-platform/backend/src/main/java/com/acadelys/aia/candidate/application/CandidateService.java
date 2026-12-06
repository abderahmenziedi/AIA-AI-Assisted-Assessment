package com.acadelys.aia.candidate.application;

import com.acadelys.aia.candidate.api.dto.CandidateDetailResponse;
import com.acadelys.aia.candidate.api.dto.CandidateStatsResponse;
import com.acadelys.aia.candidate.api.dto.CandidateSummaryResponse;
import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.ApplicationStatus;
import com.acadelys.aia.candidate.domain.Candidate;
import com.acadelys.aia.candidate.domain.InvitationStatus;
import com.acadelys.aia.candidate.infrastructure.ApplicationRepository;
import com.acadelys.aia.candidate.infrastructure.CandidateOrgActivity;
import com.acadelys.aia.candidate.infrastructure.CandidateRepository;
import com.acadelys.aia.candidate.infrastructure.InvitationRepository;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.web.PageResponse;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Org-facing candidate reads. Candidates are global identity rows, but
 * every operation here goes through the applications bridge: the caller's
 * organization can only ever see candidates it has applications with
 * (architecture doc §11.5) — a candidate public id alone never resolves.
 */
@Service
public class CandidateService {

    private static final Map<String, String> SORT_WHITELIST = Map.of(
            "createdAt", "createdAt",
            "fullName", "fullName",
            "email", "email");

    private static final int MAX_PAGE_SIZE = 100;

    private final CandidateRepository candidateRepository;
    private final ApplicationRepository applicationRepository;
    private final InvitationRepository invitationRepository;
    private final ApplicationAssembler assembler;
    private final CurrentContext currentContext;
    private final Clock clock;

    public CandidateService(CandidateRepository candidateRepository,
            ApplicationRepository applicationRepository, InvitationRepository invitationRepository,
            ApplicationAssembler assembler, CurrentContext currentContext, Clock clock) {
        this.candidateRepository = candidateRepository;
        this.applicationRepository = applicationRepository;
        this.invitationRepository = invitationRepository;
        this.assembler = assembler;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResponse<CandidateSummaryResponse> list(int page, int size, String sort,
            String direction, String search) {
        Long orgId = currentContext.requireOrganization().orgId();
        Pageable pageable = PageRequest.of(Math.max(page, 0), clampSize(size), buildSort(sort, direction));
        Page<Candidate> candidates = candidateRepository.searchVisible(orgId, likePattern(search), pageable);

        Map<Long, CandidateOrgActivity> activity = candidates.isEmpty() ? Map.of()
                : candidateRepository.orgActivity(orgId,
                        candidates.getContent().stream().map(Candidate::getId).toList())
                        .stream()
                        .collect(Collectors.toMap(CandidateOrgActivity::candidateId, Function.identity()));

        return PageResponse.of(candidates.map(candidate -> {
            CandidateOrgActivity candidateActivity = activity.get(candidate.getId());
            return new CandidateSummaryResponse(
                    candidate.getPublicId(),
                    candidate.getFullName(),
                    candidate.getEmail(),
                    candidateActivity == null ? 0 : candidateActivity.applicationCount(),
                    candidateActivity == null ? null : candidateActivity.lastActivityAt(),
                    candidate.getCreatedAt());
        }));
    }

    @Transactional(readOnly = true)
    public CandidateDetailResponse get(String candidatePublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        Candidate candidate = requireVisible(candidatePublicId, orgId);
        List<Application> applications =
                applicationRepository.findByCandidateIdAndOrgIdOrderByCreatedAtDesc(candidate.getId(), orgId);
        return new CandidateDetailResponse(
                candidate.getPublicId(),
                candidate.getFullName(),
                candidate.getEmail(),
                candidate.getPhone(),
                candidate.getCreatedAt(),
                assembler.toResponses(applications, Map.of(candidate.getId(), candidate)));
    }

    /** Real funnel numbers for the recruiter overview — nothing invented. */
    @Transactional(readOnly = true)
    public CandidateStatsResponse stats() {
        Long orgId = currentContext.requireOrganization().orgId();
        return new CandidateStatsResponse(
                candidateRepository.countVisible(orgId),
                invitationRepository.countByOrgIdAndStatusInAndExpiresAtAfter(orgId,
                        Set.of(InvitationStatus.PENDING, InvitationStatus.SENT, InvitationStatus.OPENED),
                        LocalDateTime.now(clock)),
                applicationRepository.countByOrgIdAndStatus(orgId, ApplicationStatus.ACCEPTED));
    }

    private Candidate requireVisible(String candidatePublicId, Long orgId) {
        return candidateRepository.findVisibleByPublicId(candidatePublicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "The candidate does not exist in this organization."));
    }

    private static int clampSize(int size) {
        return Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
    }

    private static Sort buildSort(String sort, String direction) {
        String property = SORT_WHITELIST.getOrDefault(sort, "createdAt");
        Sort.Direction dir = "asc".equalsIgnoreCase(direction) ? Sort.Direction.ASC : Sort.Direction.DESC;
        return Sort.by(dir, property).and(Sort.by(Sort.Direction.DESC, "id"));
    }

    /** Escapes LIKE wildcards so search terms are always literal text. */
    static String likePattern(String search) {
        if (search == null || search.isBlank()) {
            return null;
        }
        String escaped = search.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
