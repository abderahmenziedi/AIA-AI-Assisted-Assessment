import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ApiError } from '../../../core/http/api-error.model';
import { NotificationService } from '../../../core/services/notification.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { Skill } from '../data/question.models';
import { SkillsApiService } from '../data/skills.api';

/**
 * Skill taxonomy management: the lightweight, data-driven list of
 * assessable competencies that questions map to. Archive semantics only —
 * skills referenced by historical content are never deleted.
 */
@Component({
  selector: 'aia-skills-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule],
  templateUrl: './skills-page.html',
  styleUrl: './skills-page.scss',
})
export class SkillsPage implements OnInit {
  private readonly skillsApi = inject(SkillsApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly notifications = inject(NotificationService);

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly busy = signal(false);
  readonly skills = signal<Skill[]>([]);
  readonly search = signal('');
  readonly showArchived = signal(false);

  // Create / edit form (single inline form, editingId null = create)
  readonly formOpen = signal(false);
  readonly editingId = signal<string | null>(null);
  readonly name = signal('');
  readonly category = signal('');
  readonly description = signal('');
  readonly formError = signal<string | null>(null);

  readonly filtered = computed(() => {
    const query = this.search().trim().toLowerCase();
    return this.skills().filter(
      (skill) =>
        (this.showArchived() || !skill.archived) &&
        (query === '' ||
          skill.name.toLowerCase().includes(query) ||
          (skill.category ?? '').toLowerCase().includes(query)),
    );
  });

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      this.error.set('No active organization.');
      this.loading.set(false);
      return;
    }
    this.loading.set(true);
    this.error.set(null);
    this.skillsApi.list(orgId, undefined, true).subscribe({
      next: (skills) => {
        this.skills.set(skills);
        this.loading.set(false);
      },
      error: () => {
        this.error.set('The skills could not be loaded.');
        this.loading.set(false);
      },
    });
  }

  openCreate(): void {
    this.editingId.set(null);
    this.name.set('');
    this.category.set('');
    this.description.set('');
    this.formError.set(null);
    this.formOpen.set(true);
  }

  openEdit(skill: Skill): void {
    this.editingId.set(skill.id);
    this.name.set(skill.name);
    this.category.set(skill.category ?? '');
    this.description.set(skill.description ?? '');
    this.formError.set(null);
    this.formOpen.set(true);
  }

  closeForm(): void {
    this.formOpen.set(false);
  }

  submit(): void {
    const orgId = this.orgContext.orgId();
    const name = this.name().trim();
    if (!orgId || name.length < 2 || this.busy()) {
      return;
    }
    this.busy.set(true);
    this.formError.set(null);
    const input = {
      name,
      category: this.category().trim() || null,
      description: this.description().trim() || null,
    };
    const editingId = this.editingId();
    const call = editingId
      ? this.skillsApi.update(orgId, editingId, input)
      : this.skillsApi.create(orgId, input);
    call.subscribe({
      next: () => {
        this.busy.set(false);
        this.formOpen.set(false);
        this.notifications.notify('success', editingId ? 'Skill updated.' : 'Skill created.');
        this.load();
      },
      error: (error: ApiError) => {
        this.busy.set(false);
        this.formError.set(
          error.status === 409 ? 'A skill with this name already exists.' : error.message,
        );
      },
    });
  }

  archive(skill: Skill): void {
    this.lifecycleAction(skill, 'archive');
  }

  restore(skill: Skill): void {
    this.lifecycleAction(skill, 'restore');
  }

  private lifecycleAction(skill: Skill, action: 'archive' | 'restore'): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || this.busy()) {
      return;
    }
    this.busy.set(true);
    const call =
      action === 'archive'
        ? this.skillsApi.archive(orgId, skill.id)
        : this.skillsApi.restore(orgId, skill.id);
    call.subscribe({
      next: () => {
        this.busy.set(false);
        this.notifications.notify(
          'success',
          action === 'archive' ? `“${skill.name}” archived.` : `“${skill.name}” restored.`,
        );
        this.load();
      },
      error: () => {
        this.busy.set(false);
        this.notifications.notify('error', 'The action failed.');
      },
    });
  }
}
