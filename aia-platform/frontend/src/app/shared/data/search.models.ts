/** One typed search hit returned by the global search endpoint (gap B2). */
export type SearchHitType = 'job' | 'candidate' | 'question' | 'skill';

export interface SearchHit {
  type: SearchHitType;
  id: string;
  title: string;
  detail: string;
  badge: string;
}

export interface SearchResponse {
  query: string;
  limit: number;
  hits: SearchHit[];
}