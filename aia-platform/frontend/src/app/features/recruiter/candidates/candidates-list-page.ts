import { ChangeDetectionStrategy, Component, OnInit, computed, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router, RouterLink } from '@angular/router';
import { Subject, debounceTime, distinctUntilChanged } from 'rxjs';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { PageResponse } from '../data/job.models';
import { CandidatesApiService } from '../data/candidates.api';
import { CandidateListQuery, CandidateSummary } from '../data/candidate.models';

/**
 * Org-wide candidate list: everyone with at least one application in the
 * active organization. Candidates are added from a job's Candidates tab —
 * an application is what makes a candidate visible here.
 */
@Component({
  selector: 'aia-candidates-list-page',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, FormsModule, RouterLink],
  templateUrl: './candidates-list-page.html',
  styleUrl: './candidates-list-page.scss',
})
export class CandidatesListPage implements OnInit {
  private readonly candidatesApi = inject(CandidatesApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly router = inject(Router);

  private readonly searchInput$ = new Subject<string>();

  readonly loading = signal(true);
  readonly error = signal<string | null>(null);
  readonly page = signal<PageResponse<CandidateSummary> | null>(null);

  readonly search = signal('');
  readonly pageIndex = signal(0);
  readonly sort = signal<'createdAt' | 'fullName' | 'email'>('createdAt');
  readonly direction = signal<'asc' | 'desc'>('desc');

  readonly isEmpty = computed(() => !this.loading() && (this.page()?.items.length ?? 0) === 0);
  readonly isFiltered = computed(() => this.search() !== '');

  constructor() {
    this.searchInput$
      .pipe(debounceTime(250), distinctUntilChanged(), takeUntilDestroyed())
      .subscribe((term) => {
        this.search.set(term);
        this.pageIndex.set(0);
        this.load();
      });
  }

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
    const query: CandidateListQuery = {
      page: this.pageIndex(),
      size: 15,
      sort: this.sort(),
      direction: this.direction(),
    };
    if (this.search()) {
      query.q = this.search();
    }
    this.candidatesApi.list(orgId, query).subscribe({
      next: (page) => {
        this.page.set(page);
        this.loading.set(false);
      },
      error: () => {
        this.error.set('The candidate list could not be loaded.');
        this.loading.set(false);
      },
    });
  }

  onSearchInput(term: string): void {
    this.searchInput$.next(term);
  }

  sortBy(column: 'createdAt' | 'fullName' | 'email'): void {
    if (this.sort() === column) {
      this.direction.update((direction) => (direction === 'asc' ? 'desc' : 'asc'));
    } else {
      this.sort.set(column);
      this.direction.set(column === 'createdAt' ? 'desc' : 'asc');
    }
    this.load();
  }

  goToPage(index: number): void {
    this.pageIndex.set(index);
    this.load();
  }

  openCandidate(candidate: CandidateSummary): void {
    void this.router.navigate(['/recruiter/candidates', candidate.id]);
  }
}
