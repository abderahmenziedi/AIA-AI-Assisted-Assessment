/**
 * AI assistance contracts (phase P12). Every AI artifact carries its
 * provenance so the UI can label it unambiguously as AI-generated —
 * distinct from source evidence and deterministic results.
 */
import type { QuestionDetail } from './question.models';

export interface AiStatusView {
  enabled: boolean;
  model: string;
}

export interface AiProvenance {
  feature: string;
  model: string;
  generatedAt: string;
}

/** AI-assisted structured summary of one application's deterministic results. */
export interface AiSummaryView {
  provenance: AiProvenance;
  strengths: string[];
  weaknesses: string[];
  attentionAreas: string[];
  narrative: string;
}

export type QrocSimilarity = 'LIKELY_CORRECT' | 'LIKELY_INCORRECT' | 'UNCERTAIN';

/** AI-assisted advisory suggestion for one QROC answer awaiting review. */
export interface QrocAssistView {
  provenance: AiProvenance;
  similarity: QrocSimilarity;
  rationale: string;
  reviewerFocus: string;
}

export const QROC_SIMILARITY_LABELS: Record<QrocSimilarity, string> = {
  LIKELY_CORRECT: 'Likely correct',
  LIKELY_INCORRECT: 'Likely incorrect',
  UNCERTAIN: 'Uncertain',
};

export const QROC_SIMILARITY_BADGES: Record<QrocSimilarity, string> = {
  LIKELY_CORRECT: 'rc-badge rc-badge--open',
  LIKELY_INCORRECT: 'rc-badge rc-badge--archived',
  UNCERTAIN: 'rc-badge rc-badge--paused',
};

/** AI-generated question variant (B5): provenance + the persisted linked draft. */
export interface QuestionVariantView {
  provenance: AiProvenance;
  variant: QuestionDetail;
}
