import { Component, OnInit, OnDestroy, inject, signal, effect, ChangeDetectorRef, ChangeDetectionStrategy } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';

import { LiveInterviewRoomService } from './live-interview-room.service';
import { WebRtcMediaService } from './webrtc-media.service';
import { CollaborativeEditorComponent } from './collaborative-editor.component';
import { LiveInterviewApiService } from '../data/live-interview.api';
import { OrgContextService } from '../../../core/tenancy/org-context.service';
import { NotificationService } from '../../../core/services/notification.service';
import { AiaIcon } from '../../../shared/ui/icon/icon';

@Component({
  selector: 'app-live-interview-room',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [CommonModule, FormsModule, CollaborativeEditorComponent, AiaIcon],
  providers: [LiveInterviewRoomService, WebRtcMediaService],
  templateUrl: './live-interview-room.html',
  styleUrl: './live-interview-room.scss',
})
export class LiveInterviewRoomComponent implements OnInit, OnDestroy {
  protected readonly room = inject(LiveInterviewRoomService);
  protected readonly media = inject(WebRtcMediaService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly api = inject(LiveInterviewApiService);
  private readonly orgContext = inject(OrgContextService);
  private readonly notification = inject(NotificationService);
  private readonly cdr = inject(ChangeDetectorRef);

  // Local state
  protected readonly activeTab = signal<'chat' | 'notes' | 'code'>('chat');
  protected chatInput = '';
  protected noteInput = '';
  private readonly _showLeaveConfirm = signal(false);
  private readonly _showEndConfirm = signal(false);

  protected readonly showLeaveConfirm = this._showLeaveConfirm.asReadonly();
  protected readonly showEndConfirm = this._showEndConfirm.asReadonly();
  protected readonly candidateRoomUrl = signal<string | null>(null);

  protected readonly isMuted = this.media.isMuted;
  protected readonly isVideoOff = this.media.isVideoOff;

  // Field initializers run in the component's injection context, so these
  // effects are created safely (never inside ngOnInit, which is not one).
  private readonly _streamVersionEffect = effect(() => {
    // Reflect remote stream changes into OnPush change detection.
    this.media.streamVersion();
    this.cdr.markForCheck();
  });

  private readonly _peerSyncEffect = effect(() => {
    // Keep peer connections in sync with the joined participant list.
    const myId = this.room.myParticipantId();
    for (const participant of this.room.participants()) {
      if (participant.presenceStatus === 'JOINED' || participant.presenceStatus === 'RECONNECTING') {
        this.media.ensurePeer(participant.id);
      } else if (participant.id !== myId) {
        this.media.removePeer(participant.id);
      }
    }
  });

  ngOnInit(): void {
    const interviewId = this.route.snapshot.paramMap.get('interviewId');
    const orgId = this.orgContext.orgId();

    if (interviewId && orgId) {
      this.room.join(orgId, interviewId).then(() => {
        this.media.start().catch((err) => {
          this.notification.notify('error', 'Could not start camera/mic');
          console.error(err);
        });
      }).catch((err) => {
        const message = err instanceof Error ? err.message : 'The interview room refused the connection';
        this.notification.notify('error', `Failed to join interview room: ${message}`);
        console.error(err);
      });
    }
  }

  ngOnDestroy(): void {
    this.media.stop();
    this.room.leave();
  }

  protected reconnect(): void {
    const interviewId = this.route.snapshot.paramMap.get('interviewId');
    const orgId = this.orgContext.orgId();

    if (interviewId && orgId) {
      this.room.join(orgId, interviewId);
    }
  }

  protected confirmLeave(): void {
    this._showLeaveConfirm.set(true);
  }

  protected cancelLeave(): void {
    this._showLeaveConfirm.set(false);
  }

  protected doLeave(): void {
    this._showLeaveConfirm.set(false);
    this.room.leave();
    this.router.navigate(['../..'], { relativeTo: this.route });
  }

  protected confirmEnd(): void {
    this._showEndConfirm.set(true);
  }

  protected cancelEnd(): void {
    this._showEndConfirm.set(false);
  }

  protected doEnd(): void {
    this._showEndConfirm.set(false);
    this.completeInterview();
  }

  /** Opens the waiting room so the candidate can join (SCHEDULED → LOBBY). */
  protected async openLobby(): Promise<void> {
    const orgId = this.orgContext.orgId();
    const interviewId = this.room.interview()?.id;
    if (!orgId || !interviewId) return;

    try {
      const response = await this.api.openLobby(orgId, interviewId).toPromise();
      this.candidateRoomUrl.set(response?.candidateRoomUrl ?? null);
      this.notification.notify('success', 'Lobby opened. The candidate can join now.');
    } catch {
      this.notification.notify('error', 'Could not open the lobby.');
    }
  }

  protected async copyCandidateLink(): Promise<void> {
    const orgId = this.orgContext.orgId();
    const interviewId = this.room.interview()?.id;
    if (!orgId || !interviewId) return;

    try {
      const response = await this.api.createCandidateLink(orgId, interviewId).toPromise();
      if (!response?.candidateRoomUrl) {
        throw new Error('The server did not return a candidate link.');
      }
      this.candidateRoomUrl.set(response.candidateRoomUrl);
      try {
        await navigator.clipboard.writeText(response.candidateRoomUrl);
        this.notification.notify('success', 'Candidate link copied. Email delivery was retried.');
      } catch (error) {
        this.notification.notify('info', 'Candidate link ready. Copy it from the room.');
        console.error(error);
      }
    } catch (error) {
      this.notification.notify('error', 'Could not create or copy the candidate link.');
      console.error(error);
    }
  }

  protected async startInterview(): Promise<void> {
    const orgId = this.orgContext.orgId();
    const interviewId = this.room.interview()?.id;
    if (!orgId || !interviewId) return;

    try {
      await this.api.start(orgId, interviewId).toPromise();
      this.notification.notify('success', 'Interview started');
    } catch {
      this.notification.notify('error', 'Failed to start interview');
    }
  }

  protected async pauseInterview(): Promise<void> {
    const orgId = this.orgContext.orgId();
    const interviewId = this.room.interview()?.id;
    if (!orgId || !interviewId) return;

    try {
      await this.api.pause(orgId, interviewId).toPromise();
      this.notification.notify('info', 'Interview paused');
    } catch {
      this.notification.notify('error', 'Failed to pause interview');
    }
  }

  protected async resumeInterview(): Promise<void> {
    const orgId = this.orgContext.orgId();
    const interviewId = this.room.interview()?.id;
    if (!orgId || !interviewId) return;

    try {
      await this.api.resume(orgId, interviewId).toPromise();
      this.notification.notify('success', 'Interview resumed');
    } catch {
      this.notification.notify('error', 'Failed to resume interview');
    }
  }

  protected async completeInterview(): Promise<void> {
    const orgId = this.orgContext.orgId();
    const interviewId = this.room.interview()?.id;
    if (!orgId || !interviewId) return;

    try {
      await this.api.complete(orgId, interviewId).toPromise();
      this.notification.notify('success', 'Interview completed');
      this.router.navigate(['../..'], { relativeTo: this.route });
    } catch {
      this.notification.notify('error', 'Failed to complete interview');
    }
  }

  protected sendChat(): void {
    if (!this.chatInput.trim()) return;
    this.room.sendChat(this.chatInput);
    this.chatInput = '';
  }

  protected async addNote(): Promise<void> {
    if (!this.noteInput.trim()) return;
    try {
      await this.room.createNote(this.noteInput);
      this.noteInput = '';
    } catch {
      this.notification.notify('error', 'Failed to add note');
    }
  }

  protected toggleMute(): void {
    this.media.toggleMute();
  }

  protected toggleVideo(): void {
    this.media.toggleVideo();
  }

  protected getCandidateId(): number | null {
    return this.room.participants().find((p) => p.type === 'CANDIDATE')?.id ?? null;
  }

  protected formatTime(ms: number): string {
    const totalSeconds = Math.floor(ms / 1000);
    const hours = Math.floor(totalSeconds / 3600);
    const minutes = Math.floor((totalSeconds % 3600) / 60);
    const seconds = totalSeconds % 60;

    if (hours > 0) {
      return `${hours}:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}`;
    }
    return `${minutes}:${seconds.toString().padStart(2, '0')}`;
  }

  protected formatChatTime(dateStr: string): string {
    const date = new Date(dateStr);
    return date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  }

  protected isTimeWarning(): boolean {
    const remaining = this.room.remainingMs();
    return remaining > 0 && remaining < 5 * 60 * 1000; // Less than 5 minutes
  }

  protected getStatusClass(status?: string): string {
    switch (status) {
      case 'LIVE': return 'live-status--live';
      case 'LOBBY': return 'live-status--lobby';
      case 'PAUSED': return 'live-status--paused';
      case 'COMPLETED': return 'live-status--completed';
      case 'CANCELLED': return 'live-status--cancelled';
      default: return '';
    }
  }

  protected getCandidateName(): string {
    const candidate = this.room.participants().find((p) => p.type === 'CANDIDATE');
    return candidate?.displayName || 'Candidate';
  }

  protected getParticipantInitial(name: string): string {
    return name.charAt(0).toUpperCase();
  }

  protected getParticipantTypeClass(type: string): string {
    switch (type) {
      case 'INTERVIEWER': return 'participant--interviewer';
      case 'CANDIDATE': return 'participant--candidate';
      case 'OBSERVER': return 'participant--observer';
      default: return '';
    }
  }
}
