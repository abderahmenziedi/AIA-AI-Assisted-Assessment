import {
  ChangeDetectionStrategy,
  Component,
  ElementRef,
  ViewChild,
  computed,
  inject,
  signal,
} from '@angular/core';
import { DatePipe, DecimalPipe } from '@angular/common';
import {
  DECISION_BADGES,
  DECISION_LABELS,
  DecisionType,
  SCORE_STATE_LABELS,
} from '../data/workspace.models';
import { ApplicationWorkspaceStore } from './application-workspace.store';

/**
 * The decision card (P10 §20–§22): current decision, score context, the
 * three decision actions behind a confirmation dialog (accidental
 * decisions must be difficult), NO_HIRE reason enforcement and the
 * append-only history. The confirmation carries an optimistic guard so
 * two recruiters can never silently overwrite each other.
 */
@Component({
  selector: 'aia-decision-panel',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe, DecimalPipe],
  templateUrl: './decision-panel.html',
  styleUrl: './decision-panel.scss',
})
export class DecisionPanel {
  readonly store = inject(ApplicationWorkspaceStore);

  readonly decisionLabels = DECISION_LABELS;
  readonly decisionBadges = DECISION_BADGES;
  readonly stateLabels = SCORE_STATE_LABELS;
  readonly options: DecisionType[] = ['HIRE', 'MAYBE', 'NO_HIRE'];

  @ViewChild('dialog') dialog?: ElementRef<HTMLDivElement>;

  /** Decision awaiting confirmation (null = dialog closed). */
  readonly pending = signal<DecisionType | null>(null);
  readonly reason = signal('');
  readonly dialogError = signal<string | null>(null);
  readonly historyOpen = signal(false);

  readonly decisionState = computed(() => this.store.workspace()?.decision ?? null);
  readonly current = computed(() => this.decisionState()?.current ?? null);

  readonly reasonRequired = computed(() => this.pending() === 'NO_HIRE');
  readonly confirmDisabled = computed(
    () =>
      this.store.busy() !== null || (this.reasonRequired() && this.reason().trim() === ''),
  );

  open(decision: DecisionType): void {
    this.pending.set(decision);
    this.reason.set('');
    this.dialogError.set(null);
    // Focus lands in the dialog once rendered (accessible confirmation).
    setTimeout(() => this.dialog?.nativeElement.focus());
  }

  close(): void {
    this.pending.set(null);
    this.dialogError.set(null);
  }

  onDialogKeydown(event: KeyboardEvent): void {
    if (event.key === 'Escape') {
      this.close();
    }
  }

  reasonChanged(event: Event): void {
    this.reason.set((event.target as HTMLTextAreaElement).value);
  }

  confirm(): void {
    const decision = this.pending();
    if (!decision || this.confirmDisabled()) {
      return;
    }
    this.dialogError.set(null);
    this.store.decide(
      {
        decision,
        reason: this.reason().trim() || null,
        expectedCurrent: this.current()?.decision ?? 'NONE',
      },
      (ok, message) => {
        if (ok) {
          this.close();
          this.historyOpen.set(true);
        } else {
          this.dialogError.set(message ?? 'The decision could not be recorded.');
        }
      },
    );
  }

  toggleHistory(): void {
    this.historyOpen.update((open) => !open);
    if (this.historyOpen() && this.store.decisions() === null) {
      this.store.loadDecisions();
    }
  }
}
