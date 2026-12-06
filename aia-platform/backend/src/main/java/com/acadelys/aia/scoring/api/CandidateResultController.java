package com.acadelys.aia.scoring.api;

import com.acadelys.aia.common.web.ClientIpResolver;
import com.acadelys.aia.scoring.api.dto.ScoreDtos;
import com.acadelys.aia.scoring.application.ScoreViewAssembler;
import com.acadelys.aia.session.application.SessionRuntimeService;
import com.acadelys.aia.session.application.SessionRuntimeService.SessionAccess;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Candidate-safe result (P9 §31/§36). The invitation token is the only
 * credential — ownership can never be forged by ids. The response exposes
 * aggregate percentages ONLY once a fully-evaluated score exists: no
 * verdicts, no thresholds, no answer keys, no hidden tests, no reviewer
 * notes, no configuration.
 */
@RestController
@RequestMapping("/api/v1/candidate/sessions")
@Tag(name = "Candidate result",
        description = "Aggregate assessment outcome for the candidate — token is the credential")
public class CandidateResultController {

    private final SessionRuntimeService runtimeService;
    private final ScoreViewAssembler assembler;
    private final ClientIpResolver clientIpResolver;

    public CandidateResultController(SessionRuntimeService runtimeService,
            ScoreViewAssembler assembler, ClientIpResolver clientIpResolver) {
        this.runtimeService = runtimeService;
        this.assembler = assembler;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping("/{token}/result")
    @SecurityRequirements
    @Operation(summary = "Candidate-safe assessment result",
            description = "PENDING until the evaluation is complete, then the overall and "
                    + "per-skill percentages. Never exposes verdicts, answer keys, hidden "
                    + "tests, penalties detail or reviewer material.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Result state"),
            @ApiResponse(responseCode = "404", description = "Unknown assessment"),
            @ApiResponse(responseCode = "429", description = "Rate limit hit")})
    public ScoreDtos.CandidateResultResponse result(@PathVariable("token") String token,
            HttpServletRequest request) {
        SessionAccess access = runtimeService.resolveSessionAccess(token,
                clientIpResolver.resolve(request));
        return assembler.candidateResult(access.sessionId());
    }
}
