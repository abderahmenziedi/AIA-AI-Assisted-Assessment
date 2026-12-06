import { ChangeDetectionStrategy, Component, OnInit, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { RouterLink } from '@angular/router';
import { NotificationService } from '../../../core/services/notification.service';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import {
  PipelineTemplate,
  PipelineTemplateDetail,
  STEP_TYPE_LABELS,
} from '../data/job.models';
import { PipelinesApiService } from '../data/pipelines.api';

/**
 * Pipeline template library (P14): reusable hiring workflows saved from
 * real pipelines. The list reads the template summaries; expanding a row
 * lazily loads its ordered steps; deletion is confirmed inline and removes
 * the template without touching the pipelines created from it.
 */
@Component({
  selector: 'aia-templates-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, RouterLink],
  templateUrl: './templates-page.html',
  styleUrl: './templates-page.scss',
})
export class TemplatesPage implements OnInit {
  private readonly pipelinesApi = inject(PipelinesApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly notifications = inject(NotificationService);

  readonly stepTypeLabels = STEP_TYPE_LABELS;

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly templates = signal<PipelineTemplate[]>([]);

  /** Expanded template id + its lazily loaded detail. */
  readonly expandedId = signal<string | null>(null);
  readonly detail = signal<PipelineTemplateDetail | null>(null);
  readonly detailLoading = signal(false);
  readonly detailError = signal<string | null>(null);

  /** Template id awaiting delete confirmation (inline confirm). */
  readonly confirmDeleteId = signal<string | null>(null);
  readonly deleting = signal(false);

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
    this.pipelinesApi.listTemplates(orgId).subscribe({
      next: (templates) => {
        this.templates.set(templates);
        this.loading.set(false);
      },
      error: () => {
        this.error.set('The templates could not be loaded.');
        this.loading.set(false);
      },
    });
  }

  toggle(template: PipelineTemplate): void {
    if (this.expandedId() === template.id) {
      this.expandedId.set(null);
      return;
    }
    this.expandedId.set(template.id);
    this.detail.set(null);
    this.detailError.set(null);
    this.detailLoading.set(true);
    const orgId = this.orgContext.orgId();
    if (!orgId) {
      this.detailError.set('No active organization.');
      this.detailLoading.set(false);
      return;
    }
    this.pipelinesApi.getTemplate(orgId, template.id).subscribe({
      next: (detail) => {
        this.detail.set(detail);
        this.detailLoading.set(false);
      },
      error: () => {
        this.detailError.set('The template steps could not be loaded.');
        this.detailLoading.set(false);
      },
    });
  }

  retryDetail(): void {
    const id = this.expandedId();
    const template = this.templates().find((entry) => entry.id === id);
    if (template) {
      this.expandedId.set(null);
      this.toggle(template);
    }
  }

  askDelete(template: PipelineTemplate): void {
    this.confirmDeleteId.set(template.id);
  }

  cancelDelete(): void {
    this.confirmDeleteId.set(null);
  }

  confirmDelete(template: PipelineTemplate): void {
    const orgId = this.orgContext.orgId();
    if (!orgId || this.deleting()) {
      return;
    }
    this.deleting.set(true);
    this.pipelinesApi.deleteTemplate(orgId, template.id).subscribe({
      next: () => {
        this.deleting.set(false);
        this.confirmDeleteId.set(null);
        if (this.expandedId() === template.id) {
          this.expandedId.set(null);
        }
        this.templates.update((list) => list.filter((entry) => entry.id !== template.id));
        this.notifications.notify('success', `“${template.name}” deleted.`);
      },
      error: () => {
        this.deleting.set(false);
        this.confirmDeleteId.set(null);
        this.notifications.notify('error', 'The template could not be deleted.');
      },
    });
  }

  /** Step duration in whole minutes for the step list. */
  durationLabel(durationSec: number | null): string {
    if (durationSec === null) {
      return 'No time limit';
    }
    const minutes = Math.round(durationSec / 60);
    return `${minutes} min`;
  }
}
