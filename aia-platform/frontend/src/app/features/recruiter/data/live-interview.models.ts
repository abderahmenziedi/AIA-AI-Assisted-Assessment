/**
 * Live Interview models (P14).
 */

export type LiveInterviewStatus =
  | 'SCHEDULED'
  | 'LOBBY'
  | 'LIVE'
  | 'PAUSED'
  | 'COMPLETED'
  | 'CANCELLED'
  | 'EXPIRED';

export type ParticipantType = 'INTERVIEWER' | 'CANDIDATE' | 'OBSERVER';

export type PresenceStatus = 'INVITED' | 'JOINED' | 'RECONNECTING' | 'LEFT';

export interface LiveInterview {
  id: string;
  applicationId: string | null;
  sessionId: string | null;
  status: LiveInterviewStatus;
  scheduledAt: string | null;
  startedAt: string | null;
  endedAt: string | null;
  durationMinutes: number;
  elapsedMs: number;
  remainingMs: number;
  currentStepId: number | null;
  createdAt: string;
  updatedAt: string;
  job: JobSummary;
  candidate: CandidateSummary;
  participants: Participant[];
  candidateRoomUrl?: string | null;
  candidateRoomUrlExpiresAt?: string | null;
}

export interface CandidateRoomLink {
  candidateRoomUrl: string;
  expiresAt: string;
}

export interface LiveInterviewSummary {
  id: string;
  applicationId: string | null;
  status: LiveInterviewStatus;
  scheduledAt: string | null;
  durationMinutes: number;
  jobTitle: string;
  candidateName: string;
  participantCount: number;
}

export interface JobSummary {
  id: string;
  title: string;
}

export interface CandidateSummary {
  id: string;
  fullName: string;
  email: string;
}

export interface Participant {
  id: number;
  type: ParticipantType;
  displayName: string;
  presenceStatus: PresenceStatus;
  joinedAt: string | null;
  lastSeenAt: string | null;
}

export interface ChatMessage {
  id: string;
  senderType: 'USER' | 'CANDIDATE';
  senderDisplay: string;
  message: string;
  createdAt: string;
}

export interface InterviewNote {
  id: string;
  stepId: number | null;
  authorName: string | null;
  content: string;
  createdAt: string;
  updatedAt: string;
  editable: boolean;
}

export interface TimerSync {
  status: LiveInterviewStatus;
  elapsedMs: number;
  remainingMs: number;
  serverTime: string;
}

export interface InterviewState {
  id: string;
  status: LiveInterviewStatus;
  currentStepId: number | null;
  elapsedMs: number;
  remainingMs: number;
  serverTime: string;
  participants: Participant[];
}

// Input types
export interface CreateLiveInterviewInput {
  applicationId: string;
  scheduledAt?: string;
  durationMinutes: number;
}

export interface CreateNoteInput {
  stepId?: number;
  content: string;
}

export interface UpdateNoteInput {
  content: string;
}

export interface SendChatInput {
  message: string;
}

// WebSocket message types
export interface WsJoinResponse {
  interviewId: string;
  status: LiveInterviewStatus;
  currentStepId: number | null;
  elapsedMs: number;
  remainingMs: number;
  participantId: number;
  participantType: string;
}

export interface WsChatBroadcast {
  id: string;
  senderType: string;
  senderDisplay: string;
  message: string;
  timestamp: string;
}

export interface WsStateBroadcast {
  status: LiveInterviewStatus;
  currentStepId: number | null;
  elapsedMs: number;
  remainingMs: number;
  serverTime: string;
}

export interface WsParticipantsBroadcast {
  participants: WsParticipantInfo[];
}

export interface WsParticipantInfo {
  id: number;
  type: string;
  displayName: string;
  presenceStatus: string;
}

export interface WsSignalBroadcast {
  fromUserId: number;
  fromParticipantId: number | null;
  fromDisplayName: string;
  type: 'offer' | 'answer' | 'ice-candidate';
  targetParticipantId: number | null;
  data: string;
}

// Collaborative editor (B1)
export interface EditorDocumentView {
  opSequence: number;
  content: string;
}

export interface EditorOpPayload {
  clientOpId: string;
  type: 'replace';
  from: number;
  to: number;
  insert: string;
}

export interface EditorOpBroadcast {
  opSequence: number;
  clientOpId: string;
  fromParticipantId: number | null;
  editorDisplayName: string;
  from: number;
  to: number;
  insert: string;
  appliedAt: string;
}
