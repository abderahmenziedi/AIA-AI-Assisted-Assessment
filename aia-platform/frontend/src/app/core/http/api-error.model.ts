/**
 * Normalized API error, mapped from the backend error envelope
 * (architecture doc §20.4). All HTTP failures reaching application code
 * are instances of this shape — never raw HttpErrorResponse.
 */
export interface ApiFieldError {
  field: string;
  code: string;
  message: string;
}

export interface ApiError {
  /** Stable machine-readable error code (e.g. "VALIDATION_ERROR"). */
  code: string;
  /** Human-readable message, safe to display. */
  message: string;
  /** HTTP status code. */
  status: number;
  /** Correlation ID for support/log lookup. */
  correlationId?: string;
  timestamp?: string;
  /** Per-field validation errors (422 responses). */
  fields: ApiFieldError[];
}

export function isApiError(value: unknown): value is ApiError {
  return (
    typeof value === 'object' &&
    value !== null &&
    'code' in value &&
    'status' in value &&
    'fields' in value
  );
}
