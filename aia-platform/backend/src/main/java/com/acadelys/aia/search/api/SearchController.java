package com.acadelys.aia.search.api;

import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.search.api.dto.SearchDtos.SearchResponse;
import com.acadelys.aia.search.application.SearchService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Global search over one organization (roadmap gap B2): jobs, candidates,
 * questions and skills in a single typed result list. Read-only; opens with
 * any of the constituent read permissions so both recruiters and
 * interviewers can use the same Ctrl/Cmd+K surface.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/search")
@Tag(name = "Search",
        description = "Cross-entity full-text search scoped to the active organization")
public class SearchController {

    private final SearchService searchService;
    private final CurrentContext currentContext;

    public SearchController(SearchService searchService, CurrentContext currentContext) {
        this.searchService = searchService;
        this.currentContext = currentContext;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('JOB_READ','CANDIDATE_READ','QUESTION_READ')")
    @Operation(summary = "Search the organization", description = "Case-insensitive, "
            + "wildcard-safe search across jobs, candidates, questions and skills. A blank "
            + "query returns no hits (never a full dump).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Typed search hits"),
            @ApiResponse(responseCode = "403", description = "Not a member or missing read permission")})
    public SearchResponse search(
            @PathVariable("orgId") String orgId,
            @Parameter(description = "Search term; wildcards are escaped")
            @RequestParam(required = false) String q,
            @Parameter(description = "Max hits per entity type, 1–20")
            @RequestParam(defaultValue = "8") int limit) {
        return searchService.search(currentContext.requireOrganization().orgId(), q, limit);
    }
}