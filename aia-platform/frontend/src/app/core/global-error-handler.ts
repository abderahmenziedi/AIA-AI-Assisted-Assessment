import { ErrorHandler, Injectable, inject } from '@angular/core';
import { isApiError } from './http/api-error.model';
import { NotificationService } from './services/notification.service';

/**
 * Last-resort error handling foundation.
 * Expected API errors should be handled where they occur (inline field
 * errors, contextual states); anything that escapes lands here and is
 * logged + surfaced as a non-technical toast.
 */
@Injectable()
export class GlobalErrorHandler implements ErrorHandler {
  private readonly notifications = inject(NotificationService);

  handleError(error: unknown): void {
    console.error('[AIA] Unhandled error', error);

    const unwrapped = unwrapRejection(error);
    if (isApiError(unwrapped)) {
      this.notifications.notify('error', unwrapped.message);
    } else {
      this.notifications.notify('error', 'Something went wrong. Please try again.');
    }
  }
}

function unwrapRejection(error: unknown): unknown {
  if (typeof error === 'object' && error !== null && 'rejection' in error) {
    return (error as { rejection: unknown }).rejection;
  }
  return error;
}
