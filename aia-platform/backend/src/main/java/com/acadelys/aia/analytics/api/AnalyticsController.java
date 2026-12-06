package com.acadelys.aia.analytics.api;

import com.acadelys.aia.analytics.api.dto.AnalyticsDtos;
import com.acadelys.aia.analytics.application.AnalyticsQueryService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Recruiter analytics (P11). Read-only aggregations over the existing
 * P5–P10 records; nothing is recalculated, forecast or fabricated. Every
 * endpoint requires the seeded {@code REPORT_READ} permission and runs
 * inside the caller's validated organization — a foreign job id resolves
 * to a plain 404. GET requests are deliberately NOT audited (P11 §46).
 *
 * <p>All endpoints share the same filter model: an optional inclusive
 * date range (default: last 30 days, backend clock) and an optional
 * {@code jobId} narrowing the cohort to one job — this doubles as the
 * job-analytics API of the job workspace.</p>
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/analytics")
@Tag(name = "Recruiter analytics",
        description = "Organization-scoped hiring analytics with documented formulas")
public class AnalyticsController {

    private final AnalyticsQueryService analyticsQueryService;

    public AnalyticsController(AnalyticsQueryService analyticsQueryService) {
        this.analyticsQueryService = analyticsQueryService;
    }

    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('REPORT_READ')")
    @Operation(summary = "KPI overview", description = "Cohort counts (applications created in "
            + "the period), completion/evaluation/decision rates, average of the latest "
            + "completed score per application, completion-time statistics and the previous "
            + "period as a comparison baseline. Rates are null when their denominator is zero.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Overview"),
            @ApiResponse(responseCode = "404", description = "No such job in this organization"),
            @ApiResponse(responseCode = "422", description = "Invalid period")})
    public AnalyticsDtos.Overview overview(
            @PathVariable("orgId") String orgId,
            @Parameter(description = "Inclusive start date (default: 29 days before end)")
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @Parameter(description = "Inclusive end date (default: today, backend clock)")
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(description = "Narrow the cohort to one job")
            @RequestParam(required = false) String jobId) {
        return analyticsQueryService.overview(jobId, from, to);
    }

    @GetMapping("/funnel")
    @PreAuthorize("hasAuthority('REPORT_READ')")
    @Operation(summary = "Hiring funnel", description = "Applications → Invited → Started → "
            + "Completed → Evaluated → Decided with stage-to-stage conversion. Job-scoped "
            + "requests additionally return the job's real snapshotted pipeline steps with "
            + "reached/completed counts — stages are never hardcoded from assumptions.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Funnel"),
            @ApiResponse(responseCode = "404", description = "No such job in this organization"),
            @ApiResponse(responseCode = "422", description = "Invalid period")})
    public AnalyticsDtos.Funnel funnel(
            @PathVariable("orgId") String orgId,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String jobId) {
        return analyticsQueryService.funnel(jobId, from, to);
    }

    @GetMapping("/scores")
    @PreAuthorize("hasAuthority('REPORT_READ')")
    @Operation(summary = "Score analytics", description = "Histogram (five fixed buckets), "
            + "average and weekly trend over the LATEST COMPLETED evaluation per application. "
            + "Recalculations never count twice; partial manual-review totals are excluded.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Score analytics"),
            @ApiResponse(responseCode = "404", description = "No such job in this organization"),
            @ApiResponse(responseCode = "422", description = "Invalid period")})
    public AnalyticsDtos.ScoreAnalytics scores(
            @PathVariable("orgId") String orgId,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String jobId) {
        return analyticsQueryService.scores(jobId, from, to);
    }

    @GetMapping("/decisions")
    @PreAuthorize("hasAuthority('REPORT_READ')")
    @Operation(summary = "Decision analytics", description = "HIRE / MAYBE / NO_HIRE counts "
            + "over the LATEST decision per application (history never inflates counts), "
            + "hire/no-hire rates over decided applications and the decision rate over "
            + "completed assessments.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Decision analytics"),
            @ApiResponse(responseCode = "404", description = "No such job in this organization"),
            @ApiResponse(responseCode = "422", description = "Invalid period")})
    public AnalyticsDtos.DecisionAnalytics decisions(
            @PathVariable("orgId") String orgId,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String jobId) {
        return analyticsQueryService.decisions(jobId, from, to);
    }

    @GetMapping("/skills")
    @PreAuthorize("hasAuthority('REPORT_READ')")
    @Operation(summary = "Skill analytics", description = "Average percent and evaluated count "
            + "per skill over the latest completed evaluations. Skills whose evidence awaits "
            + "manual review contribute nothing — missing scores are never counted as zero.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Skill analytics"),
            @ApiResponse(responseCode = "404", description = "No such job in this organization"),
            @ApiResponse(responseCode = "422", description = "Invalid period")})
    public AnalyticsDtos.SkillAnalytics skills(
            @PathVariable("orgId") String orgId,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String jobId) {
        return analyticsQueryService.skills(jobId, from, to);
    }

    @GetMapping("/activity")
    @PreAuthorize("hasAuthority('REPORT_READ')")
    @Operation(summary = "Recent activity", description = "Newest persisted events of the "
            + "period (assessment completions, decisions, invitations, score calculations) "
            + "derived from existing records — no separate event store.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Activity feed"),
            @ApiResponse(responseCode = "404", description = "No such job in this organization"),
            @ApiResponse(responseCode = "422", description = "Invalid period")})
    public List<AnalyticsDtos.ActivityItem> activity(
            @PathVariable("orgId") String orgId,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String jobId) {
        return analyticsQueryService.activity(jobId, from, to);
    }

    @GetMapping("/jobs")
    @PreAuthorize("hasAuthority('REPORT_READ')")
    @Operation(summary = "Job performance table", description = "One row per non-archived job "
            + "with cohort aggregates. Sorts: applications | completion | score | hires | "
            + "recent (default: applications desc).")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Job rows"),
            @ApiResponse(responseCode = "422", description = "Invalid period")})
    public List<AnalyticsDtos.JobPerformanceRow> jobs(
            @PathVariable("orgId") String orgId,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @Parameter(description = "applications | completion | score | hires | recent")
            @RequestParam(defaultValue = "applications") String sort,
            @Parameter(description = "asc | desc")
            @RequestParam(defaultValue = "desc") String direction) {
        return analyticsQueryService.jobs(from, to, sort, direction);
    }
}
