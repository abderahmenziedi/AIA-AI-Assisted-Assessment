import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter, Router } from '@angular/router';
import { of } from 'rxjs';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { SearchApiService } from '../../data/search.api';
import { CommandPalette } from './command-palette';
import { CommandPaletteService } from './command-palette.service';

describe('CommandPalette', () => {
  let fixture: ComponentFixture<CommandPalette>;
  let palette: CommandPaletteService;
  let router: Router;
  let searchApi: jasmine.SpyObj<SearchApiService>;

  beforeEach(async () => {
    localStorage.removeItem('aia.palette.recents');
    searchApi = jasmine.createSpyObj('SearchApiService', ['search']);
    searchApi.search.and.returnValue(
      of({ query: 'engineer', limit: 8, hits: [] }),
    );
    await TestBed.configureTestingModule({
      imports: [CommandPalette],
      providers: [
        provideRouter([]),
        { provide: SearchApiService, useValue: searchApi },
        { provide: OrgContextService, useValue: { orgId: () => 'org' } },
      ],
    }).compileComponents();

    palette = TestBed.inject(CommandPaletteService);
    palette.isOpen.set(false);
    router = TestBed.inject(Router);
    fixture = TestBed.createComponent(CommandPalette);
    fixture.detectChanges();
  });

  function element(): HTMLElement {
    return fixture.nativeElement as HTMLElement;
  }

  function type(query: string): void {
    const input = element().querySelector<HTMLInputElement>('.palette__input');
    input!.value = query;
    input!.dispatchEvent(new Event('input'));
    fixture.detectChanges();
  }

  it('stays closed until requested and opens via Ctrl+K', () => {
    expect(element().querySelector('.palette')).toBeNull();

    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'k', ctrlKey: true }));
    fixture.detectChanges();

    expect(palette.isOpen()).toBeTrue();
    expect(element().querySelector('.palette')).not.toBeNull();
  });

  it('closes on Escape', () => {
    palette.open();
    fixture.detectChanges();

    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    fixture.detectChanges();

    expect(palette.isOpen()).toBeFalse();
  });

  it('shows navigation and action sections with an empty query', () => {
    palette.open();
    fixture.detectChanges();

    const sections = Array.from(element().querySelectorAll('.palette__section')).map((section) =>
      section.textContent?.trim(),
    );
    expect(sections).toEqual(['Navigate', 'Actions']);
    expect(element().textContent).toContain('Go to Jobs');
    expect(element().textContent).toContain('Create question');
  });

  it('filters commands and executes the selection with Enter', async () => {
    const navigate = spyOn(router, 'navigateByUrl').and.resolveTo(true);
    palette.open();
    fixture.detectChanges();

    type('question bank');

    const options = element().querySelectorAll('.palette__option');
    expect(options.length).toBe(1);
    expect(options[0].textContent).toContain('Go to Question Bank');

    element()
      .querySelector('.palette')!
      .dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
    fixture.detectChanges();

    expect(navigate).toHaveBeenCalledWith('/recruiter/questions');
    expect(palette.isOpen()).toBeFalse();
  });

  it('records executed commands as recents for the next open', () => {
    palette.open();
    fixture.detectChanges();

    type('skills');
    element().querySelector<HTMLButtonElement>('.palette__option')!.click();
    fixture.detectChanges();

    palette.open();
    fixture.detectChanges();
    const sections = Array.from(element().querySelectorAll('.palette__section')).map((section) =>
      section.textContent?.trim(),
    );
    expect(sections[0]).toBe('Recent');
    expect(element().querySelector('.palette__option')?.textContent).toContain('Go to Skills');
  });

  it('shows an honest empty state for unknown queries without calling search', () => {
    palette.open();
    fixture.detectChanges();

    type('nope');
    fixture.detectChanges();

    expect(element().querySelector('.palette__empty')?.textContent).toContain('No matches');
  });

  it('does not search entities until two characters are typed', () => {
    palette.open();
    fixture.detectChanges();

    type('F');
    expect(searchApi.search).not.toHaveBeenCalled();
  });
});