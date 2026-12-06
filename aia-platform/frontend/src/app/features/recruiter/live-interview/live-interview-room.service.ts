import { Injectable, inject, signal, computed, DestroyRef } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { WebSocketService } from '../../../core/services/websocket.service';
import { LiveInterviewApiService } from '../data/live-interview.api';
import {
  LiveInterview,
  Participant,
  ParticipantType,
  ChatMessage,
  InterviewNote,
  PresenceStatus,
  WsChatBroadcast,
  WsStateBroadcast,
  WsParticipantsBroadcast,
  WsJoinResponse,
  WsSignalBroadcast,
  EditorOpPayload,
  EditorOpBroadcast,
} from '../data/live-interview.models';

export type RoomConnectionState = 'disconnected' | 'connecting' | 'connected' | 'error';

/**
 * Live Interview Room service (P14).
 *
 * Orchestrates real-time communication for a live interview session.
 * Manages WebSocket subscriptions, state synchronization, and WebRTC signaling.
 */
@Injectable()
export class LiveInterviewRoomService {
  private readonly ws = inject(WebSocketService);
  private readonly api = inject(LiveInterviewApiService);
  private readonly destroyRef = inject(DestroyRef);

  // Interview state
  private readonly _interview = signal<LiveInterview | null>(null);
  private readonly _participants = signal<Participant[]>([]);
  private readonly _chatMessages = signal<ChatMessage[]>([]);
  private readonly _notes = signal<InterviewNote[]>([]);
  private readonly _connectionState = signal<RoomConnectionState>('disconnected');
  private readonly _myParticipantId = signal<number | null>(null);
  private readonly _myParticipantType = signal<string | null>(null);

  // Timer state
  private readonly _elapsedMs = signal<number>(0);
  private readonly _remainingMs = signal<number>(0);
  private timerInterval: ReturnType<typeof setInterval> | null = null;

  // Public readonly signals
  readonly interview = this._interview.asReadonly();
  readonly participants = this._participants.asReadonly();
  readonly chatMessages = this._chatMessages.asReadonly();
  readonly notes = this._notes.asReadonly();
  readonly connectionState = this._connectionState.asReadonly();
  readonly myParticipantId = this._myParticipantId.asReadonly();
  readonly myParticipantType = this._myParticipantType.asReadonly();
  readonly elapsedMs = this._elapsedMs.asReadonly();
  readonly remainingMs = this._remainingMs.asReadonly();

  // Computed
  readonly isConnected = computed(() => this._connectionState() === 'connected');
  readonly isLive = computed(() => this._interview()?.status === 'LIVE');
  readonly isPaused = computed(() => this._interview()?.status === 'PAUSED');
  readonly isInLobby = computed(() => this._interview()?.status === 'LOBBY');
  readonly isCompleted = computed(() => {
    const status = this._interview()?.status;
    return status === 'COMPLETED' || status === 'CANCELLED' || status === 'EXPIRED';
  });
  readonly activeParticipants = computed(() =>
    this._participants().filter((p) => p.presenceStatus === 'JOINED' || p.presenceStatus === 'RECONNECTING')
  );
  readonly candidatePresent = computed(() =>
    this.activeParticipants().some((p) => p.type === 'CANDIDATE')
  );

  // WebRTC signaling subject
  private signalCallbacks: ((signal: WsSignalBroadcast) => void)[] = [];

  // Collaborative editor
  private editorCallbacks: ((op: EditorOpBroadcast) => void)[] = [];
  private editorOpBuffer: EditorOpBroadcast[] = [];

  private interviewId: string | null = null;
  private orgId: string | null = null;

  /**
   * Joins a live interview room.
   */
  async join(orgId: string, interviewId: string): Promise<void> {
    this.orgId = orgId;
    this.interviewId = interviewId;
    this._connectionState.set('connecting');

    try {
      // Load initial data
      let [interview, chat, notes] = await Promise.all([
        this.api.get(orgId, interviewId).toPromise(),
        this.api.getChat(orgId, interviewId).toPromise(),
        this.api.getNotes(orgId, interviewId).toPromise().catch(() => []),
      ]);

      if (interview?.status === 'SCHEDULED') {
        interview = await this.api.openLobby(orgId, interviewId).toPromise();
      }

      this._interview.set(interview!);
      this._chatMessages.set(chat || []);
      this._notes.set(notes || []);
      this._participants.set(interview!.participants);

      // Initialize timer
      this._elapsedMs.set(interview!.elapsedMs);
      this._remainingMs.set(interview!.remainingMs);

      // Connect WebSocket
      await this.ws.connect();

      // Subscribe to room topics
      this.subscribeToTopics(interviewId);

      // Join the room via WebSocket
      const joinResponse = await this.ws.sendAndReceive<WsJoinResponse>(
        `/app/live/${interviewId}/join`,
        {},
        '/user/queue/live/joined'
      );

      this._myParticipantId.set(joinResponse.participantId);
      this._myParticipantType.set(joinResponse.participantType);
      this._connectionState.set('connected');

      // Start timer if interview is live
      if (interview!.status === 'LIVE') {
        this.startTimer();
      }

      // Start heartbeat
      this.startHeartbeat(interviewId);
    } catch (error) {
      console.error('[LiveRoom] Failed to join:', error);
      this._connectionState.set('error');
      throw error;
    }
  }

  /**
   * Leaves the interview room.
   */
  leave(): void {
    if (this.interviewId) {
      this.ws.send(`/app/live/${this.interviewId}/leave`, {});
    }
    this.stopTimer();
    this.ws.disconnect();
    this._connectionState.set('disconnected');
    this.interviewId = null;
    this.orgId = null;
    this.editorOpBuffer = [];
  }

  /**
   * Sends a chat message.
   */
  sendChat(message: string): void {
    if (!this.interviewId) return;
    this.ws.send(`/app/live/${this.interviewId}/chat`, { message });
  }

  /**
   * Sends a WebRTC signal.
   */
  sendSignal(type: string, targetParticipantId: number | null, data: string): void {
    if (!this.interviewId) return;
    this.ws.send(`/app/live/${this.interviewId}/signal`, {
      type,
      targetParticipantId,
      data,
    });
  }

  /**
   * Registers a callback for WebRTC signals.
   */
  onSignal(callback: (signal: WsSignalBroadcast) => void): () => void {
    this.signalCallbacks.push(callback);
    return () => {
      this.signalCallbacks = this.signalCallbacks.filter((cb) => cb !== callback);
    };
  }

  /**
   * Sends a collaborative-editing op to the shared document.
   */
  sendEditorOp(payload: EditorOpPayload): void {
    if (!this.interviewId) return;
    this.ws.send(`/app/live/${this.interviewId}/editor`, payload);
  }

  /**
   * Registers a callback for collaborative-editor ops. Ops received before
   * registration (during document fetch) are replayed first, in order.
   */
  onEditorOp(callback: (op: EditorOpBroadcast) => void): () => void {
    for (const buffered of this.editorOpBuffer) {
      callback(buffered);
    }
    this.editorCallbacks.push(callback);
    return () => {
      this.editorCallbacks = this.editorCallbacks.filter((cb) => cb !== callback);
    };
  }

  /**
   * Creates a new note.
   */
  async createNote(content: string, stepId?: number): Promise<InterviewNote> {
    if (!this.orgId || !this.interviewId) {
      throw new Error('Not connected to a room');
    }
    const note = await this.api.createNote(this.orgId, this.interviewId, { content, stepId }).toPromise();
    this._notes.update((notes) => [...notes, note!]);
    return note!;
  }

  /**
   * Updates an existing note.
   */
  async updateNote(noteId: string, content: string): Promise<InterviewNote> {
    if (!this.orgId || !this.interviewId) {
      throw new Error('Not connected to a room');
    }
    const note = await this.api.updateNote(this.orgId, this.interviewId, noteId, { content }).toPromise();
    this._notes.update((notes) => notes.map((n) => (n.id === noteId ? note! : n)));
    return note!;
  }

  /**
   * Requests state sync from server.
   */
  async syncState(): Promise<void> {
    if (!this.interviewId) return;
    this.ws.send(`/app/live/${this.interviewId}/sync`, {});
  }

  private subscribeToTopics(interviewId: string): void {
    // State changes
    this.ws
      .subscribe<WsStateBroadcast>(`/topic/live/${interviewId}/state`)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((state) => {
        this._interview.update((interview) =>
          interview ? { ...interview, status: state.status, currentStepId: state.currentStepId } : null
        );
        this._elapsedMs.set(state.elapsedMs);
        this._remainingMs.set(state.remainingMs);

        if (state.status === 'LIVE') {
          this.startTimer();
        } else {
          this.stopTimer();
        }
      });

    // Participants
    this.ws
      .subscribe<WsParticipantsBroadcast>(`/topic/live/${interviewId}/participants`)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((data) => {
        this._participants.set(
          data.participants.map((p) => ({
            id: p.id,
            type: p.type as ParticipantType,
            displayName: p.displayName,
            presenceStatus: p.presenceStatus as PresenceStatus,
            joinedAt: null,
            lastSeenAt: null,
          }))
        );
      });

    // Chat
    this.ws
      .subscribe<WsChatBroadcast>(`/topic/live/${interviewId}/chat`)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((msg) => {
        const chatMessage: ChatMessage = {
          id: msg.id,
          senderType: msg.senderType as 'USER' | 'CANDIDATE',
          senderDisplay: msg.senderDisplay,
          message: msg.message,
          createdAt: msg.timestamp,
        };
        this._chatMessages.update((messages) => [...messages, chatMessage]);
      });

    // WebRTC signals
    this.ws
      .subscribe<WsSignalBroadcast>(`/topic/live/${interviewId}/signal`)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((signal) => {
        this.signalCallbacks.forEach((cb) => cb(signal));
      });

    // Collaborative editor ops. Ops arrive before the editor component
    // registers are buffered for replay on {@link #onEditorOp}.
    this.ws
      .subscribe<EditorOpBroadcast>(`/topic/live/${interviewId}/editor`)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe((op) => {
        this.editorOpBuffer.push(op);
        // Bound replay memory; stale ops are filtered by opSequence anyway.
        if (this.editorOpBuffer.length > 2000) {
          this.editorOpBuffer.splice(0, this.editorOpBuffer.length - 2000);
        }
        this.editorCallbacks.forEach((cb) => cb(op));
      });
  }

  private startTimer(): void {
    if (this.timerInterval) return;

    this.timerInterval = setInterval(() => {
      this._elapsedMs.update((ms) => ms + 1000);
      this._remainingMs.update((ms) => Math.max(0, ms - 1000));
    }, 1000);
  }

  private stopTimer(): void {
    if (this.timerInterval) {
      clearInterval(this.timerInterval);
      this.timerInterval = null;
    }
  }

  private startHeartbeat(interviewId: string): void {
    const heartbeatInterval = setInterval(() => {
      if (this._connectionState() === 'connected') {
        this.ws.send(`/app/live/${interviewId}/heartbeat`, {});
      } else {
        clearInterval(heartbeatInterval);
      }
    }, 30000);

    this.destroyRef.onDestroy(() => clearInterval(heartbeatInterval));
  }
}
