import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { ApiService } from '../../../core/http/api.service';
import {
  ChatMessage,
  CreateLiveInterviewInput,
  CreateNoteInput,
  EditorDocumentView,
  InterviewNote,
  InterviewState,
  LiveInterview,
  CandidateRoomLink,
  LiveInterviewSummary,
  Participant,
  SendChatInput,
  TimerSync,
  UpdateNoteInput,
} from './live-interview.models';

/**
 * Live Interview REST API service (P14).
 */
@Injectable({ providedIn: 'root' })
export class LiveInterviewApiService {
  private readonly api = inject(ApiService);

  // ========== Interview Lifecycle ==========

  /** Creates a new live interview for an application. */
  create(orgId: string, input: CreateLiveInterviewInput): Observable<LiveInterview> {
    return this.api.post<LiveInterview>(`/orgs/${orgId}/live-interviews`, input);
  }

  /** Lists active live interviews in the organization. */
  listActive(orgId: string): Observable<LiveInterviewSummary[]> {
    return this.api.get<LiveInterviewSummary[]>(`/orgs/${orgId}/live-interviews`);
  }

  /** Gets full details of a live interview. */
  get(orgId: string, interviewId: string): Observable<LiveInterview> {
    return this.api.get<LiveInterview>(`/orgs/${orgId}/live-interviews/${interviewId}`);
  }

  /** Gets current interview state with timer sync. */
  getState(orgId: string, interviewId: string): Observable<InterviewState> {
    return this.api.get<InterviewState>(`/orgs/${orgId}/live-interviews/${interviewId}/state`);
  }

  /** Opens the lobby (SCHEDULED → LOBBY). */
  openLobby(orgId: string, interviewId: string): Observable<LiveInterview> {
    return this.api.post<LiveInterview>(`/orgs/${orgId}/live-interviews/${interviewId}/open-lobby`);
  }

  /** Creates a fresh candidate link and retries the live-room email. */
  createCandidateLink(orgId: string, interviewId: string): Observable<CandidateRoomLink> {
    return this.api.post<CandidateRoomLink>(
      `/orgs/${orgId}/live-interviews/${interviewId}/candidate-link`
    );
  }

  /** Starts the interview (LOBBY → LIVE). */
  start(orgId: string, interviewId: string): Observable<LiveInterview> {
    return this.api.post<LiveInterview>(`/orgs/${orgId}/live-interviews/${interviewId}/start`);
  }

  /** Pauses the interview (LIVE → PAUSED). */
  pause(orgId: string, interviewId: string): Observable<LiveInterview> {
    return this.api.post<LiveInterview>(`/orgs/${orgId}/live-interviews/${interviewId}/pause`);
  }

  /** Resumes the interview (PAUSED → LIVE). */
  resume(orgId: string, interviewId: string): Observable<LiveInterview> {
    return this.api.post<LiveInterview>(`/orgs/${orgId}/live-interviews/${interviewId}/resume`);
  }

  /** Completes the interview. */
  complete(orgId: string, interviewId: string): Observable<LiveInterview> {
    return this.api.post<LiveInterview>(`/orgs/${orgId}/live-interviews/${interviewId}/complete`);
  }

  /** Cancels the interview. */
  cancel(orgId: string, interviewId: string): Observable<LiveInterview> {
    return this.api.post<LiveInterview>(`/orgs/${orgId}/live-interviews/${interviewId}/cancel`);
  }

  /** Changes the current step. */
  changeStep(orgId: string, interviewId: string, stepId: number | null): Observable<LiveInterview> {
    return this.api.put<LiveInterview>(`/orgs/${orgId}/live-interviews/${interviewId}/step`, { stepId });
  }

  /** Gets timer sync data. */
  getTimer(orgId: string, interviewId: string): Observable<TimerSync> {
    return this.api.get<TimerSync>(`/orgs/${orgId}/live-interviews/${interviewId}/timer`);
  }

  // ========== Participants ==========

  /** Gets all participants. */
  getParticipants(orgId: string, interviewId: string): Observable<Participant[]> {
    return this.api.get<Participant[]>(`/orgs/${orgId}/live-interviews/${interviewId}/participants`);
  }

  // ========== Chat ==========

  /** Gets chat history. */
  getChat(orgId: string, interviewId: string): Observable<ChatMessage[]> {
    return this.api.get<ChatMessage[]>(`/orgs/${orgId}/live-interviews/${interviewId}/chat`);
  }

  /** Sends a chat message. */
  sendChat(orgId: string, interviewId: string, input: SendChatInput): Observable<ChatMessage> {
    return this.api.post<ChatMessage>(`/orgs/${orgId}/live-interviews/${interviewId}/chat`, input);
  }

  // ========== Collaborative Editor ==========

  /** Gets the server-authoritative editor snapshot (content + op sequence). */
  getEditor(orgId: string, interviewId: string): Observable<EditorDocumentView> {
    return this.api.get<EditorDocumentView>(`/orgs/${orgId}/live-interviews/${interviewId}/editor`);
  }

  // ========== Notes ==========

  /** Gets all interviewer notes. */
  getNotes(orgId: string, interviewId: string): Observable<InterviewNote[]> {
    return this.api.get<InterviewNote[]>(`/orgs/${orgId}/live-interviews/${interviewId}/notes`);
  }

  /** Creates a new note. */
  createNote(orgId: string, interviewId: string, input: CreateNoteInput): Observable<InterviewNote> {
    return this.api.post<InterviewNote>(`/orgs/${orgId}/live-interviews/${interviewId}/notes`, input);
  }

  /** Updates an existing note. */
  updateNote(
    orgId: string,
    interviewId: string,
    noteId: string,
    input: UpdateNoteInput
  ): Observable<InterviewNote> {
    return this.api.patch<InterviewNote>(
      `/orgs/${orgId}/live-interviews/${interviewId}/notes/${noteId}`,
      input
    );
  }
}
