import { ComponentFixture, TestBed } from '@angular/core/testing';
import { JobInput } from '../data/job.models';
import { JobForm } from './job-form';

describe('JobForm', () => {
  let fixture: ComponentFixture<JobForm>;
  let component: JobForm;

  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [JobForm] }).compileComponents();
    fixture = TestBed.createComponent(JobForm);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  function lastEmit(): JobInput | undefined {
    let emitted: JobInput | undefined;
    component.save.subscribe((value) => (emitted = value));
    component.submit();
    return emitted;
  }

  it('requires a title and shows the inline error after submit', () => {
    component.submit();
    fixture.detectChanges();

    expect((fixture.nativeElement as HTMLElement).textContent).toContain(
      'A title of 3–160 characters is required.',
    );
  });

  it('emits a clean JobInput: trimmed title, parsed stack tags, null optionals', () => {
    component.form.patchValue({
      title: '  Backend Engineer  ',
      stack: ' Java,  Spring Boot ,, MySQL ',
      location: '   ',
    });

    const emitted = lastEmit();

    expect(emitted).toBeDefined();
    expect(emitted?.title).toBe('Backend Engineer');
    expect(emitted?.stack).toEqual(['Java', 'Spring Boot', 'MySQL']);
    expect(emitted?.location).toBeNull();
    expect(emitted?.salaryRange).toBeNull();
  });

  it('emits the salary range only when enabled and valid', () => {
    component.form.patchValue({
      title: 'Role',
      salaryEnabled: true,
      salaryMin: 50000,
      salaryMax: 70000,
      salaryCurrency: 'EUR',
      salaryPeriod: 'YEAR',
    });

    const emitted = lastEmit();
    expect(emitted?.salaryRange).toEqual({
      min: 50000,
      max: 70000,
      currency: 'EUR',
      period: 'YEAR',
    });
  });

  it('blocks submission when the salary range is inverted', () => {
    component.form.patchValue({
      title: 'Role',
      salaryEnabled: true,
      salaryMin: 90000,
      salaryMax: 60000,
    });

    expect(component.salaryRangeInvalid()).toBeTrue();
    expect(lastEmit()).toBeUndefined();
  });

  it('prefills from an existing job in edit mode', () => {
    fixture.componentRef.setInput('initial', {
      id: 'JOB1',
      title: 'Existing role',
      description: 'Desc',
      seniorityLevel: 'LEAD',
      location: 'Lyon',
      stack: ['Go', 'Postgres'],
      salaryRange: { min: 1, max: 2, currency: 'EUR', period: 'MONTH' },
      status: 'OPEN',
      archived: false,
      archivedAt: null,
      pipelineState: 'NONE',
      createdAt: '2026-08-01T00:00:00',
      updatedAt: null,
    });
    fixture.detectChanges();

    const value = component.form.getRawValue();
    expect(value.title).toBe('Existing role');
    expect(value.stack).toBe('Go, Postgres');
    expect(value.salaryEnabled).toBeTrue();
    expect(value.salaryMin).toBe(1);
  });
});
