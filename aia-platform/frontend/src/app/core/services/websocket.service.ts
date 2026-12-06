import { Injectable, inject, signal, computed } from '@angular/core';
import { Subject, Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { TokenStore } from '../auth/token-store';
// Static named import: the dynamic `const { Client } = await import(...)` resolved
// to undefined in the production bundle ("t is not a constructor"), so the live
// room could never open its WebSocket.
import { Client } from '@stomp/stompjs';

// Inline STOMP types to avoid external dependency issues
interface StompSubscription {
  unsubscribe(): void;
}

interface StompMessage {
  body: string;
}

interface StompFrame {
  headers: Record<string, string>;
  body: string;
}

export type ConnectionStatus = 'disconnected' | 'connecting' | 'connected' | 'error';

/**
 * WebSocket/STOMP service for real-time communication (P14).
 *
 * Uses STOMP over WebSocket for pub/sub messaging with the backend.
 * Authentication is handled via Bearer token in STOMP CONNECT headers.
 *
 * Note: Requires @stomp/stompjs package to be installed:
 * npm install @stomp/stompjs
 */
@Injectable({ providedIn: 'root' })
export class WebSocketService {
  private readonly tokenStore = inject(TokenStore);

  // eslint-disable-next-line @typescript-eslint/no-explicit-any
  private client: any = null;
  private subscriptions = new Map<string, StompSubscription>();
  private messageSubjects = new Map<string, Subject<unknown>>();

  // Reactive state
  private readonly _status = signal<ConnectionStatus>('disconnected');
  readonly status = this._status.asReadonly();
  readonly isConnected = computed(() => this._status() === 'connected');

  /**
   * Connects to the WebSocket server. Recruiters authenticate with their
   * access token; candidates pass their invitation token as `connectHeaders`
   * (candidates hold no account).
   */
  async connect(connectHeaders?: Record<string, string>): Promise<void> {
    if (this.client?.connected) {
      return;
    }

    let headers = connectHeaders;
    if (!headers) {
      const token = this.tokenStore.accessToken();
      if (!token) {
        this._status.set('error');
        throw new Error('No access token available');
      }
      headers = { Authorization: `Bearer ${token}` };
    }

    this._status.set('connecting');

    return new Promise((resolve, reject) => {
      this.client = new Client({
        brokerURL: this.getWebSocketUrl(),
        connectHeaders: headers,
        debug: (str: string) => {
          if (!environment.production) {
            console.debug('[STOMP]', str);
          }
        },
        reconnectDelay: 5000,
        heartbeatIncoming: 10000,
        heartbeatOutgoing: 10000,
      });

      this.client.onConnect = () => {
        this._status.set('connected');
        resolve();
      };

      this.client.onStompError = (frame: StompFrame) => {
        console.error('[STOMP] Error:', frame.headers['message'], frame.body);
        this._status.set('error');
        reject(new Error(frame.headers['message'] || 'STOMP connection error'));
      };

      this.client.onDisconnect = () => {
        this._status.set('disconnected');
        this.clearSubscriptions();
      };

      this.client.onWebSocketClose = () => {
        if (this._status() === 'connected') {
          this._status.set('disconnected');
        }
      };

      this.client.activate();
    });
  }

  /**
   * Disconnects from the WebSocket server.
   */
  disconnect(): void {
    if (this.client) {
      this.clearSubscriptions();
      this.client.deactivate();
      this.client = null;
      this._status.set('disconnected');
    }
  }

  /**
   * Subscribes to a STOMP destination.
   */
  subscribe<T>(destination: string): Observable<T> {
    if (!this.messageSubjects.has(destination)) {
      this.messageSubjects.set(destination, new Subject<unknown>());
    }

    const subject = this.messageSubjects.get(destination)!;

    if (this.client?.connected && !this.subscriptions.has(destination)) {
      const subscription = this.client.subscribe(destination, (message: StompMessage) => {
        try {
          const body = JSON.parse(message.body);
          subject.next(body);
        } catch (e) {
          console.error('[STOMP] Failed to parse message:', e);
        }
      });
      this.subscriptions.set(destination, subscription);
    }

    return subject.asObservable() as Observable<T>;
  }

  /**
   * Unsubscribes from a STOMP destination.
   */
  unsubscribe(destination: string): void {
    const subscription = this.subscriptions.get(destination);
    if (subscription) {
      subscription.unsubscribe();
      this.subscriptions.delete(destination);
    }
    this.messageSubjects.delete(destination);
  }

  /**
   * Sends a message to a STOMP destination.
   */
  send(destination: string, body: unknown): void {
    if (!this.client?.connected) {
      console.error('[STOMP] Cannot send: not connected');
      return;
    }

    this.client.publish({
      destination,
      body: JSON.stringify(body),
    });
  }

  /**
   * Sends a message and waits for a user-specific response.
   */
  sendAndReceive<T>(
    destination: string,
    body: unknown,
    responseQueue: string,
    errorQueue = '/user/queue/live/errors'
  ): Promise<T> {
    return new Promise((resolve, reject) => {
      let responseSubscription: { unsubscribe(): void } | undefined;
      let errorSubscription: { unsubscribe(): void } | undefined;
      const cleanup = () => {
        clearTimeout(timeout);
        this.unsubscribe(responseQueue);
        this.unsubscribe(errorQueue);
        responseSubscription?.unsubscribe();
        errorSubscription?.unsubscribe();
      };
      const timeout = setTimeout(() => {
        cleanup();
        reject(new Error('Response timeout'));
      }, 30000);

      responseSubscription = this.subscribe<T>(responseQueue).subscribe({
        next: (response) => {
          cleanup();
          resolve(response);
        },
        error: (err) => {
          cleanup();
          reject(err);
        },
      });

      errorSubscription = this.subscribe<{ message?: string }>(errorQueue).subscribe({
        next: (error) => {
          cleanup();
          reject(new Error(error.message || 'WebSocket request was refused'));
        },
        error: (err) => {
          cleanup();
          reject(err);
        },
      });

      this.send(destination, body);
    });
  }

  private getWebSocketUrl(): string {
    return environment.wsUrl;
  }

  private clearSubscriptions(): void {
    this.subscriptions.forEach((sub) => sub.unsubscribe());
    this.subscriptions.clear();
    this.messageSubjects.forEach((subject) => subject.complete());
    this.messageSubjects.clear();
  }
}
