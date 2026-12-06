import { Injectable, signal } from '@angular/core';

export type NotificationKind = 'info' | 'success' | 'warning' | 'error';

export interface AppNotification {
  id: number;
  kind: NotificationKind;
  message: string;
}

const AUTO_DISMISS_MS = 6000;

/**
 * Application-wide notification (toast) strategy.
 * Features call `notify()`; the app shell renders the queue.
 * Errors surfaced here must already be human-readable (ApiError.message).
 */
@Injectable({ providedIn: 'root' })
export class NotificationService {
  private nextId = 1;

  readonly notifications = signal<AppNotification[]>([]);

  notify(kind: NotificationKind, message: string): void {
    const notification: AppNotification = { id: this.nextId++, kind, message };
    this.notifications.update((current) => [...current, notification]);
    setTimeout(() => this.dismiss(notification.id), AUTO_DISMISS_MS);
  }

  dismiss(id: number): void {
    this.notifications.update((current) => current.filter((n) => n.id !== id));
  }
}
