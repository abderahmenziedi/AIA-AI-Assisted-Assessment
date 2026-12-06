package com.acadelys.aia.question.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.question.api.dto.SkillDtos.CreateSkillRequest;
import com.acadelys.aia.question.api.dto.SkillDtos.SkillResponse;
import com.acadelys.aia.question.api.dto.SkillDtos.UpdateSkillRequest;
import com.acadelys.aia.question.domain.Skill;
import com.acadelys.aia.question.infrastructure.SkillRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Skill taxonomy use cases. Slug-based identity prevents case/spacing
 * duplicates ("Java" vs "java"); archive semantics keep historical skill
 * references resolvable forever (no delete path).
 */
@Service
public class SkillService {

    private final SkillRepository skillRepository;
    private final AuditService auditService;
    private final CurrentContext currentContext;
    private final Clock clock;

    public SkillService(SkillRepository skillRepository, AuditService auditService,
            CurrentContext currentContext, Clock clock) {
        this.skillRepository = skillRepository;
        this.auditService = auditService;
        this.currentContext = currentContext;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<SkillResponse> list(String search, boolean includeArchived) {
        Long orgId = currentContext.requireOrganization().orgId();
        return skillRepository.search(orgId, likePattern(search), includeArchived).stream()
                .map(SkillService::toResponse)
                .toList();
    }

    @Transactional
    public SkillResponse create(CreateSkillRequest request) {
        Long orgId = currentContext.requireOrganization().orgId();
        requireSlugFree(orgId, Skill.slugOf(request.name()), null);

        Skill skill = skillRepository.save(Skill.create(
                UlidCreator.getUlid().toString(), orgId, request.name().trim(),
                normalize(request.category()), normalize(request.description()),
                LocalDateTime.now(clock)));

        audit(AuditActions.SKILL_CREATED, skill, Map.of("name", skill.getName()));
        return toResponse(skill);
    }

    @Transactional
    public SkillResponse update(String skillPublicId, UpdateSkillRequest request) {
        Skill skill = requireSkill(skillPublicId);
        requireSlugFree(skill.getOrgId(), Skill.slugOf(request.name()), skill.getId());

        skill.update(request.name().trim(), normalize(request.category()),
                normalize(request.description()), LocalDateTime.now(clock));

        audit(AuditActions.SKILL_UPDATED, skill, Map.of("name", skill.getName()));
        return toResponse(skill);
    }

    @Transactional
    public SkillResponse archive(String skillPublicId) {
        Skill skill = requireSkill(skillPublicId);
        skill.archive(LocalDateTime.now(clock));

        audit(AuditActions.SKILL_ARCHIVED, skill, Map.of("name", skill.getName()));
        return toResponse(skill);
    }

    @Transactional
    public SkillResponse restore(String skillPublicId) {
        Skill skill = requireSkill(skillPublicId);
        skill.restore(LocalDateTime.now(clock));

        audit(AuditActions.SKILL_RESTORED, skill, Map.of("name", skill.getName()));
        return toResponse(skill);
    }

    /** Org-scoped lookup shared with the question service. */
    @Transactional(readOnly = true)
    public Skill requireSkill(String skillPublicId) {
        Long orgId = currentContext.requireOrganization().orgId();
        return skillRepository.findByPublicIdAndOrgId(skillPublicId, orgId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, ErrorCodes.RESOURCE_NOT_FOUND,
                        "The skill does not exist in this organization."));
    }

    private void requireSlugFree(Long orgId, String slug, Long selfId) {
        skillRepository.findByOrgIdAndSlug(orgId, slug)
                .filter(existing -> !Objects.equals(existing.getId(), selfId))
                .ifPresent(existing -> {
                    throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.CONFLICT,
                            "A skill with this name already exists (" + existing.getName() + ").");
                });
    }

    private void audit(String action, Skill skill, Map<String, Object> metadata) {
        auditService.recordEntityEvent(action, currentContext.requireUser().id(),
                skill.getOrgId(), "SKILL", skill.getPublicId(), metadata);
    }

    private static SkillResponse toResponse(Skill skill) {
        return new SkillResponse(
                skill.getPublicId(),
                skill.getName(),
                skill.getSlug(),
                skill.getCategory(),
                skill.getDescription(),
                skill.isArchived(),
                skill.getCreatedAt(),
                skill.getUpdatedAt());
    }

    private static String normalize(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /** Escapes LIKE wildcards so search terms are always literal text. */
    private static String likePattern(String search) {
        if (search == null || search.isBlank()) {
            return null;
        }
        String escaped = search.trim().toLowerCase(Locale.ROOT)
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }
}
