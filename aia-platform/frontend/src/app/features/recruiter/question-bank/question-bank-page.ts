import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Subject, debounceTime, distinctUntilChanged } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { PageResponse } from '../data/job.models';
import {
  DIFFICULTY_LABELS,
  QUESTION_TYPE_LABELS,
  QuestionLifecycle,
  QuestionSummary,
  QuestionType,
  Skill,
} from '../data/question.models';
import { QuestionsApiService } from '../data/questions.api';
import { SkillsApiService } from '../data/skills.api';

/**
 * Question Bank: paginated, filterable list of the organization's
 * versioned assessment content. Search matches the latest version title;
 * type/difficulty/skill/tag/status are exact filters served by MySQL.
 */
@Component({
  selector: 'aia-question-bank-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, FormsModule, RouterLink],
  templateUrl: './question-bank-page.html',
  styleUrl: './question-bank-page.scss',
})
export class QuestionBankPage implements OnInit {
  private readonly questionsApi = inject(QuestionsApiService);
  private readonly skillsApi = inject(SkillsApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly router = inject(Router);

  readonly typeLabels = QUESTION_TYPE_LABELS;
  readonly difficultyLabels = DIFFICULTY_LABELS;
  readonly types = Object.keys(QUESTION_TYPE_LABELS) as QuestionType[];

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly page = signal<PageResponse<QuestionSummary> | null>(null);
  readonly skills = signal<Skill[]>([]);

  // Filters
  readonly search = signal('');
  readonly typeFilter = signal<'' | QuestionType>('');
  readonly difficultyFilter = signal('');
  readonly statusFilter = signal<'' | QuestionLifecycle>('');
  readonly skillFilter = signal('');
  readonly tagFilter = signal('');
  readonly pageIndex = signal(0);

  readonly hasFilters = computed(
    () =>
      this.search() !== '' ||
      this.typeFilter() !== '' ||
      this.difficultyFilter() !== '' ||
      this.statusFilter() !== '' ||
      this.skillFilter() !== '' ||
      this.tagFilter() !== '',
  );

  private readonly searchChanges = new Subject<string>();

  constructor() {
    this.searchChanges
      .pipe(debounceTime(300), distinctUntilChanged(), takeUntilDestroyed())
      .subscribe(() => {
        this.pageIndex.set(0);
        this.load();
      });
  }

  ngOnInit(): void {
    this.load();
    const orgId = this.orgContext.orgId();
    if (orgId) {
      this.skillsApi.list(orgId).subscribe({
        next: (skills) => this.skills.set(skills),
        error: () => this.skills.set([]),
      });
    }
  }

  onSearchInput(value: string): void {
    this.search.set(value);
    this.searchChanges.next(value);
  }

  onFilterChange(): void {
    this.pageIndex.set(0);
    this.load();
  }

  clearFilters(): void {
    this.search.set('');
    this.typeFilter.set('');
    this.difficultyFilter.set('');
    this.statusFilter.set('');
    this.skillFilter.set('');
    this.tagFilter.set('');
    this.pageIndex.set(0);
    this.load();
  }

  goToPage(index: number): void {
    this.pageIndex.set(index);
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
    this.questionsApi
      .list(orgId, {
        page: this.pageIndex(),
        size: 20,
        q: this.search() || undefined,
        type: this.typeFilter() || undefined,
        status: this.statusFilter() || undefined,
        difficulty: this.difficultyFilter() ? Number(this.difficultyFilter()) : undefined,
        skillId: this.skillFilter() || undefined,
        tag: this.tagFilter() || undefined,
      })
      .subscribe({
        next: (page) => {
          this.page.set(page);
          this.loading.set(false);
        },
        error: () => {
          this.error.set('The question bank could not be loaded.');
          this.loading.set(false);
        },
      });
  }

  open(question: QuestionSummary): void {
    void this.router.navigate(['/recruiter/questions', question.id]);
  }
}
