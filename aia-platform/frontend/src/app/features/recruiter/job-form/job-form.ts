import {
  ChangeDetectionStrategy,
  Component,
  effect,
  inject,
  input,
  output,
} from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { Job, JobInput, SeniorityLevel } from '../data/job.models';

/**
 * Job content form — shared by "Create job" and workspace settings.
 * Emits a clean {@link JobInput}; the caller owns submission and errors.
 */
@Component({
  selector: 'aia-job-form',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [ReactiveFormsModule],
  templateUrl: './job-form.html',
  styleUrl: './job-form.scss',
})
export class JobForm {
  private readonly formBuilder = inject(NonNullableFormBuilder);

  /** Pre-filled job for edit mode; null for creation. */
  readonly initial = input<Job | null>(null);
  readonly submitLabel = input('Create job');
  readonly busy = input(false);
  readonly serverError = input<string | null>(null);

  readonly save = output<JobInput>();

  readonly seniorityOptions: { value: SeniorityLevel; label: string }[] = [
    { value: 'INTERN', label: 'Intern' },
    { value: 'JUNIOR', label: 'Junior' },
    { value: 'MID', label: 'Mid-level' },
    { value: 'SENIOR', label: 'Senior' },
    { value: 'LEAD', label: 'Lead' },
    { value: 'PRINCIPAL', label: 'Principal' },
  ];

  readonly form = this.formBuilder.group({
    title: ['', [Validators.required, Validators.minLength(3), Validators.maxLength(160)]],
    description: ['', [Validators.maxLength(20000)]],
    seniorityLevel: [''],
    location: ['', [Validators.maxLength(160)]],
    stack: [''],
    salaryEnabled: [false],
    salaryMin: [0, [Validators.min(1)]],
    salaryMax: [0, [Validators.min(1)]],
    salaryCurrency: ['EUR', [Validators.pattern(/^[A-Z]{3}$/)]],
    salaryPeriod: ['YEAR'],
  });

  constructor() {
    // Salary controls only participate in validation while salary is enabled;
    // otherwise their min(1) constraints would block salary-less jobs.
    this.setSalaryControlsEnabled(false);
    this.form.controls.salaryEnabled.valueChanges.subscribe((enabled) =>
      this.setSalaryControlsEnabled(enabled),
    );
    effect(() => {
      const job = this.initial();
      if (job) {
        this.form.patchValue({
          title: job.title,
          description: job.description ?? '',
          seniorityLevel: job.seniorityLevel ?? '',
          location: job.location ?? '',
          stack: job.stack.join(', '),
          salaryEnabled: job.salaryRange !== null,
          salaryMin: job.salaryRange?.min ?? 0,
          salaryMax: job.salaryRange?.max ?? 0,
          salaryCurrency: job.salaryRange?.currency ?? 'EUR',
          salaryPeriod: job.salaryRange?.period ?? 'YEAR',
        });
      }
    });
  }

  private setSalaryControlsEnabled(enabled: boolean): void {
    const controls = [
      this.form.controls.salaryMin,
      this.form.controls.salaryMax,
      this.form.controls.salaryCurrency,
      this.form.controls.salaryPeriod,
    ];
    for (const control of controls) {
      if (enabled) {
        control.enable({ emitEvent: false });
      } else {
        control.disable({ emitEvent: false });
      }
    }
  }

  fieldInvalid(name: string): boolean {
    const control = this.form.get(name);
    return !!control && control.invalid && control.touched;
  }

  /** Cross-field salary validity, only when salary is enabled. */
  salaryRangeInvalid(): boolean {
    const value = this.form.getRawValue();
    return value.salaryEnabled && value.salaryMin > 0 && value.salaryMax > 0
      ? value.salaryMin > value.salaryMax
      : false;
  }

  submit(): void {
    this.form.markAllAsTouched();
    if (this.form.invalid || this.salaryRangeInvalid() || this.busy()) {
      return;
    }
    const value = this.form.getRawValue();
    this.save.emit({
      title: value.title.trim(),
      description: value.description.trim() || null,
      seniorityLevel: (value.seniorityLevel || null) as JobInput['seniorityLevel'],
      location: value.location.trim() || null,
      stack: value.stack
        .split(',')
        .map((tag) => tag.trim())
        .filter((tag) => tag.length > 0)
        .slice(0, 30),
      salaryRange: value.salaryEnabled
        ? {
            min: value.salaryMin,
            max: value.salaryMax,
            currency: value.salaryCurrency,
            period: value.salaryPeriod as 'YEAR' | 'MONTH' | 'DAY' | 'HOUR',
          }
        : null,
    });
  }
}
