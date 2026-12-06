import { TestBed } from '@angular/core/testing';
import { ActivatedRoute } from '@angular/router';
import { PlaceholderPage } from './placeholder-page';

describe('PlaceholderPage', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [PlaceholderPage],
      providers: [
        {
          provide: ActivatedRoute,
          useValue: {
            snapshot: {
              data: {
                title: 'Recruiter Workspace',
                description: 'Arrives in a later phase.',
                phase: 'P3 — Jobs',
              },
            },
          },
        },
      ],
    }).compileComponents();
  });

  it('renders the route-provided title, description and phase', () => {
    const fixture = TestBed.createComponent(PlaceholderPage);
    fixture.detectChanges();
    const element = fixture.nativeElement as HTMLElement;

    expect(element.querySelector('.placeholder__title')?.textContent).toContain(
      'Recruiter Workspace',
    );
    expect(element.querySelector('.placeholder__description')?.textContent).toContain(
      'Arrives in a later phase.',
    );
    expect(element.querySelector('.placeholder__badge')?.textContent).toContain('P3 — Jobs');
  });
});
