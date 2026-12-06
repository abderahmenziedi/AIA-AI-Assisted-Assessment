package com.acadelys.aia.question.api;

import com.acadelys.aia.question.api.dto.SkillDtos.CreateSkillRequest;
import com.acadelys.aia.question.api.dto.SkillDtos.SkillResponse;
import com.acadelys.aia.question.api.dto.SkillDtos.UpdateSkillRequest;
import com.acadelys.aia.question.application.SkillService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tenant-scoped skill taxonomy endpoints. Skills are assessment content,
 * so they use the QUESTION_* permission pair (architecture doc §7: the
 * interviewer/tech-lead persona owns the taxonomy; recruiters read it).
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/skills")
@Tag(name = "Skills", description = "Skill taxonomy of the active organization")
public class SkillController {

    private final SkillService skillService;

    public SkillController(SkillService skillService) {
        this.skillService = skillService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('QUESTION_READ')")
    @Operation(summary = "List skills", description = "Name-sorted skill list with optional "
            + "search. Archived skills are excluded unless includeArchived=true.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Skill list"),
            @ApiResponse(responseCode = "401", description = "Not authenticated"),
            @ApiResponse(responseCode = "403", description = "Not a member or missing QUESTION_READ")})
    public List<SkillResponse> list(@PathVariable("orgId") String orgId,
            @Parameter(description = "Case-insensitive name search")
            @RequestParam(required = false) String q,
            @Parameter(description = "true includes archived skills")
            @RequestParam(defaultValue = "false") boolean includeArchived) {
        return skillService.list(q, includeArchived);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('QUESTION_MANAGE')")
    @Operation(summary = "Create a skill", description = "The slug identity is derived from the "
            + "name; two names normalizing to the same slug are rejected (409).")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Skill created"),
            @ApiResponse(responseCode = "409", description = "A skill with this name exists"),
            @ApiResponse(responseCode = "422", description = "Validation failed")})
    public ResponseEntity<SkillResponse> create(@PathVariable("orgId") String orgId,
            @Valid @RequestBody CreateSkillRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(skillService.create(request));
    }

    @PatchMapping("/{skillId}")
    @PreAuthorize("hasAuthority('QUESTION_MANAGE')")
    @Operation(summary = "Update a skill", description = "Renaming re-derives the slug. Archived "
            + "skills are read-only (409).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Skill updated"),
            @ApiResponse(responseCode = "404", description = "No such skill in this organization"),
            @ApiResponse(responseCode = "409", description = "Name conflict or archived skill")})
    public SkillResponse update(@PathVariable("orgId") String orgId,
            @PathVariable("skillId") String skillId, @Valid @RequestBody UpdateSkillRequest request) {
        return skillService.update(skillId, request);
    }

    @PostMapping("/{skillId}/archive")
    @PreAuthorize("hasAuthority('QUESTION_MANAGE')")
    @Operation(summary = "Archive a skill", description = "Archived skills leave pickers but keep "
            + "resolving in historical question versions — there is no delete path.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Skill archived"),
            @ApiResponse(responseCode = "409", description = "Skill already archived")})
    public SkillResponse archive(@PathVariable("orgId") String orgId,
            @PathVariable("skillId") String skillId) {
        return skillService.archive(skillId);
    }

    @PostMapping("/{skillId}/restore")
    @PreAuthorize("hasAuthority('QUESTION_MANAGE')")
    @Operation(summary = "Restore an archived skill")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Skill restored"),
            @ApiResponse(responseCode = "409", description = "Skill is not archived")})
    public SkillResponse restore(@PathVariable("orgId") String orgId,
            @PathVariable("skillId") String skillId) {
        return skillService.restore(skillId);
    }
}
