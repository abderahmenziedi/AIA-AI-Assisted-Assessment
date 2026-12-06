import { ChangeDetectionStrategy, Component, DestroyRef, OnDestroy, OnInit, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute } from '@angular/router';
import { WebSocketService } from '../../../core/services/websocket.service';
import { environment } from '../../../../environments/environment';
import { CandidateLiveApiService, CandidateLiveInterview, CandidateLiveStatus } from '../data/candidate-live.api';

interface Participant { id: number; type: string; displayName: string; presenceStatus: string; }
interface RoomState { status: CandidateLiveStatus | 'COMPLETED' | 'CANCELLED' | 'EXPIRED'; elapsedMs: number; remainingMs: number; }
interface JoinResponse extends RoomState { participantId: number; participantType: string; }
interface Signal { fromParticipantId: number | null; type: 'offer' | 'answer' | 'ice-candidate'; targetParticipantId: number | null; data: string; }
interface ChatMessage { id: string; senderType: string; senderDisplay: string; message: string; timestamp: string; }
interface EditorOp { clientOpId: string; from: number; to: number; insert: string; }

type PageState = 'loading' | 'not-open' | 'joining' | 'waiting' | 'live' | 'paused' | 'ended' | 'refused' | 'error';

@Component({
  selector: 'aia-candidate-live-page',
  templateUrl: './candidate-live-page.html',
  styleUrl: './candidate-live-page.scss',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [CommonModule, FormsModule],
})
export class CandidateLivePage implements OnInit, OnDestroy {
  private readonly route = inject(ActivatedRoute);
  private readonly api = inject(CandidateLiveApiService);
  private readonly ws = inject(WebSocketService);
  private readonly destroyRef = inject(DestroyRef);

  readonly state = signal<PageState>('loading');
  readonly durationMinutes = signal<number | null>(null);
  readonly elapsedMs = signal(0);
  readonly remainingMs = signal(0);
  readonly participants = signal<Participant[]>([]);
  readonly messages = signal<ChatMessage[]>([]);
  readonly editorContent = signal('');
  readonly refusedReason = signal('');
  readonly localStream = signal<MediaStream | null>(null);
  readonly remoteStream = signal<MediaStream | null>(null);
  readonly isMuted = signal(false);
  readonly isVideoOff = signal(false);
  chatInput = '';
  private token = '';
  private interviewId: string | null = null;
  private myParticipantId: number | null = null;
  private readonly peerConnections = new Map<number, RTCPeerConnection>();
  private editorApplyingRemote = false;
  private heartbeat: ReturnType<typeof setInterval> | null = null;

  ngOnInit(): void {
    this.token = this.route.snapshot.paramMap.get('token') ?? '';
    this.destroyRef.onDestroy(() => this.cleanup());
    this.load();
  }

  ngOnDestroy(): void { this.cleanup(); }
  retry(): void { this.load(); }
  formatTime(ms: number): string {
    const totalSeconds = Math.max(0, Math.floor(ms / 1000));
    return `${Math.floor(totalSeconds / 60)}:${String(totalSeconds % 60).padStart(2, '0')}`;
  }

  async sendChat(): Promise<void> {
    const message = this.chatInput.trim();
    if (!message || !this.interviewId) return;
    this.ws.send(`/app/live/${this.interviewId}/chat`, { message });
    this.chatInput = '';
  }

  toggleMute(): void {
    const muted = !this.isMuted();
    this.isMuted.set(muted);
    this.localStream()?.getAudioTracks().forEach((track) => (track.enabled = !muted));
  }

  toggleVideo(): void {
    const off = !this.isVideoOff();
    this.isVideoOff.set(off);
    this.localStream()?.getVideoTracks().forEach((track) => (track.enabled = !off));
  }

  onEditorInput(value: string): void {
    if (this.editorApplyingRemote || !this.interviewId) return;
    const previous = this.editorContent();
    let start = 0;
    while (start < previous.length && start < value.length && previous[start] === value[start]) start++;
    let oldEnd = previous.length;
    let newEnd = value.length;
    while (oldEnd > start && newEnd > start && previous[oldEnd - 1] === value[newEnd - 1]) { oldEnd--; newEnd--; }
    this.ws.send(`/app/live/${this.interviewId}/editor`, {
      clientOpId: crypto.randomUUID(), type: 'replace', from: start, to: oldEnd, insert: value.slice(start, newEnd),
    });
    this.editorContent.set(value);
  }

  private load(): void {
    this.state.set('loading');
    this.api.current(this.token).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (interview) => this.onInterview(interview),
      error: (error: { status?: number }) => this.state.set(error?.status === 404 ? 'error' : 'error'),
    });
  }

  private onInterview(interview: CandidateLiveInterview): void {
    this.interviewId = interview.interviewId;
    this.durationMinutes.set(interview.durationMinutes);
    if (interview.status === 'SCHEDULED') { this.state.set('not-open'); return; }
    void this.joinRoom(interview.interviewId);
  }

  private async joinRoom(interviewId: string): Promise<void> {
    this.state.set('joining');
    try {
      await this.ws.connect(CandidateLiveApiService.connectHeaders(this.token));
      this.ws.subscribe<RoomState>(`/topic/live/${interviewId}/state`).pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe((message) => this.applyStatus(message.status, message));
      this.ws.subscribe<{ participants: Participant[] }>(`/topic/live/${interviewId}/participants`)
        .pipe(takeUntilDestroyed(this.destroyRef)).subscribe((message) => {
          this.participants.set(message.participants);
          if (this.myParticipantId !== null) {
            message.participants.filter((p) => p.presenceStatus === 'JOINED' && p.id !== this.myParticipantId)
              .forEach((p) => this.ensurePeer(p.id));
          }
        });
      this.ws.subscribe<ChatMessage>(`/topic/live/${interviewId}/chat`).pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe((message) => this.messages.update((items) => [...items, message]));
      this.ws.subscribe<Signal>(`/topic/live/${interviewId}/signal`).pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe((signal) => void this.onSignal(signal));
      this.ws.subscribe<EditorOp>(`/topic/live/${interviewId}/editor`).pipe(takeUntilDestroyed(this.destroyRef))
        .subscribe((op) => this.applyEditorOp(op));
      const joined = await this.ws.sendAndReceive<JoinResponse>(
        `/app/live/${interviewId}/candidate-join`, {}, '/user/queue/live/joined');
      this.myParticipantId = joined.participantId;
      this.participants().filter((p) => p.presenceStatus === 'JOINED' && p.id !== this.myParticipantId)
        .forEach((p) => this.ensurePeer(p.id));
      this.applyStatus(joined.status, joined);
      this.heartbeat = setInterval(() => this.ws.send(`/app/live/${interviewId}/heartbeat`, {}), 10000);
      await this.startMedia();
    } catch (error) {
      this.refusedReason.set(error instanceof Error ? error.message : 'The room refused the connection.');
      this.state.set('refused');
    }
  }

  private applyStatus(status: RoomState['status'], sync?: RoomState): void {
    if (sync) { this.elapsedMs.set(sync.elapsedMs ?? 0); this.remainingMs.set(sync.remainingMs ?? 0); }
    if (status === 'LOBBY') this.state.set('waiting');
    else if (status === 'LIVE') this.state.set('live');
    else if (status === 'PAUSED') this.state.set('paused');
    else if (status === 'COMPLETED' || status === 'CANCELLED' || status === 'EXPIRED') { this.state.set('ended'); this.cleanup(); }
    else this.state.set('not-open');
  }

  private async startMedia(): Promise<void> {
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ video: true, audio: true });
      this.localStream.set(stream);
      this.participants().filter((p) => p.id !== this.myParticipantId && p.presenceStatus === 'JOINED')
        .forEach((p) => this.ensurePeer(p.id));
    } catch (error) {
      console.warn('[CandidateLive] Camera/microphone unavailable:', error);
    }
  }

  private ensurePeer(participantId: number): RTCPeerConnection {
    const existing = this.peerConnections.get(participantId);
    if (existing) return existing;
    const pc = new RTCPeerConnection({ iceServers: environment.webrtc.iceServers });
    this.localStream()?.getTracks().forEach((track) => pc.addTrack(track, this.localStream()!));
    pc.ontrack = (event) => this.remoteStream.set(event.streams[0] ?? null);
    pc.onicecandidate = (event) => {
      if (event.candidate && this.interviewId) this.ws.send(`/app/live/${this.interviewId}/signal`, {
        type: 'ice-candidate', targetParticipantId: participantId, data: JSON.stringify(event.candidate),
      });
    };
    pc.onnegotiationneeded = async () => {
      if ((this.myParticipantId ?? 0) <= participantId || !this.interviewId) return;
      await pc.setLocalDescription();
      this.ws.send(`/app/live/${this.interviewId}/signal`, {
        type: 'offer', targetParticipantId: participantId, data: JSON.stringify(pc.localDescription),
      });
    };
    this.peerConnections.set(participantId, pc);
    return pc;
  }

  private async onSignal(signal: Signal): Promise<void> {
    if (!signal.fromParticipantId || signal.fromParticipantId === this.myParticipantId) return;
    const pc = this.ensurePeer(signal.fromParticipantId);
    if (signal.type === 'offer') {
      await pc.setRemoteDescription(JSON.parse(signal.data));
      await pc.setLocalDescription();
      if (this.interviewId) this.ws.send(`/app/live/${this.interviewId}/signal`, {
        type: 'answer', targetParticipantId: signal.fromParticipantId, data: JSON.stringify(pc.localDescription),
      });
    } else if (signal.type === 'answer') {
      await pc.setRemoteDescription(JSON.parse(signal.data));
    } else {
      await pc.addIceCandidate(JSON.parse(signal.data));
    }
  }

  private applyEditorOp(op: EditorOp): void {
    const current = this.editorContent();
    this.editorApplyingRemote = true;
    this.editorContent.set(current.slice(0, op.from) + op.insert + current.slice(op.to));
    queueMicrotask(() => (this.editorApplyingRemote = false));
  }

  private cleanup(): void {
    if (this.heartbeat) clearInterval(this.heartbeat);
    this.heartbeat = null;
    if (this.interviewId) this.ws.send(`/app/live/${this.interviewId}/leave`, {});
    this.peerConnections.forEach((pc) => pc.close());
    this.peerConnections.clear();
    this.localStream()?.getTracks().forEach((track) => track.stop());
    this.localStream.set(null);
    this.ws.disconnect();
  }
}
