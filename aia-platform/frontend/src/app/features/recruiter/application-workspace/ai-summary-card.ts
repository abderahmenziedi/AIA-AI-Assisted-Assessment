import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { DatePipe } from '@angular/common';
import { ApplicationWorkspaceStore } from './application-workspace.store';

/**
 * AI-assisted summary card (phase P12). An OPTIONAL reading aid over the
 * deterministic evaluation — the numbers always come from the P9 engine,
 * never from the model. The content is explicitly labeled "Generated with
 * AI assistance" with its provenance (model, timestamp), and any failure
 * degrades to a calm fallback that points back at the deterministic
 * evaluation. Hidden entirely when the AI layer is disabled.
 */
@Component({
  selector: 'aia-ai-summary-card',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [DatePipe],
  templateUrl: './ai-summary-card.html',
  styleUrl: './ai-summary-card.scss',
})
export class AiSummaryCard {
  readonly store = inject(ApplicationWorkspaceStore);

  /** The card only makes sense once deterministic results exist. */
  get available(): boolean {
    const status = this.store.aiStatus();
    const score = this.store.score();
    return !!status?.enabled && !!score && score.state !== 'NOT_STARTED';
  }

  generate(): void {
    this.store.generateAiSummary();
  }
}
