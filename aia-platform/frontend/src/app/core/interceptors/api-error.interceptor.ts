import { HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { catchError, throwError } from 'rxjs';
import { ApiError } from '../http/api-error.model';

interface BackendErrorEnvelope {
  error?: {
    code?: string;
    message?: string;
    correlationId?: string;
    timestamp?: string;
    fields?: { field: string; code: string; message: string }[];
  };
}

/**
 * Normalizes every failed HTTP response into a typed {@link ApiError}.
 * Application code handles ApiError only — never raw HttpErrorResponse.
 */
export const apiErrorInterceptor: HttpInterceptorFn = (req, next) => {
  return next(req).pipe(
    catchError((response: HttpErrorResponse) => throwError(() => toApiError(response))),
  );
};

function toApiError(response: HttpErrorResponse): ApiError {
  const envelope = (response.error ?? {}) as BackendErrorEnvelope;
  const body = envelope.error;

  if (body?.code) {
    return {
      code: body.code,
      message: body.message ?? 'An unexpected error occurred.',
      status: response.status,
      correlationId: body.correlationId,
      timestamp: body.timestamp,
      fields: body.fields ?? [],
    };
  }

  // Network failure or non-AIA response (proxy, gateway…).
  return {
    code: response.status === 0 ? 'NETWORK_ERROR' : 'UNEXPECTED_ERROR',
    message:
      response.status === 0
        ? 'Unable to reach the server. Check your connection and try again.'
        : 'An unexpected error occurred.',
    status: response.status,
    fields: [],
  };
}
