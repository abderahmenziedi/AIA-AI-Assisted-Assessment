import { Injectable, inject, signal } from '@angular/core';

import { environment } from '../../../../environments/environment';
import { LiveInterviewRoomService } from './live-interview-room.service';
import { WsSignalBroadcast } from '../data/live-interview.models';

/**
 * WebRTC media orchestration for a live interview room (B1).
 *
 * <p>One {@link RTCPeerConnection} per remote participant, negotiated with the
 * "perfect negotiation" polite-peer pattern (the participant with the smaller
 * participant id yields on glare). Signals travel over the existing STOMP
 * room topic in both directions: this service only processes signals that
 * target its own participant id and ignores echoes of its own messages.</p>
 *
 * <p>ICE servers come from {@code environment.webrtc.iceServers}: STUN alone
 * works over local networks and localhost, while a TURN relay entry is needed
 * once peers are separated by restrictive NATs (see the production
 * environment file for where to supply it).</p>
 */
@Injectable()
export class WebRtcMediaService {
  private readonly room = inject(LiveInterviewRoomService);

  private readonly _localStream = signal<MediaStream | null>(null);
  private readonly _isMuted = signal(false);
  private readonly _isVideoOff = signal(false);

  /** Remote streams keyed by participant id; bumped on every mutation. */
  private readonly remoteStreams = new Map<number, MediaStream>();
  private readonly _streamVersion = signal(0);

  private readonly peerConnections = new Map<number, RTCPeerConnection>();
  /** Peer ids that already received the local tracks (single-attach guard). */
  private readonly localTracksAttached = new Set<number>();
  private unregisterSignal: (() => void) | null = null;
  private started = false;

  readonly localStream = this._localStream.asReadonly();
  readonly isMuted = this._isMuted.asReadonly();
  readonly isVideoOff = this._isVideoOff.asReadonly();
  readonly streamVersion = this._streamVersion.asReadonly();

  /** ICE servers resolved from the build environment, with a STUN fallback. */
  private static readonly ICE_SERVERS: RTCIceServer[] =
    environment.webrtc?.iceServers?.length
      ? environment.webrtc.iceServers
      : [{ urls: 'stun:stun.l.google.com:19302' }];

  /** Captures the local camera/mic and starts listening for signals. */
  async start(): Promise<void> {
    if (this.started) return;
    if (this.room.myParticipantId() === null) {
      throw new Error('Not joined to a room yet');
    }
    this.started = true;

    this.unregisterSignal = this.room.onSignal((s) => this.onSignal(s));

    try {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: { width: { ideal: 1280 }, height: { ideal: 720 } },
        audio: true,
      });
      this._localStream.set(stream);
      // Attach to any peers that were already negotiated.
      this.peerConnections.forEach((pc, participantId) => {
        if (!this.localTracksAttached.has(participantId)) {
          stream.getTracks().forEach((track) => pc.addTrack(track, stream));
          this.localTracksAttached.add(participantId);
        }
      });
      this.bump();
    } catch (err) {
      console.warn('[WebRtc] No local media (audio-only or none):', err);
      this._localStream.set(null);
    }
  }

  /**
   * Ensures a peer connection exists for a joined participant and initiates
   * negotiation when this peer is the polite-side initiator.
   */
  ensurePeer(participantId: number): void {
    if (participantId === this.room.myParticipantId()) return;
    if (this.peerConnections.has(participantId)) return;

    const pc = this.createPeerConnection(participantId);
    this.peerConnections.set(participantId, pc);
    this.attachLocalTracks(participantId);
  }

  /** Tears down one remote connection (e.g. participant left). */
  removePeer(participantId: number): void {
    const pc = this.peerConnections.get(participantId);
    if (pc) {
      pc.close();
      this.peerConnections.delete(participantId);
    }
    this.localTracksAttached.delete(participantId);
    if (this.remoteStreams.delete(participantId)) {
      this.bump();
    }
  }

  /** Returns the remote stream for a participant, if any. */
  remoteStreamOf(participantId: number): MediaStream | null {
    return this.remoteStreams.get(participantId) ?? null;
  }

  toggleMute(): void {
    const next = !this._isMuted();
    this._isMuted.set(next);
    this._localStream()?.getAudioTracks().forEach((t) => (t.enabled = !next));
  }

  toggleVideo(): void {
    const next = !this._isVideoOff();
    this._isVideoOff.set(next);
    this._localStream()?.getVideoTracks().forEach((t) => (t.enabled = !next));
  }

  /** Stops camera/mic and closes every peer connection. */
  stop(): void {
    this.unregisterSignal?.();
    this.unregisterSignal = null;

    this.peerConnections.forEach((pc) => pc.close());
    this.peerConnections.clear();
    this.localTracksAttached.clear();
    this.remoteStreams.clear();

    this._localStream()?.getTracks().forEach((t) => t.stop());
    this._localStream.set(null);
    this.remoteStreams.clear();
    this._isMuted.set(false);
    this._isVideoOff.set(false);
    this._streamVersion.set(0);
    this.started = false;
  }

  // ------------------------------------------------------------------
  // Internal
  // ------------------------------------------------------------------

  private createPeerConnection(participantId: number): RTCPeerConnection {
    const pc = new RTCPeerConnection({ iceServers: WebRtcMediaService.ICE_SERVERS });

    pc.onicecandidate = (event) => {
      if (event.candidate) {
        this.room.sendSignal(
          'ice-candidate',
          participantId,
          JSON.stringify(event.candidate)
        );
      }
    };

    pc.ontrack = (event) => {
      const [stream] = event.streams;
      if (stream) {
        this.remoteStreams.set(participantId, stream);
        this.bump();
      }
    };

    pc.onconnectionstatechange = () => {
      const state = pc.connectionState;
      if (state === 'failed') {
        console.warn(`[WebRtc] Connection to participant ${participantId} failed`);
        this.removePeer(participantId);
      } else if (state === 'disconnected' || state === 'closed') {
        this.remoteStreams.delete(participantId);
        this.bump();
      }
    };

    pc.onnegotiationneeded = async () => {
      try {
        await pc.setLocalDescription();
        this.room.sendSignal('offer', participantId, JSON.stringify(pc.localDescription));
      } catch (err) {
        console.error('[WebRtc] Negotiation failed:', err);
      }
    };

    // Perfect negotiation: requests an initial offer when both peers are
    // up, so the polite side (smaller participant id) drives the call.
    void this.negotiateIfInitiator(pc, participantId);
    return pc;
  }

  private async negotiateIfInitiator(
    pc: RTCPeerConnection,
    participantId: number
  ): Promise<void> {
    const myId = this.room.myParticipantId();
    if (myId === null) return;
    // The lower id politely initiates; glare is resolved by perfect negotiation.
    if (myId > participantId) {
      try {
        await pc.setLocalDescription();
        this.room.sendSignal('offer', participantId, JSON.stringify(pc.localDescription));
      } catch (err) {
        console.error('[WebRtc] Initial offer failed:', err);
      }
    }
  }

  private isAddressedToMe(signal: WsSignalBroadcast): boolean {
    if (signal.fromParticipantId === null) return false;
    if (signal.fromParticipantId === this.room.myParticipantId()) return false;
    const target = signal.targetParticipantId;
    return target === null || target === this.room.myParticipantId();
  }

  private async onSignal(signal: WsSignalBroadcast): Promise<void> {
    if (!this.isAddressedToMe(signal)) return;
    const peerId = signal.fromParticipantId as number;
    await this.ensurePeerForSignal(peerId);

    const pc = this.peerConnections.get(peerId);
    if (!pc) return;

    const polite = (this.room.myParticipantId() ?? 0) < peerId;

    try {
      switch (signal.type) {
        case 'offer': {
          const description = JSON.parse(signal.data) as RTCSessionDescriptionInit;
          const offerCollision =
            description.type === 'offer' &&
            (pc.signalingState !== 'stable');
          const ignoreOffer = !polite && offerCollision;
          if (ignoreOffer) return;
          await pc.setRemoteDescription(description);
          await pc.setLocalDescription();
          this.room.sendSignal('answer', peerId, JSON.stringify(pc.localDescription));
          break;
        }
        case 'answer': {
          const description = JSON.parse(signal.data) as RTCSessionDescriptionInit;
          await pc.setRemoteDescription(description);
          break;
        }
        case 'ice-candidate': {
          const candidate = JSON.parse(signal.data) as RTCIceCandidateInit;
          try {
            await pc.addIceCandidate(candidate);
          } catch (err) {
            if (!(err instanceof DOMException) || err.name !== 'InvalidStateError') {
              console.warn('[WebRtc] addIceCandidate rejected:', err);
            }
          }
          break;
        }
      }
    } catch (err) {
      console.error('[WebRtc] Signal handling failed:', err);
    }
  }

  private async ensurePeerForSignal(peerId: number): Promise<void> {
    if (!this.peerConnections.has(peerId)) {
      this.ensurePeer(peerId);
      this.attachLocalTracks(peerId);
    }
  }

  /** Attaches the local media tracks to a peer exactly once. */
  private attachLocalTracks(participantId: number): void {
    if (this.localTracksAttached.has(participantId)) return;
    const local = this._localStream();
    const pc = this.peerConnections.get(participantId);
    if (!pc || !local) return;
    local.getTracks().forEach((track) => pc.addTrack(track, local));
    this.localTracksAttached.add(participantId);
  }

  private bump(): void {
    this._streamVersion.update((v) => v + 1);
  }
}