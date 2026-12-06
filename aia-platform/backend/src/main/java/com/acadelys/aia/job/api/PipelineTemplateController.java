package com.acadelys.aia.job.api;

import com.acadelys.aia.job.api.dto.PipelineDtos.CreateTemplateRequest;
import com.acadelys.aia.job.api.dto.PipelineDtos.TemplateDetailResponse;
import com.acadelys.aia.job.api.dto.PipelineDtos.TemplateResponse;
import com.acadelys.aia.job.application.PipelineTemplateService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reusable pipeline templates of an organization. A template is an
 * independent JSON snapshot — creating a pipeline from it copies the
 * configuration, so templates never share mutable state with jobs.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/pipeline-templates")
@Tag(name = "Pipeline templates", description = "Reusable pipeline definitions")
public class PipelineTemplateController {

    private final PipelineTemplateService templateService;

    public PipelineTemplateController(PipelineTemplateService templateService) {
        this.templateService = templateService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('PIPELINE_READ')")
    @Operation(summary = "List templates of the organization")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Templates, newest first"),
            @ApiResponse(responseCode = "403", description = "Not a member or missing PIPELINE_READ")})
    public List<TemplateResponse> list(@PathVariable("orgId") String orgId) {
        return templateService.list();
    }

    @PostMapping
    @PreAuthorize("hasAuthority('PIPELINE_MANAGE')")
    @Operation(summary = "Save a pipeline as template", description = "Snapshots the chosen "
            + "version's steps (latest by default) into a self-contained template definition.")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Template created"),
            @ApiResponse(responseCode = "404", description = "Pipeline or version not found"),
            @ApiResponse(responseCode = "422", description = "Validation failed")})
    public ResponseEntity<TemplateResponse> create(@PathVariable("orgId") String orgId,
            @Valid @RequestBody CreateTemplateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(templateService.createFromPipeline(request));
    }

    @GetMapping("/{templateId}")
    @PreAuthorize("hasAuthority('PIPELINE_READ')")
    @Operation(summary = "Template detail", description = "The template metadata plus its full "
            + "step definition, parsed from the stored JSON snapshot, in definition order.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Template detail"),
            @ApiResponse(responseCode = "403", description = "Not a member or missing PIPELINE_READ"),
            @ApiResponse(responseCode = "404", description = "Template not found in this organization")})
    public TemplateDetailResponse detail(@PathVariable("orgId") String orgId,
            @PathVariable("templateId") String templateId) {
        return templateService.detail(templateId);
    }

    @DeleteMapping("/{templateId}")
    @PreAuthorize("hasAuthority('PIPELINE_MANAGE')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a template", description = "Removes the template from the "
            + "organization. Pipelines already created from it are unaffected — they received "
            + "a copy of the definition at creation time.")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Template deleted"),
            @ApiResponse(responseCode = "403", description = "Not a member or missing PIPELINE_MANAGE"),
            @ApiResponse(responseCode = "404", description = "Template not found in this organization")})
    public void delete(@PathVariable("orgId") String orgId,
            @PathVariable("templateId") String templateId) {
        templateService.delete(templateId);
    }
}
