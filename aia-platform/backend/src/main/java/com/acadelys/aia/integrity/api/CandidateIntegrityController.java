package com.acadelys.aia.integrity.api;

import com.acadelys.aia.common.web.ClientIpResolver;
import com.acadelys.aia.integrity.application.IntegritySignalService;
import com.acadelys.aia.integrity.application.IntegrityRuleService;
import com.acadelys.aia.session.application.SessionRuntimeService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Candidate-runtime integrity endpoints. The candidate runtime is keyed by
 * the CONSUMED invitation token (resolved by {@link SessionRuntimeService});
 * signals carry no answer content and are sanitized server-side. Rules and
 * thresholds are never exposed to candidates.
 */
@RestController
@RequestMapping("/api/v1/candidate/sessions")
@Tag(name = "Candidate integrity",
        description = "Behavior signal ingestion for the assessment runtime (token-authenticated)")
public class CandidateIntegrityController {

    private final SessionRuntimeService sessionRuntimeService;
    private final IntegritySignalService signalService;
    private final IntegrityRuleService ruleService;
    private final ClientIpResolver clientIpResolver;

    public CandidateIntegrityController(SessionRuntimeService sessionRuntimeService,
            IntegritySignalService signalService, IntegrityRuleService ruleService,
            ClientIpResolver clientIpResolver) {
        this.sessionRuntimeService = sessionRuntimeService;
        this.signalService = signalService;
        this.ruleService = ruleService;
        this.clientIpResolver = clientIpResolver;
    }

    @GetMapping("/{token}/integrity-status")
    @Operation(summary = "Integrity monitoring status",
            description = "Whether the current session is monitored. Deliberately opaque: "
                    + "no rule types, thresholds or severities are exposed.")
    @ApiResponse(responseCode = "200", description = "Status")
    public IntegrityDtos.CandidateIntegrityStatus status(@PathVariable("token") String token,
            HttpServletRequest request) {
        var access = sessionRuntimeService.resolveSessionAccess(token,
                clientIpResolver.resolve(request));
        ruleService.ensureDefaults(access.orgId());
        return new IntegrityDtos.CandidateIntegrityStatus(true);
    }

    @PostMapping("/{token}/integrity-signals")
    @Operation(summary = "Submit integrity signals",
            description = "Batched behavior signals (focus loss, paste, rapid submit…). "
                    + "Payloads are sanitized server-side; unknown fields are dropped.")
    @ApiResponse(responseCode = "202", description = "Signals accepted")
    public ResponseEntity<Void> signals(@PathVariable("token") String token,
            HttpServletRequest request, @Valid @RequestBody IntegrityDtos.SignalBatch batch) {
        var access = sessionRuntimeService.resolveSessionAccess(token,
                clientIpResolver.resolve(request));
        ruleService.ensureDefaults(access.orgId());
        for (IntegrityDtos.SignalItem item : batch.signals()) {
            ObjectNode details = null;
            if (item.stepOrder() != null || item.elapsedSec() != null) {
                details = new com.fasterxml.jackson.databind.node.JsonNodeFactory(true)
                        .objectNode();
                if (item.stepOrder() != null) {
                    details.put("stepOrder", item.stepOrder());
                }
                if (item.elapsedSec() != null) {
                    details.put("elapsedSec", item.elapsedSec());
                }
            }
            JsonNode payload = details;
            signalService.ingest(access.orgId(), access.sessionId(), item.type(), payload);
        }
        return ResponseEntity.accepted().build();
    }
}
