import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  OnDestroy,
  computed,
  effect,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { toObservable } from '@angular/core/rxjs-interop';
import { Router } from '@angular/router';
import { catchError, debounceTime, distinctUntilChanged, of, switchMap } from 'rxjs';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { ThemeService } from '../../../core/services/theme.service';
import { SearchApiService } from '../../data/search.api';
import { SearchHit } from '../../data/search.models';
import { AiaIcon, AiaIconName } from '../icon/icon';
import { CommandPaletteService } from './command-palette.service';

/** One selectable palette row — a navigation shortcut, an action or a hit. */
interface PaletteEntry {
  id: string;
  label: string;
  section: 'Navigate' | 'Actions' | 'Records';
  icon: AiaIconName;
  keywords: string;
  detail?: string;
  badge?: string;
  run: () => void;
}

interface PaletteGroup {
  label: string;
  commands: PaletteEntry[];
}

const MIN_QUERY = 2;

/**
 * Global command palette — the UX foundation for AIA search (Ctrl/Cmd+K).
 * Two behaviors: navigation/action shortcuts (no query) and live, debounced
 * cross-entity search over the org's jobs, candidates, questions and skills
 * (typing ≥2 characters). Entity hits come from the org-scoped search
 * endpoint, never from a client-side mirror.
 */
@Component({
  selector: 'aia-command-palette',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [AiaIcon],
  templateUrl: './command-palette.html',
  styleUrl: './command-palette.scss',
  host: {
    '(document:keydown)': 'onGlobalKeydown($event)',
  },
})
export class CommandPalette implements OnDestroy {
  private readonly palette = inject(CommandPaletteService);
  private readonly router = inject(Router);
  private readonly theme = inject(ThemeService);
  private readonly searchApi = inject(SearchApiService);
  private readonly orgContext = inject(OrgContextService);

  private readonly searchInput = viewChild<ElementRef<HTMLInputElement>>('searchInput');

  protected readonly isOpen = this.palette.isOpen;
  protected readonly query = signal('');
  protected readonly activeIndex = signal(0);
  protected readonly hits = signal<SearchHit[]>([]);
  protected readonly searching = signal(false);
  private readonly query$ = toObservable(this.query);

  private readonly commands: PaletteEntry[] = [
    this.nav('go-overview', 'Go to Overview', 'overview', '/recruiter/overview', 'home dashboard'),
    this.nav('go-jobs', 'Go to Jobs', 'jobs', '/recruiter/jobs', 'roles positions hiring'),
    this.nav(
      'go-questions',
      'Go to Question Bank',
      'questions',
      '/recruiter/questions',
      'bank content qcm code',
    ),
    this.nav('go-skills', 'Go to Skills', 'skills', '/recruiter/skills', 'taxonomy competencies'),
    {
      id: 'new-job',
      label: 'Create job',
      section: 'Actions',
      icon: 'jobs',
      keywords: 'new add role position',
      run: () => void this.router.navigate(['/recruiter/jobs/new']),
    },
    {
      id: 'new-question',
      label: 'Create question',
      section: 'Actions',
      icon: 'questions',
      keywords: 'new add author qcm qroc code',
      run: () => void this.router.navigate(['/recruiter/questions/new']),
    },
    {
      id: 'toggle-theme',
      label: 'Toggle light / dark theme',
      section: 'Actions',
      icon: 'moon',
      keywords: 'dark light mode appearance color',
      run: () => this.theme.toggle(),
    },
  ];

  /** Sectioned rows; with an empty query, recents lead, else entities join. */
  protected readonly groups = computed<PaletteGroup[]>(() => {
    const query = this.query().trim().toLowerCase();
    if (query) {
      const matches = this.commands.filter((command) =>
        `${command.label} ${command.keywords}`.toLowerCase().includes(query),
      );
      const groups: PaletteGroup[] = [];
      if (matches.length > 0) {
        groups.push({ label: 'Results', commands: matches });
      }
      const entityCommands = this.entityCommands();
      if (entityCommands.length > 0) {
        groups.push({ label: 'Records', commands: entityCommands });
      }
      return groups;
    }
    const recents = this.palette
      .recentIds()
      .map((id) => this.commands.find((command) => command.id === id))
      .filter((command): command is PaletteEntry => command !== undefined);
    const rest = this.commands.filter((command) => !recents.includes(command));
    const groups: PaletteGroup[] = [];
    if (recents.length > 0) {
      groups.push({ label: 'Recent', commands: recents });
    }
    groups.push(
      { label: 'Navigate', commands: rest.filter((c) => c.section === 'Navigate') },
      { label: 'Actions', commands: rest.filter((c) => c.section === 'Actions') },
    );
    return groups.filter((group) => group.commands.length > 0);
  });

  /** Flat order of visible rows (drives keyboard navigation). */
  protected readonly filtered = computed<PaletteEntry[]>(() =>
    this.groups().flatMap((group) => group.commands),
  );

  private readonly entityCommands = computed<PaletteEntry[]>(() =>
    this.hits().map((hit) => ({
      id: `${hit.type}:${hit.id}`,
      label: hit.title,
      section: 'Records' as const,
      icon: iconFor(hit.type),
      keywords: '',
      detail: hit.detail,
      badge: hit.badge,
      run: () => {
        // Skill records land on the taxonomy page; everything else is a
        // deep link to the entity's own page.
        const url =
          hit.type === 'skill'
            ? '/recruiter/skills'
            : `/recruiter/${pluralPath(hit.type)}/${hit.id}`;
        void this.router.navigateByUrl(url);
      },
    })),
  );

  private readonly searchSub = this.query$
    .pipe(
      debounceTime(250),
      distinctUntilChanged(),
      switchMap((rawQuery) => {
        const query = rawQuery.trim();
        const orgId = this.orgContext.orgId();
        if (query.length < MIN_QUERY || !orgId) {
          this.hits.set([]);
          this.searching.set(false);
          return of(null);
        }
        this.searching.set(true);
        return this.searchApi.search(orgId, query).pipe(
          catchError(() => of(null)),
        );
      }),
    )
    .subscribe((response) => {
      this.searching.set(false);
      this.hits.set(response?.hits ?? []);
    });

  constructor() {
    // Reset and focus whenever the palette opens.
    effect(() => {
      if (this.isOpen()) {
        this.query.set('');
        this.activeIndex.set(0);
        setTimeout(() => this.searchInput()?.nativeElement.focus());
      }
    });
  }

  ngOnDestroy(): void {
    this.searchSub.unsubscribe();
  }

  protected onGlobalKeydown(event: KeyboardEvent): void {
    if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      this.palette.toggle();
    } else if (event.key === 'Escape' && this.isOpen()) {
      this.palette.close();
    }
  }

  protected onInput(value: string): void {
    this.query.set(value);
    this.activeIndex.set(0);
  }

  protected onListKeydown(event: KeyboardEvent): void {
    const commands = this.filtered();
    if (event.key === 'ArrowDown') {
      event.preventDefault();
      this.activeIndex.set(Math.min(this.activeIndex() + 1, commands.length - 1));
    } else if (event.key === 'ArrowUp') {
      event.preventDefault();
      this.activeIndex.set(Math.max(this.activeIndex() - 1, 0));
    } else if (event.key === 'Enter') {
      event.preventDefault();
      const command = commands[this.activeIndex()];
      if (command) {
        this.execute(command);
      }
    }
  }

  protected execute(command: PaletteEntry): void {
    this.palette.recordUse(command.id);
    this.palette.close();
    command.run();
  }

  protected close(): void {
    this.palette.close();
  }

  protected indexOf(command: PaletteEntry): number {
    return this.filtered().indexOf(command);
  }

  private nav(
    id: string,
    label: string,
    icon: AiaIconName,
    url: string,
    keywords: string,
  ): PaletteEntry {
    return {
      id,
      label,
      section: 'Navigate',
      icon,
      keywords,
      run: () => void this.router.navigateByUrl(url),
    };
  }
}

function iconFor(type: SearchHit['type']): AiaIconName {
  switch (type) {
    case 'job':
      return 'jobs';
    case 'candidate':
      return 'candidates';
    case 'question':
      return 'questions';
    case 'skill':
      return 'skills';
  }
}

function pluralPath(type: SearchHit['type']): string {
  switch (type) {
    case 'job':
      return 'jobs';
    case 'candidate':
      return 'candidates';
    case 'question':
      return 'questions';
    case 'skill':
      return 'skills';
  }
}